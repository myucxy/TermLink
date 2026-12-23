package webportal

import (
	"context"
	"crypto/ed25519"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/auth"
	"github.com/termlink/termlink/server/internal/store"
)

type workspaceDeviceRepository interface {
	RegisterDevice(context.Context, [32]byte, store.RegisterDeviceInput, string) (uuid.UUID, store.DeviceRecord, bool, error)
	LoadDeviceForSubject(context.Context, [32]byte, uuid.UUID) (auth.Device, error)
}

func (p *Portal) workspaceDeviceService() workspaceDeviceRepository {
	repository, _ := p.config.Repository.(workspaceDeviceRepository)
	if p.config.WorkspaceNonces == nil {
		return nil
	}
	return repository
}

func (p *Portal) workspaceScript(name string) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		contents, err := portalAssets.ReadFile("assets/" + name)
		if err != nil {
			http.NotFound(w, r)
			return
		}
		p.staticAsset(w, "text/javascript; charset=utf-8", contents)
	}
}

func writeWorkspaceDeviceResult(w http.ResponseWriter, status int, state string) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(struct {
		State string `json:"state"`
	}{state})
}

func (p *Portal) workspaceOrigin(r *http.Request) string {
	origins := r.Header.Values("Origin")
	if len(origins) != 1 || (!p.usesPublicOrigin(origins[0]) && !originUsesRequestHost(origins[0], r)) {
		return ""
	}
	return origins[0]
}

func (p *Portal) workspaceDeviceAccount(w http.ResponseWriter, r *http.Request) (webSession, uuid.UUID, bool) {
	session, err := p.readSession(r)
	if err != nil {
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "SIGN_IN_REQUIRED")
		return webSession{}, uuid.Nil, false
	}
	if p.workspaceOrigin(r) == "" ||
		!constantTextEqual(session.CSRF, r.Header.Get("X-TermLink-CSRF")) {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "REQUEST_DENIED")
		return webSession{}, uuid.Nil, false
	}
	account, err := p.currentAccount(r.Context(), session)
	if err != nil || !account.Role.Valid() || account.Role != store.Role(session.Role) {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "ACCOUNT_UNAVAILABLE")
		return webSession{}, uuid.Nil, false
	}
	return session, account.ID, true
}

type workspaceRegistrationRequest struct {
	ID                string `json:"id"`
	Type              string `json:"type"`
	Name              string `json:"name"`
	SigningPublicKey  string `json:"signing_public_key"`
	ExchangePublicKey string `json:"exchange_public_key"`
	KeyID             string `json:"key_id"`
	TimestampMS       int64  `json:"timestamp_ms"`
	Nonce             string `json:"nonce"`
	Signature         string `json:"signature"`
}

func (p *Portal) registerWorkspaceDevice(w http.ResponseWriter, r *http.Request) {
	session, accountID, ok := p.workspaceDeviceAccount(w, r)
	if !ok {
		return
	}
	if !recentStrongVerification(session, p.now()) {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "STEP_UP_REQUIRED")
		return
	}
	repository := p.workspaceDeviceService()
	if repository == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || mediaType != "application/json" {
		writeWorkspaceDeviceResult(w, http.StatusUnsupportedMediaType, "INVALID_REQUEST")
		return
	}
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096))
	decoder.DisallowUnknownFields()
	var input workspaceRegistrationRequest
	if decoder.Decode(&input) != nil || decoder.Decode(new(any)) != io.EOF {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	id, parseErr := uuid.Parse(input.ID)
	signing, signingErr := base64.RawURLEncoding.Strict().DecodeString(input.SigningPublicKey)
	exchange, exchangeErr := base64.RawURLEncoding.Strict().DecodeString(input.ExchangePublicKey)
	if parseErr != nil || id == uuid.Nil || id.String() != input.ID || input.Type != store.DeviceTypeWeb ||
		input.Name != "Web 浏览器" || input.KeyID != "web-v1-"+input.ID || signingErr != nil ||
		len(signing) != ed25519.PublicKeySize || exchangeErr != nil || len(exchange) != 32 {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_DEVICE")
		return
	}
	nonce, nonceErr := base64.RawURLEncoding.Strict().DecodeString(input.Nonce)
	signature, sigErr := base64.RawURLEncoding.Strict().DecodeString(input.Signature)
	delta := p.now().Sub(time.UnixMilli(input.TimestampMS))
	canonical := input.canonical(accountID)
	if delta < -time.Minute || delta > time.Minute || nonceErr != nil || len(nonce) < 16 || len(nonce) > 32 ||
		sigErr != nil || len(signature) != ed25519.SignatureSize || !ed25519.Verify(signing, canonical, signature) {
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "INVALID_PROOF")
		return
	}
	unused, err := p.config.WorkspaceNonces.Consume(r.Context(), "workspace-register:"+id.String(), input.Nonce, 2*time.Minute)
	if err != nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	if !unused {
		writeWorkspaceDeviceResult(w, http.StatusConflict, "REPLAYED_PROOF")
		return
	}
	_, _, _, err = repository.RegisterDevice(r.Context(), p.workspaceSubject(session), store.RegisterDeviceInput{
		ID: id, Type: store.DeviceTypeWeb, Name: input.Name, SigningPublicKey: signing, ExchangePublicKey: exchange, KeyID: input.KeyID,
	}, uuid.NewString())
	switch {
	case err == nil:
		writeWorkspaceDeviceResult(w, http.StatusCreated, "TRUSTED")
	case errors.Is(err, store.ErrDenied):
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "ACCOUNT_UNAVAILABLE")
	case errors.Is(err, store.ErrConflict):
		writeWorkspaceDeviceResult(w, http.StatusConflict, "ALREADY_REGISTERED")
	default:
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
	}
}

