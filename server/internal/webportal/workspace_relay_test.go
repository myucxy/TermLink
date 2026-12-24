package webportal

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/auth"
	"github.com/termlink/termlink/server/internal/kv"
	"github.com/termlink/termlink/server/internal/store"
)

func workspaceStatusProof(private ed25519.PrivateKey, id uuid.UUID, path string, now time.Time) map[string]string {
	return workspaceRequestProof(private, id, http.MethodPost, path, now)
}

func workspaceRequestProof(private ed25519.PrivateKey, id uuid.UUID, method, path string, now time.Time) map[string]string {
	encodedTime := strconv.FormatInt(now.UnixMilli(), 10)
	randomID := uuid.New()
	nonce := base64.RawURLEncoding.EncodeToString(randomID[:])
	proof := ed25519.Sign(private, auth.CanonicalRequest(method, path, encodedTime, nonce, sha256.Sum256(nil)))
	return map[string]string{"X-TermLink-Device": id.String(), "X-TermLink-Timestamp": encodedTime,
		"X-TermLink-Nonce": nonce, "X-TermLink-Signature": base64.RawURLEncoding.EncodeToString(proof)}
}

func TestWorkspaceRelayTicketBindsBrowserAndIsSingleUse(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-relay", Username: "workspace-relay"}}
	portal := newTestPortal(t, flow)
	repository := &workspaceDeviceFixture{workspaceTestRepository: &workspaceTestRepository{testAccountPortalRepository: &testAccountPortalRepository{testPortalRepository: newTestPortalRepository()}}}
	portal.config.Repository = repository
	portal.config.WorkspaceNonces = workspaceNonceFixture{}
	now := portal.now()
	portal.config.Clock = func() time.Time { return now }
	cookie, session := completeLoginAt(t, portal, flow, workspacePath)
	public, private, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	repository.device = auth.Device{ID: uuid.New(), UserID: repository.account.ID, Type: store.DeviceTypeWeb, SigningPublicKey: public, TrustState: "TRUSTED"}
	repository.subject = portal.workspaceSubject(session)
	var accepted int
	var clearCookieSeen string
	portal.config.WorkspaceRelay = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p, ok := auth.PrincipalFromContext(r.Context())
		if !ok || p.UserID != repository.account.ID || p.Device.ID != repository.device.ID {
			t.Errorf("unbound browser principal: %+v", p)
		}
		clearCookieSeen = p.BrowserClearCookie
		accepted++
		w.WriteHeader(http.StatusSwitchingProtocols)
	})
	handler := portal.Handler()
	const origin = "https://" + testPublicHost
	const ticketPath = "/app/relay/ticket"
	mint := func() *http.Cookie {
		t.Helper()
		r := httptest.NewRequest(http.MethodPost, origin+ticketPath, nil)
		r.AddCookie(cookie)
		r.Header.Set("Origin", origin)
		r.Header.Set("X-TermLink-CSRF", session.CSRF)
		for key, value := range workspaceStatusProof(private, repository.device.ID, ticketPath, now) {
			r.Header.Set(key, value)
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != http.StatusNoContent || w.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("ticket failed: %d %s", w.Code, w.Body.String())
		}
		var grant *http.Cookie
		for _, c := range w.Result().Cookies() {
			if strings.HasPrefix(c.Name, workspaceRelayCookie+"-") {
				grant = c
				break
			}
		}
		if grant == nil {
			t.Fatalf("missing per-ticket relay cookie in %+v", w.Result().Cookies())
		}
		if grant.Path != workspaceRelayPath || !grant.HttpOnly || !grant.Secure || grant.SameSite != http.SameSiteStrictMode || grant.MaxAge != 30 {
			t.Fatal("ticket cookie exceeded its allowed scope")
		}
		return grant
	}
	connect := func(currentOrigin, suffix string, pageCookie, ticket *http.Cookie, status int) {
		t.Helper()
		r := httptest.NewRequest(http.MethodGet, origin+workspaceRelayPath+suffix, nil)
		r.Header.Set("Connection", "Upgrade")
		r.Header.Set("Upgrade", "websocket")
		r.Header.Set("Origin", currentOrigin)
		if pageCookie != nil {
			r.AddCookie(pageCookie)
		}
		if ticket != nil {
			r.AddCookie(ticket)
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != status {
			t.Fatalf("connect returned %d, want %d: %s", w.Code, status, w.Body.String())
		}
	}
	ticket := mint()
	connect("https://foreign.example", "", cookie, ticket, http.StatusUnauthorized)
	connect(origin, "", nil, ticket, http.StatusUnauthorized)
	connect(origin, "?ticket=forbidden", cookie, ticket, http.StatusBadRequest)
	otherSession := session
	otherSession.CSRF = "fresh browser session"
	otherCookie := *cookie
	otherCookie.Value, err = portal.sessionCodec.seal(otherSession)
	if err != nil {
		t.Fatal(err)
	}
	connect(origin, "", &otherCookie, ticket, http.StatusUnauthorized)
	connect(origin, "", cookie, ticket, http.StatusSwitchingProtocols)
	connect(origin, "", cookie, ticket, http.StatusUnauthorized)
	second := mint()
	now = now.Add(workspaceRelayTTL)
	connect(origin, "", cookie, second, http.StatusUnauthorized)
	third := mint()
	repository.device.TrustState = "REVOKED"
	connect(origin, "", cookie, third, http.StatusForbidden)
	if accepted != 1 {
		t.Fatalf("Relay called %d times", accepted)
	}
	if clearCookieSeen == "" || !strings.Contains(clearCookieSeen, ticket.Name+"=") || !strings.Contains(clearCookieSeen, "Max-Age=0") {
		t.Fatalf("expected per-ticket clearing cookie header %q on upgrade, got %q", ticket.Name, clearCookieSeen)
	}

	// Concurrent upgrades carrying two valid tickets must both succeed by consuming each unused ticket.
	repository.device.TrustState = "TRUSTED"
	now = now.Add(time.Second)
	ticketA := mint()
	now = now.Add(time.Millisecond)
	ticketB := mint()
	dualConnect := func(want int) {
		r := httptest.NewRequest(http.MethodGet, origin+workspaceRelayPath, nil)
		r.Header.Set("Connection", "Upgrade")
		r.Header.Set("Upgrade", "websocket")
		r.Header.Set("Origin", origin)
		r.AddCookie(cookie)
		r.AddCookie(ticketA)
		r.AddCookie(ticketB)
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != want {
			t.Fatalf("dual-ticket connect got %d, want %d: %s", w.Code, want, w.Body.String())
		}
	}
	dualConnect(http.StatusSwitchingProtocols)
	dualConnect(http.StatusSwitchingProtocols)
	dualConnect(http.StatusUnauthorized)
}

