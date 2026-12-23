package webportal

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"time"

	"github.com/google/uuid"
	"github.com/gorilla/websocket"
	"github.com/termlink/termlink/server/internal/auth"
	"github.com/termlink/termlink/server/internal/controllease"
	"github.com/termlink/termlink/server/internal/store"
)

const (
	workspaceRelayPath     = "/app/relay/connect"
	workspaceRelayCookie   = "__Secure-termlink-workspace-relay"
	workspaceRelayTTL      = 30 * time.Second
	workspaceSessionTTL    = 30 * time.Minute
	workspaceLeaseDuration = 30 * time.Second
)

type workspaceRelayGrant struct {
	ID        string
	Origin    string
	Session   string
	AccountID uuid.UUID
	DeviceID  uuid.UUID
	Expires   int64
}

func (p *Portal) workspaceRelayTicket(w http.ResponseWriter, r *http.Request) {
	if p.config.WorkspaceRelay == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	session, device, ok := p.workspaceProofDevice(w, r)
	if !ok {
		return
	}
	id, err := randomText(32)
	if err != nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	expires := p.now().Add(workspaceRelayTTL)
	grant := workspaceRelayGrant{
		ID: id, Origin: p.workspaceOrigin(r), Session: session.CSRF,
		AccountID: device.UserID, DeviceID: device.ID, Expires: expires.UnixMilli(),
	}
	sealed, err := p.workspaceRelayCodec.seal(grant)
	if err != nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	p.setWorkspaceRelayCookie(w, sealed, expires, int(workspaceRelayTTL.Seconds()))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusNoContent)
}

func (p *Portal) setWorkspaceRelayCookie(w http.ResponseWriter, value string, expiry time.Time, maxAge int) {
	http.SetCookie(w, &http.Cookie{Name: workspaceRelayCookie, Value: value, Path: workspaceRelayPath,
		Secure: true, HttpOnly: true, SameSite: http.SameSiteStrictMode, Expires: expiry, MaxAge: maxAge})
}

func (p *Portal) workspaceRelayConnect(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	repository := p.workspaceDeviceService()
	if repository == nil || p.config.WorkspaceRelay == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	if r.Method != http.MethodGet || r.URL.RawQuery != "" || r.URL.ForceQuery || !websocket.IsWebSocketUpgrade(r) {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	origin := p.workspaceOrigin(r)
	session, sessionErr := p.readSession(r)
	cookie, cookieErr := r.Cookie(workspaceRelayCookie)
	var grant workspaceRelayGrant
	if origin == "" || sessionErr != nil || cookieErr != nil || p.workspaceRelayCodec.open(cookie.Value, &grant) != nil ||
		grant.Expires <= p.now().UnixMilli() || grant.ID == "" || grant.Expires > p.now().Add(workspaceRelayTTL).UnixMilli() || grant.Origin != origin ||
		!constantTextEqual(grant.Session, session.CSRF) {
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "INVALID_RELAY_TICKET")
		return
	}
	account, err := p.currentAccount(r.Context(), session)
	if err != nil || account.ID != grant.AccountID || account.Role != store.Role(session.Role) {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "ACCOUNT_UNAVAILABLE")
		return
	}
	device, err := repository.LoadDeviceForSubject(r.Context(), p.workspaceSubject(session), grant.DeviceID)
	if err != nil || device.ID != grant.DeviceID || device.UserID != account.ID || device.Type != store.DeviceTypeWeb || device.TrustState != "TRUSTED" {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "DEVICE_UNAVAILABLE")
		return
	}
	unused, err := p.config.WorkspaceNonces.Consume(r.Context(), "workspace-relay-ticket", grant.ID, workspaceRelayTTL)
	if err != nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	if !unused {
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "INVALID_RELAY_TICKET")
		return
	}
	terminalExpires := p.now().Add(workspaceSessionTTL)
	if sessionExpiry := time.UnixMilli(session.ExpiresAtMS); sessionExpiry.Before(terminalExpires) {
		terminalExpires = sessionExpiry
	}
	clearCookie := (&http.Cookie{
		Name: workspaceRelayCookie, Value: "", Path: workspaceRelayPath,
		Secure: true, HttpOnly: true, SameSite: http.SameSiteStrictMode,
		Expires: time.Unix(0, 0).UTC(), MaxAge: -1,
	}).String()
	p.config.WorkspaceRelay.ServeHTTP(w, auth.WithBrowserRelayDevice(r, device, terminalExpires, clearCookie))
}

type workspaceCatalogRepository interface {
	WorkspaceCatalogHost(ctx context.Context, userID, browserID, pcID uuid.UUID) (store.WorkspaceCatalogHost, error)
}