func (p *Portal) workspaceSubject(session webSession) [32]byte {
	return auth.SubjectHash(p.config.SubjectKey, auth.Identity{Issuer: p.config.Issuer, Subject: session.Subject})
}

func (p *Portal) workspaceDeviceStatus(w http.ResponseWriter, r *http.Request) {
	if _, _, ok := p.workspaceProofDevice(w, r); ok {
		writeWorkspaceDeviceResult(w, http.StatusOK, "TRUSTED")
	}
}

func (p *Portal) workspaceProofDevice(w http.ResponseWriter, r *http.Request) (webSession, auth.Device, bool) {
	session, accountID, ok := p.workspaceDeviceAccount(w, r)
	if !ok {
		return webSession{}, auth.Device{}, false
	}
	repository := p.workspaceDeviceService()
	if repository == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return webSession{}, auth.Device{}, false
	}
	id, err := uuid.Parse(r.Header.Get("X-TermLink-Device"))
	if err != nil || id == uuid.Nil || r.ContentLength > 0 {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return webSession{}, auth.Device{}, false
	}
	if r.ContentLength < 0 && r.Body != nil {
		var probe [1]byte
		n, readErr := r.Body.Read(probe[:])
		if n > 0 || (readErr != nil && !errors.Is(readErr, io.EOF)) {
			writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
			return webSession{}, auth.Device{}, false
		}
		r.Body = http.NoBody
	}
	device, err := repository.LoadDeviceForSubject(r.Context(), p.workspaceSubject(session), id)
	if errors.Is(err, store.ErrNotFound) || (err == nil && device.Type != store.DeviceTypeWeb) {
		writeWorkspaceDeviceResult(w, http.StatusNotFound, "UNREGISTERED")
		return webSession{}, auth.Device{}, false
	}
	if errors.Is(err, auth.ErrDeviceDisabled) || (err == nil && device.TrustState != "TRUSTED") {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "DEVICE_UNAVAILABLE")
		return webSession{}, auth.Device{}, false
	}
	if err != nil || device.UserID != accountID {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return webSession{}, auth.Device{}, false
	}
	proof := auth.Middleware{Nonces: p.config.WorkspaceNonces, Clock: p.now}
	if proof.VerifyBrowserDeviceProof(r, device) != nil {
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "INVALID_PROOF")
		return webSession{}, auth.Device{}, false
	}
	return session, device, true
}

func (input workspaceRegistrationRequest) canonical(accountID uuid.UUID) []byte {
	return []byte(strings.Join([]string{
		"TERMLINK-WORKSPACE-DEVICE-REGISTER-V1", input.ID, input.Type, input.Name,
		input.SigningPublicKey, input.ExchangePublicKey, input.KeyID,
		strconv.FormatInt(input.TimestampMS, 10), input.Nonce, accountID.String(),
	}, "\n"))
}
