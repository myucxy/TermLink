package webportal

import (
	"context"
	"crypto/cipher"
	"errors"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/store"
)

type workspaceTestRepository struct {
	*testAccountPortalRepository
	pcAccountID      uuid.UUID
	sessionAccountID uuid.UUID
}

func (r *workspaceTestRepository) ListUserPortalPCs(_ context.Context, accountID uuid.UUID, _ store.UserPortalPageRequest) ([]store.UserPortalPC, error) {
	r.pcAccountID = accountID
	return []store.UserPortalPC{{Name: "<Workstation>", Platform: "windows", Architecture: "x64", Online: true, AgentAuthorized: true, RemoteRoutingEnabled: true}}, nil
}

func (r *workspaceTestRepository) ListUserPortalSessions(_ context.Context, accountID uuid.UUID, _ store.UserPortalPageRequest) ([]store.UserPortalSession, error) {
	r.sessionAccountID = accountID
	return []store.UserPortalSession{{
		ID: uuid.MustParse("88888888-8888-4888-8888-888888888888"), PCName: "<Workstation>", State: "RUNNING", Online: true,
		CreatedAt: time.Date(2026, time.August, 4, 9, 0, 0, 0, time.UTC),
	}}, nil
}

func TestWorkspaceUsesPortalLoginAndAccountScope(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-user", Username: "workspace-user"}}
	portal := newTestPortal(t, flow)
	repository := &workspaceTestRepository{testAccountPortalRepository: &testAccountPortalRepository{testPortalRepository: newTestPortalRepository()}}
	portal.config.Repository = repository
	handler := portal.Handler()

	guest := performRequest(handler, http.MethodGet, "/app/?account_id=other", nil)
	if guest.Code != http.StatusSeeOther || guest.Header().Get("Location") != "/login?return_to=/app/" || guest.Header().Get("Cache-Control") != "no-store" {
		t.Fatalf("guest status %d with headers %v", guest.Code, guest.Header())
	}
	if repository.pcAccountID != uuid.Nil || repository.sessionAccountID != uuid.Nil {
		t.Fatal("guest request queried account data")
	}
	cookie, _ := completeLoginAt(t, portal, flow, "/app/")
	home := performRequest(handler, http.MethodGet, "/", nil, cookie)
	if !strings.Contains(home.Body.String(), `href="/app/">打开工作台`) {
		t.Fatal("signed-in home has no workspace entry")
	}

	page := performRequest(handler, http.MethodGet, "/app/?account_id=other", nil, cookie)
	if page.Code != http.StatusOK || page.Header().Get("Cache-Control") != "no-store" {
		t.Fatalf("workspace status %d with headers %v: %s", page.Code, page.Header(), page.Body.String())
	}
	if repository.pcAccountID != repository.account.ID || repository.sessionAccountID != repository.account.ID {
		t.Fatalf("workspace queried the wrong account: PCs %s, sessions %s", repository.pcAccountID, repository.sessionAccountID)
	}
	for _, text := range []string{"&lt;Workstation&gt;", "在线", "运行中", `href="/app/">刷新状态`} {
		if !strings.Contains(page.Body.String(), text) {
			t.Errorf("workspace omitted %q", text)
		}
	}
	for _, text := range []string{"<Workstation>", testPublicHost, "服务器地址"} {
		if strings.Contains(page.Body.String(), text) {
			t.Errorf("workspace contains %q", text)
		}
	}
	admin := performRequest(handler, http.MethodGet, "/admin", nil, cookie)
	if admin.Code != http.StatusForbidden {
		t.Fatalf("ordinary account reached admin route: %d", admin.Code)
	}
	repository.statusErr = store.ErrDenied
	repository.pcAccountID, repository.sessionAccountID = uuid.Nil, uuid.Nil
	blocked := performRequest(handler, http.MethodGet, "/app/", nil, cookie)
	if blocked.Code != http.StatusForbidden || repository.pcAccountID != uuid.Nil || repository.sessionAccountID != uuid.Nil {
		t.Fatal("workspace accessed account data after the account was disabled")
	}
}

func TestWorkspaceRouteAndLoginBoundary(t *testing.T) {
	portal := newTestPortal(t, &testOIDCFlow{})
	for _, tc := range []struct {
		method, path, location string
		status                 int
	}{
		{http.MethodGet, "/app", "/app/", http.StatusTemporaryRedirect},
		{http.MethodGet, "/app/unknown", "", http.StatusNotFound},
		{http.MethodHead, "/app/", "/login?return_to=/app/", http.StatusSeeOther},
		{http.MethodPost, "/app/", "", http.StatusNotFound},
	} {
		t.Run(tc.method+" "+tc.path, func(t *testing.T) {
			result := performRequestOnHost(portal.Handler(), tc.method, "proxy.example:9443", tc.path, nil)
			if result.Code != tc.status || result.Header().Get("Location") != tc.location {
				t.Fatalf("got HTTP %d and redirect %q, want %d and %q", result.Code, result.Header().Get("Location"), tc.status, tc.location)
			}
		})
	}
	for _, target := range []string{"//external.example/app/", "https://external.example/app/", "/app/?next=/admin", "/app/../admin"} {
		if got := normalizePortalReturnTo(target); got != "/" {
			t.Errorf("unlisted return target %q normalized to %q", target, got)
		}
	}
}

