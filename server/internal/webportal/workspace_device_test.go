package webportal

import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/auth"
	"github.com/termlink/termlink/server/internal/store"
)

type workspaceNonceFixture map[[2]string]bool

func (f workspaceNonceFixture) Consume(_ context.Context, scope, nonce string, _ time.Duration) (bool, error) {
	key := [2]string{scope, nonce}
	if f[key] {
		return false, nil
	}
	f[key] = true
	return true, nil
}

type workspaceDeviceFixture struct {
	*workspaceTestRepository
	device  auth.Device
	subject [32]byte
	writes  int
}

func (f *workspaceDeviceFixture) RegisterDevice(_ context.Context, subject [32]byte, input store.RegisterDeviceInput, _ string) (uuid.UUID, store.DeviceRecord, bool, error) {
	if f.device.ID != uuid.Nil {
		return uuid.Nil, store.DeviceRecord{}, false, store.ErrConflict
	}
	f.subject = subject
	f.writes++
	f.device = auth.Device{ID: input.ID, UserID: f.account.ID, Type: input.Type, SigningPublicKey: input.SigningPublicKey, TrustState: "TRUSTED"}
	return f.account.ID, store.DeviceRecord{ID: input.ID, TrustState: "TRUSTED"}, false, nil
}

func (f *workspaceDeviceFixture) LoadDeviceForSubject(_ context.Context, subject [32]byte, id uuid.UUID) (auth.Device, error) {
	if f.subject != subject || f.device.ID != id {
		return auth.Device{}, store.ErrNotFound
	}
	return f.device, nil
}

func signedWorkspaceRegistration(t *testing.T, now time.Time, account uuid.UUID) (workspaceRegistrationRequest, ed25519.PrivateKey) {
	t.Helper()
	pub, private, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	id := uuid.NewString()
	input := workspaceRegistrationRequest{
		ID: id, Type: store.DeviceTypeWeb, Name: "Web 浏览器", KeyID: "web-v1-" + id,
		SigningPublicKey: base64.RawURLEncoding.EncodeToString(pub), ExchangePublicKey: base64.RawURLEncoding.EncodeToString([]byte(strings.Repeat("x", 32))),
		Nonce: base64.RawURLEncoding.EncodeToString([]byte(strings.Repeat("n", 16))), TimestampMS: now.UnixMilli(),
	}
	input.Signature = base64.RawURLEncoding.EncodeToString(ed25519.Sign(private, input.canonical(account)))
	return input, private
}