type workspaceLeaseRepoFixture struct {
	*workspaceDeviceFixture
	permission string
	permErr    error
	policy     store.SessionControlPolicy
	policyErr  error
	saveErr    error
	deleteErr  error
	called     bool
	saved      []string
	deleted    []string
}

func (f *workspaceLeaseRepoFixture) SessionPermission(ctx context.Context, userID, deviceID, sessionID uuid.UUID) (string, error) {
	f.called = true
	if f.permErr != nil {
		return "", f.permErr
	}
	return f.permission, nil
}

func (f *workspaceLeaseRepoFixture) SessionControlPolicy(ctx context.Context, userID, deviceID, sessionID uuid.UUID) (store.SessionControlPolicy, error) {
	if f.policyErr != nil {
		return store.SessionControlPolicy{}, f.policyErr
	}
	if f.policy.Valid() {
		return f.policy, nil
	}
	return store.SessionControlPolicy{
		Mode:          store.ControlModeCollaborative,
		LocalPriority: true,
		PolicyVersion: 1,
		PCID:          uuid.New(),
		PCDeviceID:    uuid.New(),
	}, nil
}

func (f *workspaceLeaseRepoFixture) SaveLease(ctx context.Context, userID, actorID, leaseID, sessionID, holderID uuid.UUID, expiresAt time.Time, version int64, auditAction, traceID string) error {
	if f.saveErr != nil {
		return f.saveErr
	}
	f.saved = append(f.saved, auditAction+":"+leaseID.String())
	return nil
}