func (p *Portal) workspaceCatalogHost(w http.ResponseWriter, r *http.Request) {
	_, device, ok := p.workspaceProofDevice(w, r)
	if !ok {
		return
	}
	repository, ok := p.config.Repository.(workspaceCatalogRepository)
	if !ok || p.config.WorkspaceRelay == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	pcID, err := uuid.Parse(r.PathValue("pc"))
	if err != nil || pcID == uuid.Nil || pcID.String() != r.PathValue("pc") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	host, err := repository.WorkspaceCatalogHost(r.Context(), device.UserID, device.ID, pcID)
	if errors.Is(err, store.ErrDenied) {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "HOST_UNAVAILABLE")
		return
	}
	if err != nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	_ = json.NewEncoder(w).Encode(host)
}

type workspaceLeaseResponse struct {
	LeaseID     string `json:"lease_id"`
	Version     int64  `json:"version"`
	ExpiresAtMS int64  `json:"expires_at_ms"`
}

func (p *Portal) workspaceLeaseRequest(w http.ResponseWriter, r *http.Request) (auth.Device, uuid.UUID, controllease.Service, bool) {
	_, device, ok := p.workspaceProofDevice(w, r)
	if !ok {
		return auth.Device{}, uuid.Nil, controllease.Service{}, false
	}
	coordinator, coordOK := p.config.WorkspaceNonces.(controllease.Coordinator)
	leaseStore, storeOK := p.config.Repository.(controllease.Store)
	if !coordOK || !storeOK || p.config.WorkspaceRelay == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return auth.Device{}, uuid.Nil, controllease.Service{}, false
	}
	sessionID, err := uuid.Parse(r.PathValue("id"))
	if err != nil || sessionID == uuid.Nil || sessionID.String() != r.PathValue("id") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return auth.Device{}, uuid.Nil, controllease.Service{}, false
	}
	return device, sessionID, controllease.Service{Store: leaseStore, Coordinator: coordinator}, true
}

func writeWorkspaceLeaseError(w http.ResponseWriter, err error, conflictCode string) {
	switch {
	case errors.Is(err, controllease.ErrPermissionDenied), errors.Is(err, store.ErrDenied):
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "CONTROL_NOT_GRANTED")
	case errors.Is(err, controllease.ErrLeaseHeld), errors.Is(err, controllease.ErrLeaseNotHeld), errors.Is(err, store.ErrConflict):
		writeWorkspaceDeviceResult(w, http.StatusConflict, conflictCode)
	default:
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
	}
}

func (p *Portal) workspaceAcquireLease(w http.ResponseWriter, r *http.Request) {
	device, sessionID, service, ok := p.workspaceLeaseRequest(w, r)
	if !ok {
		return
	}
	lease, err := service.Acquire(store.WithWorkspaceTerminalRoute(r.Context()), device.UserID, device.ID, sessionID, workspaceLeaseDuration, "")
	if err != nil {
		writeWorkspaceLeaseError(w, err, "LEASE_CONFLICT")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	_ = json.NewEncoder(w).Encode(workspaceLeaseResponse{
		LeaseID:     lease.ID.String(),
		Version:     lease.Version,
		ExpiresAtMS: lease.ExpiresAt.UnixMilli(),
	})
}

func (p *Portal) workspaceRenewLease(w http.ResponseWriter, r *http.Request) {
	device, sessionID, service, ok := p.workspaceLeaseRequest(w, r)
	if !ok {
		return
	}
	leaseID, err := uuid.Parse(r.PathValue("leaseId"))
	if err != nil || leaseID == uuid.Nil || leaseID.String() != r.PathValue("leaseId") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	result, err := service.Renew(store.WithWorkspaceTerminalRoute(r.Context()), device.UserID, device.ID, sessionID, leaseID, workspaceLeaseDuration, "")
	if err != nil {
		writeWorkspaceLeaseError(w, err, "LEASE_LOST")
		return
	}
	if result.Expired {
		writeWorkspaceDeviceResult(w, http.StatusConflict, "LEASE_LOST")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	_ = json.NewEncoder(w).Encode(workspaceLeaseResponse{
		LeaseID:     result.Lease.ID.String(),
		Version:     result.Lease.Version,
		ExpiresAtMS: result.Lease.ExpiresAt.UnixMilli(),
	})
}

func (p *Portal) workspaceReleaseLease(w http.ResponseWriter, r *http.Request) {
	device, sessionID, service, ok := p.workspaceLeaseRequest(w, r)
	if !ok {
		return
	}
	leaseID, err := uuid.Parse(r.PathValue("leaseId"))
	if err != nil || leaseID == uuid.Nil || leaseID.String() != r.PathValue("leaseId") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	if err := service.Release(store.WithWorkspaceTerminalRoute(r.Context()), device.UserID, device.ID, sessionID, leaseID, ""); err != nil {
		writeWorkspaceLeaseError(w, err, "LEASE_LOST")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusNoContent)
}