func TestWorkspaceBrowserDeviceRegistrationAndStatus(t *testing.T) {
	flow := &testOIDCFlow{identity: accountIdentity{Subject: "workspace-device-user", Username: "workspace-device-user"}}
	portal := newTestPortal(t, flow)
	repository := &workspaceDeviceFixture{workspaceTestRepository: &workspaceTestRepository{testAccountPortalRepository: &testAccountPortalRepository{testPortalRepository: newTestPortalRepository()}}}
	portal.config.Repository = repository
	portal.config.WorkspaceNonces = workspaceNonceFixture{}
	cookie, session := completeLoginAt(t, portal, flow, workspacePath)
	handler := portal.Handler()
	page := performRequest(handler, http.MethodGet, workspacePath, nil, cookie)
	if !strings.Contains(page.Body.String(), `id="workspace-device"`) || !strings.Contains(page.Body.String(), repository.account.ID.String()) {
		t.Fatalf("enrollment is missing from authenticated workspace")
	}
	for _, path := range []string{"/assets/workspace.mjs", "/assets/workspace-device.mjs"} {
		asset := performRequest(handler, http.MethodGet, path, nil)
		if asset.Code != http.StatusOK || !strings.HasPrefix(asset.Header().Get("Content-Type"), "text/javascript") {
			t.Fatalf("asset %s: %d %s", path, asset.Code, asset.Header().Get("Content-Type"))
		}
	}

	reg, private := signedWorkspaceRegistration(t, portal.now(), repository.account.ID)
	send := func(path string, body any, authorizedCookie *http.Cookie, origin, csrf string, headers map[string]string, want int, state string) {
		t.Helper()
		var payload []byte
		if body != nil {
			var err error
			payload, err = json.Marshal(body)
			if err != nil {
				t.Fatal(err)
			}
		}
		r := httptest.NewRequest(http.MethodPost, "https://"+testPublicHost+path, bytes.NewReader(payload))
		r.Header.Set("Content-Type", "application/json")
		r.Header.Set("Origin", origin)
		r.Header.Set("X-TermLink-CSRF", csrf)
		for key, value := range headers {
			r.Header.Set(key, value)
		}
		if authorizedCookie != nil {
			r.AddCookie(authorizedCookie)
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != want || !strings.Contains(w.Body.String(), `"state":"`+state+`"`) || w.Header().Get("Cache-Control") != "no-store" {
			t.Fatalf("POST %s got %d %s, want %d %s", path, w.Code, w.Body.String(), want, state)
		}
	}
	const register = "/app/device/register"
	const origin = "https://" + testPublicHost
	send(register, reg, nil, origin, session.CSRF, nil, http.StatusUnauthorized, "SIGN_IN_REQUIRED")
	send(register, reg, cookie, origin, session.CSRF, nil, http.StatusForbidden, "STEP_UP_REQUIRED")
	session.SensitiveMethod = sensitiveMethodPassword
	session.SensitiveVerifiedAtMS = portal.now().UnixMilli()
	value, err := portal.sessionCodec.seal(session)
	if err != nil {
		t.Fatal(err)
	}
	cookie.Value = value
	send(register, reg, cookie, "https://other.example", session.CSRF, nil, http.StatusForbidden, "REQUEST_DENIED")
	send(register, reg, cookie, origin, "bad-csrf", nil, http.StatusForbidden, "REQUEST_DENIED")
	foreignReg, _ := signedWorkspaceRegistration(t, portal.now(), uuid.New())
	send(register, foreignReg, cookie, origin, session.CSRF, nil, http.StatusUnauthorized, "INVALID_PROOF")
	send(register, reg, cookie, origin, session.CSRF, nil, http.StatusCreated, "TRUSTED")
	send(register, reg, cookie, origin, session.CSRF, nil, http.StatusConflict, "REPLAYED_PROOF")
	if repository.writes != 1 {
		t.Fatalf("expected exactly one registration, got %d", repository.writes)
	}

	const status = "/app/device/status"
	nonce := base64.RawURLEncoding.EncodeToString([]byte(strings.Repeat("s", 16)))
	timestamp := strconv.FormatInt(portal.now().UnixMilli(), 10)
	proof := ed25519.Sign(private, auth.CanonicalRequest(http.MethodPost, status, timestamp, nonce, sha256.Sum256(nil)))
	headers := map[string]string{"X-TermLink-Device": reg.ID, "X-TermLink-Timestamp": timestamp, "X-TermLink-Nonce": nonce, "X-TermLink-Signature": base64.RawURLEncoding.EncodeToString(proof)}
	send(status, nil, cookie, origin, session.CSRF, headers, http.StatusOK, "TRUSTED")
	send(status, nil, cookie, origin, session.CSRF, headers, http.StatusUnauthorized, "INVALID_PROOF")

	// Empty chunked / HTTP2 request (ContentLength == -1) must be accepted
	chunkedNonce := base64.RawURLEncoding.EncodeToString([]byte(strings.Repeat("c", 16)))
	chunkedProof := ed25519.Sign(private, auth.CanonicalRequest(http.MethodPost, status, timestamp, chunkedNonce, sha256.Sum256(nil)))
	chunkedReq := httptest.NewRequest(http.MethodPost, origin+status, io.NopCloser(strings.NewReader("")))
	chunkedReq.ContentLength = -1
	chunkedReq.AddCookie(cookie)
	chunkedReq.Header.Set("Origin", origin)
	chunkedReq.Header.Set("X-TermLink-CSRF", session.CSRF)
	chunkedReq.Header.Set("X-TermLink-Device", reg.ID)
	chunkedReq.Header.Set("X-TermLink-Timestamp", timestamp)
	chunkedReq.Header.Set("X-TermLink-Nonce", chunkedNonce)
	chunkedReq.Header.Set("X-TermLink-Signature", base64.RawURLEncoding.EncodeToString(chunkedProof))
	chunkedRes := httptest.NewRecorder()
	handler.ServeHTTP(chunkedRes, chunkedReq)
	if chunkedRes.Code != http.StatusOK || !strings.Contains(chunkedRes.Body.String(), `"state":"TRUSTED"`) {
		t.Fatalf("empty chunked status request failed: %d %s", chunkedRes.Code, chunkedRes.Body.String())
	}

	// Non-empty unknown-length request must still be rejected
	nonEmptyReq := httptest.NewRequest(http.MethodPost, origin+status, io.NopCloser(strings.NewReader("x")))
	nonEmptyReq.ContentLength = -1
	nonEmptyReq.AddCookie(cookie)
	nonEmptyReq.Header.Set("Origin", origin)
	nonEmptyReq.Header.Set("X-TermLink-CSRF", session.CSRF)
	nonEmptyReq.Header.Set("X-TermLink-Device", reg.ID)
	nonEmptyRes := httptest.NewRecorder()
	handler.ServeHTTP(nonEmptyRes, nonEmptyReq)
	if nonEmptyRes.Code != http.StatusBadRequest {
		t.Fatalf("non-empty unknown-length request got %d, want 400", nonEmptyRes.Code)
	}

	repository.device.TrustState = "REVOKED"
	send(status, nil, cookie, origin, session.CSRF, headers, http.StatusForbidden, "DEVICE_UNAVAILABLE")
}
