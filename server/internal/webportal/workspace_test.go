package webportal

import (
	"context"
	"crypto/cipher"
	"errors"
	"html"
	"net/http"
	"net/http/httptest"
	"net/url"
	"regexp"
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
	pcPage           store.UserPortalPageRequest
	sessionPage      store.UserPortalPageRequest
	sessions         []store.UserPortalSession
}

func (r *workspaceTestRepository) ListUserPortalPCs(_ context.Context, accountID uuid.UUID, page store.UserPortalPageRequest) ([]store.UserPortalPC, error) {
	r.pcAccountID = accountID
	r.pcPage = page
	return []store.UserPortalPC{{Name: "<Workstation>", Platform: "windows", Architecture: "x64", Online: true, AgentAuthorized: true, RemoteRoutingEnabled: true}}, nil
}

func (r *workspaceTestRepository) ListWorkspaceSessions(_ context.Context, accountID uuid.UUID, page store.UserPortalPageRequest) ([]store.UserPortalSession, error) {
	r.sessionAccountID = accountID
	r.sessionPage = page
	if r.sessions != nil {
		return r.sessions, nil
	}
	return []store.UserPortalSession{{
		ID: uuid.MustParse("88888888-8888-4888-8888-888888888888"), PCName: "<Workstation>", State: "RUNNING", Online: true,
		CreatedAt: time.Date(2026, time.August, 4, 9, 0, 0, 0, time.UTC),
	}}, nil
}

func (r *testUserPortalActionRepository) ListWorkspaceSessions(ctx context.Context, accountID uuid.UUID, page store.UserPortalPageRequest) ([]store.UserPortalSession, error) {
	return r.ListUserPortalSessions(ctx, accountID, page)
}

func nextWorkspacePage(t *testing.T, body string) string {
	t.Helper()
	match := regexp.MustCompile(`rel="next" href="([^"]+)"`).FindStringSubmatch(body)
	if len(match) != 2 {
		t.Fatal("workspace has no next page link")
	}
	link, err := url.Parse(html.UnescapeString(match[1]))
	if err != nil || link.IsAbs() || link.Host != "" || link.Path != workspacePath || link.Fragment != "workspace-sessions" {
		t.Fatalf("unexpected workspace pagination link %q", match[1])
	}
	return link.RequestURI()
}

func TestWorkspaceRunningSessionPagination(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-pages", Username: "workspace-pages"}}
	portal := newTestPortal(t, flow)
	repository := &workspaceTestRepository{testAccountPortalRepository: &testAccountPortalRepository{testPortalRepository: newTestPortalRepository()}}
	portal.config.Repository = repository
	cookie, _ := completeLoginAt(t, portal, flow, workspacePath)
	handler := portal.Handler()
	request := func(target string) string {
		t.Helper()
		page := performRequest(handler, http.MethodGet, target, nil, cookie)
		if page.Code != http.StatusOK || page.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("workspace page status %d, headers %v", page.Code, page.Header())
		}
		if repository.pcPage.Limit != 50 || repository.pcPage.Before != nil || repository.sessionPage.Limit != 51 {
			t.Fatalf("unexpected page boundaries: PCs %+v, sessions %+v", repository.pcPage, repository.sessionPage)
		}
		return page.Body.String()
	}
	created := time.Date(2026, time.December, 1, 8, 15, 33, 123456000, time.FixedZone("UTC+8", 8*3600))
	for i := 51; i > 0; i-- {
		repository.sessions = append(repository.sessions, store.UserPortalSession{
			ID: uuid.UUID{byte(i)}, CreatedAt: created, State: "RUNNING", Online: true,
		})
	}
	first := request(workspacePath + "?account_id=other")
	last, extra := repository.sessions[49], repository.sessions[50]
	if repository.sessionPage.Before != nil || strings.Count(first, ">运行中</span>") != 50 ||
		!strings.Contains(first, shortID(last.ID)) || strings.Contains(first, shortID(extra.ID)) {
		t.Fatal("first page must contain exactly 50 running sessions, excluding the lookahead")
	}
	next := nextWorkspacePage(t, first)
	if strings.Contains(next, "account_id") {
		t.Fatal("workspace pagination reflected unrelated query parameters")
	}
	repository.sessions = []store.UserPortalSession{extra}
	for range 50 {
		repository.sessions = append(repository.sessions, store.UserPortalSession{ID: uuid.New(), CreatedAt: created.Add(time.Hour), State: "EXITED"})
	}
	second := request(next)
	before := repository.sessionPage.Before
	if before == nil || before.ID != last.ID || !before.CreatedAt.Equal(created) {
		t.Fatalf("wrong running cursor: %+v", before)
	}
	if !strings.Contains(second, shortID(extra.ID)) || !strings.Contains(second, "返回会话首页") ||
		strings.Count(second, "已结束") != 49 || strings.Contains(second, `rel="next"`) {
		t.Fatal("last page must fill remaining slots with history without offering more history pages")
	}

	valid := url.Values{"before_created_at": {created.UTC().Format(time.RFC3339Nano)}, "before_id": {last.ID.String()}}
	for _, query := range []string{
		"before_id=" + last.ID.String(), "before_created_at=" + valid.Get("before_created_at"),
		valid.Encode() + "&before_id=" + last.ID.String(), valid.Encode() + "&before_created_at=",
		"before_created_at=bad&before_id=" + last.ID.String(), "before_created_at=" + valid.Get("before_created_at") + "&before_id=" + uuid.Nil.String(),
	} {
		repository.pcAccountID, repository.sessionAccountID = uuid.Nil, uuid.Nil
		page := performRequest(handler, http.MethodGet, workspacePath+"?"+query, nil, cookie)
		if page.Code != http.StatusBadRequest || repository.pcAccountID != uuid.Nil || repository.sessionAccountID != uuid.Nil {
			t.Errorf("invalid cursor %q did not fail before listing PCs or sessions, status %d", query, page.Code)
		}
	}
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
	for _, text := range []string{"&lt;Workstation&gt;", "在线", "运行中", `href="/app/">刷新状态`, `id="workspace-drawer"`, `id="workspace-tabbar"`, `id="panel-overview"`} {
		if !strings.Contains(page.Body.String(), text) {
			t.Errorf("workspace omitted %q", text)
		}
	}
	tabsAsset := performRequest(handler, http.MethodGet, "/assets/workspace-tabs.mjs", nil)
	if tabsAsset.Code != http.StatusOK || !strings.Contains(tabsAsset.Body.String(), "createWorkspaceTabStore") {
		t.Fatalf("workspace tabs module response: %d", tabsAsset.Code)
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