func (f *workspaceLeaseRepoFixture) DeleteLease(ctx context.Context, userID, actorID, sessionID, leaseID uuid.UUID, auditAction, traceID string) error {
	if f.deleteErr != nil {
		return f.deleteErr
	}
	f.deleted = append(f.deleted, auditAction+":"+leaseID.String())
	return nil
}

type fakeLeaseVersionSource struct {
	next int64
}

func (s *fakeLeaseVersionSource) NextControlLeaseVersion(_ context.Context) (int64, error) {
	s.next++
	return s.next, nil
}

func TestWorkspaceSessionLeaseLifecycleAndBoundaries(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-lease", Username: "workspace-lease"}}
	portal := newTestPortal(t, flow)
	base := &workspaceDeviceFixture{workspaceTestRepository: &workspaceTestRepository{testAccountPortalRepository: &testAccountPortalRepository{testPortalRepository: newTestPortalRepository()}}}
	repo := &workspaceLeaseRepoFixture{workspaceDeviceFixture: base, permission: "MANAGE"}
	portal.config.Repository = repo
	coord, err := kv.NewMemoryCoordinator(&fakeLeaseVersionSource{})
	if err != nil {
		t.Fatal(err)
	}
	portal.config.WorkspaceNonces = coord
	now := portal.now()
	portal.config.Clock = func() time.Time { return now }
	portal.config.WorkspaceRelay = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusSwitchingProtocols)
	})
	cookie, session := completeLoginAt(t, portal, flow, workspacePath)
	public, private, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	base.device = auth.Device{ID: uuid.New(), UserID: base.account.ID, Type: store.DeviceTypeWeb, SigningPublicKey: public, TrustState: "TRUSTED"}
	base.subject = portal.workspaceSubject(session)
	handler := portal.Handler()
	const origin = "https://" + testPublicHost
	sessionID := uuid.New()

	call := func(path string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(http.MethodPost, origin+path, nil)
		r.AddCookie(cookie)
		r.Header.Set("Origin", origin)
		r.Header.Set("X-TermLink-CSRF", session.CSRF)
		for k, v := range workspaceStatusProof(private, base.device.ID, path, now) {
			r.Header.Set(k, v)
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		return w
	}

	// Acquire lease
	w := call("/app/sessions/" + sessionID.String() + "/lease")
	if w.Code != http.StatusOK {
		t.Fatalf("acquire lease failed: %d %s", w.Code, w.Body.String())
	}
	if !repo.called {
		t.Fatal("expected SessionPermission to be checked")
	}
	var acquired workspaceLeaseResponse
	if err := json.Unmarshal(w.Body.Bytes(), &acquired); err != nil || acquired.LeaseID == "" || acquired.Version < 1 {
		t.Fatalf("unexpected lease response: %s", w.Body.String())
	}

	// Renew lease
	w = call("/app/sessions/" + sessionID.String() + "/lease/" + acquired.LeaseID + "/renew")
	if w.Code != http.StatusOK {
		t.Fatalf("renew lease failed: %d %s", w.Code, w.Body.String())
	}

	// Release lease
	w = call("/app/sessions/" + sessionID.String() + "/lease/" + acquired.LeaseID + "/release")
	if w.Code != http.StatusNoContent {
		t.Fatalf("release lease failed: %d %s", w.Code, w.Body.String())
	}
	if len(repo.saved) != 2 || len(repo.deleted) != 1 {
		t.Fatalf("expected durable save/renew and delete calls, got saved=%v deleted=%v", repo.saved, repo.deleted)
	}

	// SINGLE mode rejects another device trying to acquire while held
	pcID, pcDevID := uuid.New(), uuid.New()
	repo.policy = store.SessionControlPolicy{Mode: store.ControlModeSingle, LocalPriority: true, PolicyVersion: 1, PCID: pcID, PCDeviceID: pcDevID}
	otherDevice := uuid.New()
	otherLease, err := coord.AcquireWithMode(context.Background(), sessionID, otherDevice, 30*time.Second, false)
	if err != nil {
		t.Fatal(err)
	}
	w = call("/app/sessions/" + sessionID.String() + "/lease")
	if w.Code != http.StatusConflict {
		t.Fatalf("expected 409 in SINGLE mode when held by another device, got %d %s", w.Code, w.Body.String())
	}
	// Non-participant renew is rejected with 409
	w = call("/app/sessions/" + sessionID.String() + "/lease/" + otherLease.ID.String() + "/renew")
	if w.Code != http.StatusConflict {
		t.Fatalf("expected 409 for non-participant renew, got %d %s", w.Code, w.Body.String())
	}

	// Collaborative lease join when another device already holds the lease
	repo.policy = store.SessionControlPolicy{Mode: store.ControlModeCollaborative, LocalPriority: true, PolicyVersion: 2, PCID: pcID, PCDeviceID: pcDevID}
	w = call("/app/sessions/" + sessionID.String() + "/lease")
	if w.Code != http.StatusOK {
		t.Fatalf("expected 200 collaborative lease join, got %d %s", w.Code, w.Body.String())
	}
	var joined workspaceLeaseResponse
	if err := json.Unmarshal(w.Body.Bytes(), &joined); err != nil || joined.LeaseID != otherLease.ID.String() || joined.Version != otherLease.Version {
		t.Fatalf("expected joined lease %s v%d, got %s", otherLease.ID, otherLease.Version, w.Body.String())
	}

	// Mode switch from COLLABORATIVE to SINGLE rejects non-holder renewal
	repo.policy = store.SessionControlPolicy{Mode: store.ControlModeSingle, LocalPriority: true, PolicyVersion: 3, PCID: pcID, PCDeviceID: pcDevID}
	w = call("/app/sessions/" + sessionID.String() + "/lease/" + otherLease.ID.String() + "/renew")
	if w.Code != http.StatusConflict {
		t.Fatalf("expected 409 when mode switched to SINGLE for non-holder, got %d %s", w.Code, w.Body.String())
	}
	repo.policy = store.SessionControlPolicy{Mode: store.ControlModeCollaborative, LocalPriority: true, PolicyVersion: 4, PCID: pcID, PCDeviceID: pcDevID}

	// Renewing a stale/unknown lease ID returns 409 LEASE_LOST
	w = call("/app/sessions/" + sessionID.String() + "/lease/" + uuid.New().String() + "/renew")
	if w.Code != http.StatusConflict {
		t.Fatalf("expected 409 for stale lease renew, got %d %s", w.Code, w.Body.String())
	}

	// VIEW-only permission is denied control lease
	repo.permission = "VIEW"
	w = call("/app/sessions/" + sessionID.String() + "/lease")
	if w.Code != http.StatusForbidden {
		t.Fatalf("expected 403 for VIEW-only device, got %d %s", w.Code, w.Body.String())
	}

	// Revoked device is denied
	repo.permission = "MANAGE"
	base.device.TrustState = "REVOKED"
	w = call("/app/sessions/" + sessionID.String() + "/lease")
	if w.Code != http.StatusForbidden {
		t.Fatalf("expected 403 for REVOKED device, got %d %s", w.Code, w.Body.String())
	}
}