func TestWorkspaceEmptyAndRepositoryFailures(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-data", Username: "workspace-data"}}
	portal := newTestPortal(t, flow)
	repository := newTestUserPortalActionRepository(portal.now())
	repository.pcs, repository.sessions = nil, nil
	portal.config.Repository = repository
	cookie, _ := completeLoginAt(t, portal, flow, workspacePath)

	for _, tc := range []struct {
		name string
		err  error
		code int
		text string
	}{
		{"empty", nil, http.StatusOK, "当前账号还没有终端会话"},
		{"account disabled during load", store.ErrDenied, http.StatusForbidden, "账号不可用"},
		{"store unavailable", errors.New("private backend detail"), http.StatusInternalServerError, "服务暂时不可用"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			repository.actionErr = tc.err
			page := performRequest(portal.Handler(), http.MethodGet, workspacePath, nil, cookie)
			if page.Code != tc.code || !strings.Contains(page.Body.String(), tc.text) || page.Header().Get("Cache-Control") != "no-store" {
				t.Fatalf("wrong response: status %d, headers %v, body %s", page.Code, page.Header(), page.Body.String())
			}
			if strings.Contains(page.Body.String(), "private backend detail") {
				t.Fatal("workspace exposed storage error details")
			}
		})
	}
	portal.config.Repository = repository.testPortalRepository
	page := performRequest(portal.Handler(), http.MethodGet, workspacePath, nil, cookie)
	if page.Code != http.StatusServiceUnavailable || page.Header().Get("Cache-Control") != "no-store" {
		t.Fatalf("missing workspace repository returned %d %v", page.Code, page.Header())
	}
}

// Keep opening existing cookies while making the next renewal exceed the cookie size limit.
type oversizedRenewalCodec struct{ cipher.AEAD }

func (c oversizedRenewalCodec) Seal(dst, nonce, plaintext, aad []byte) []byte {
	return c.AEAD.Seal(dst, nonce, make([]byte, maximumCookieSize), aad)
}

func TestWorkspaceCookieLifecycle(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-cookie", Username: "workspace-cookie"}}
	portal := newTestPortal(t, flow)
	repository := &workspaceTestRepository{testAccountPortalRepository: &testAccountPortalRepository{testPortalRepository: newTestPortalRepository()}}
	portal.config.Repository = repository
	now := portal.now()
	portal.config.Clock = func() time.Time { return now }
	cookie, _ := completeLoginAt(t, portal, flow, workspacePath)
	request := func(cookie *http.Cookie) *httptest.ResponseRecorder {
		return performRequest(portal.Handler(), http.MethodGet, workspacePath, nil, cookie)
	}
	fresh := request(cookie)
	if fresh.Code != http.StatusOK || len(fresh.Result().Cookies()) != 0 {
		t.Fatal("fresh session should not issue a replacement cookie")
	}
	now = now.Add(webSessionTTL/2 + time.Second)
	renewed := request(cookie)
	if renewed.Code != http.StatusOK || !responseCookie(t, renewed.Result(), sessionCookieName).Expires.Equal(now.Add(webSessionTTL)) {
		t.Fatal("workspace did not renew the valid session")
	}
	repository.pcAccountID, repository.sessionAccountID = uuid.Nil, uuid.Nil
	aead := portal.sessionCodec.aead
	portal.sessionCodec.aead = oversizedRenewalCodec{aead}
	failed := request(cookie)
	if failed.Code != http.StatusInternalServerError || strings.Contains(failed.Body.String(), "Workstation") || repository.pcAccountID != uuid.Nil || repository.sessionAccountID != uuid.Nil {
		t.Fatal("workspace continued past a failed session renewal")
	}
	portal.sessionCodec.aead = aead
	now = now.Add(webSessionTTL)
	for _, badCookie := range []*http.Cookie{cookie, {Name: cookie.Name, Value: "invalid-session"}} {
		page := request(badCookie)
		cleared := slices.ContainsFunc(page.Result().Cookies(), func(cookie *http.Cookie) bool {
			return cookie.Name == sessionCookieName && cookie.MaxAge < 0
		})
		if page.Code != http.StatusSeeOther || page.Header().Get("Location") != "/login?return_to=/app/" || !cleared {
			t.Fatal("invalid or expired session should be cleared and sent to login")
		}
	}
}
