package webportal

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"slices"
	"strings"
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
	cookieName := workspaceRelayCookieName(id)
	p.setWorkspaceRelayCookie(w, cookieName, sealed, expires, int(workspaceRelayTTL.Seconds()))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusNoContent)
}

func workspaceRelayCookieName(ticketID string) string {
	suffix := ticketID
	if len(suffix) > 12 {
		suffix = suffix[:12]
	}
	return workspaceRelayCookie + "-" + suffix
}

func (p *Portal) setWorkspaceRelayCookie(w http.ResponseWriter, name, value string, expiry time.Time, maxAge int) {
	http.SetCookie(w, &http.Cookie{Name: name, Value: value, Path: workspaceRelayPath,
		Secure: true, HttpOnly: true, SameSite: http.SameSiteStrictMode, Expires: expiry, MaxAge: maxAge})
}

type workspaceRelayGrantCandidate struct {
	cookieName string
	grant      workspaceRelayGrant
}

func (p *Portal) workspaceRelayGrantCandidates(r *http.Request, origin string, session webSession) []workspaceRelayGrantCandidate {
	nowMS := p.now().UnixMilli()
	maxExpiresMS := p.now().Add(workspaceRelayTTL).UnixMilli()
	var candidates []workspaceRelayGrantCandidate
	for _, cookie := range r.Cookies() {
		if cookie.Name != workspaceRelayCookie && !strings.HasPrefix(cookie.Name, workspaceRelayCookie+"-") {
			continue
		}
		var candidate workspaceRelayGrant
		if p.workspaceRelayCodec.open(cookie.Value, &candidate) != nil ||
			candidate.Expires <= nowMS || candidate.ID == "" || candidate.Expires > maxExpiresMS ||
			candidate.Origin != origin || !constantTextEqual(candidate.Session, session.CSRF) {
			continue
		}
		candidates = append(candidates, workspaceRelayGrantCandidate{cookieName: cookie.Name, grant: candidate})
	}
	slices.SortFunc(candidates, func(a, b workspaceRelayGrantCandidate) int {
		if a.grant.Expires > b.grant.Expires {
			return -1
		}
		if a.grant.Expires < b.grant.Expires {
			return 1
		}
		return 0
	})
	return candidates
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
	var candidates []workspaceRelayGrantCandidate
	if origin != "" && sessionErr == nil {
		candidates = p.workspaceRelayGrantCandidates(r, origin, session)
	}
	if len(candidates) == 0 {
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "INVALID_RELAY_TICKET")
		return
	}
	account, err := p.currentAccount(r.Context(), session)
	if err != nil || account.Role != store.Role(session.Role) {
		writeWorkspaceDeviceResult(w, http.StatusForbidden, "ACCOUNT_UNAVAILABLE")
		return
	}
	var chosenCookie string
	var chosenDevice auth.Device
	accountMismatch := false
	deviceUnavailable := false
	for _, item := range candidates {
		if account.ID != item.grant.AccountID {
			accountMismatch = true
			continue
		}
		device, devErr := repository.LoadDeviceForSubject(r.Context(), p.workspaceSubject(session), item.grant.DeviceID)
		if devErr != nil || device.ID != item.grant.DeviceID || device.UserID != account.ID || device.Type != store.DeviceTypeWeb || device.TrustState != "TRUSTED" {
			deviceUnavailable = true
			continue
		}
		unused, consumeErr := p.config.WorkspaceNonces.Consume(r.Context(), "workspace-relay-ticket", item.grant.ID, workspaceRelayTTL)
		if consumeErr != nil {
			writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
			return
		}
		if unused {
			chosenCookie = item.cookieName
			chosenDevice = device
			break
		}
	}
	if chosenCookie == "" {
		if deviceUnavailable {
			writeWorkspaceDeviceResult(w, http.StatusForbidden, "DEVICE_UNAVAILABLE")
			return
		}
		if accountMismatch {
			writeWorkspaceDeviceResult(w, http.StatusForbidden, "ACCOUNT_UNAVAILABLE")
			return
		}
		writeWorkspaceDeviceResult(w, http.StatusUnauthorized, "INVALID_RELAY_TICKET")
		return
	}
	terminalExpires := p.now().Add(workspaceSessionTTL)
	if sessionExpiry := time.UnixMilli(session.ExpiresAtMS); sessionExpiry.Before(terminalExpires) {
		terminalExpires = sessionExpiry
	}
	clearCookie := (&http.Cookie{
		Name: chosenCookie, Value: "", Path: workspaceRelayPath,
		Secure: true, HttpOnly: true, SameSite: http.SameSiteStrictMode,
		Expires: time.Unix(0, 0).UTC(), MaxAge: -1,
	}).String()
	p.config.WorkspaceRelay.ServeHTTP(w, auth.WithBrowserRelayDevice(r, chosenDevice, terminalExpires, clearCookie))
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

func workspaceTraceID(r *http.Request) string {
	if trace := strings.TrimSpace(r.Header.Get("X-Request-Id")); trace != "" && len(trace) <= 128 {
		return trace
	}
	return uuid.NewString()
}

func (p *Portal) workspaceLeaseRequest(w http.ResponseWriter, r *http.Request) (auth.Device, uuid.UUID, string, controllease.Service, bool) {
	_, device, ok := p.workspaceProofDevice(w, r)
	if !ok {
		return auth.Device{}, uuid.Nil, "", controllease.Service{}, false
	}
	coordinator, coordOK := p.config.WorkspaceNonces.(controllease.Coordinator)
	leaseStore, storeOK := p.config.Repository.(controllease.Store)
	if !coordOK || !storeOK || p.config.WorkspaceRelay == nil {
		writeWorkspaceDeviceResult(w, http.StatusServiceUnavailable, "WORKSPACE_UNAVAILABLE")
		return auth.Device{}, uuid.Nil, "", controllease.Service{}, false
	}
	sessionID, err := uuid.Parse(r.PathValue("id"))
	if err != nil || sessionID == uuid.Nil || sessionID.String() != r.PathValue("id") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return auth.Device{}, uuid.Nil, "", controllease.Service{}, false
	}
	trace := workspaceTraceID(r)
	service := controllease.Service{
		Store:       leaseStore,
		Coordinator: coordinator,
		OnRollback: func(ctx context.Context, stage string, rollbackErr error, sid, lid uuid.UUID) {
			slog.WarnContext(ctx, "workspace lease rollback failed",
				slog.String("stage", stage),
				slog.String("trace_id", trace),
				slog.String("session_id", sid.String()),
				slog.String("lease_id", lid.String()),
				slog.String("error_type", fmt.Sprintf("%T", rollbackErr)))
		},
	}
	return device, sessionID, trace, service, true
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
	device, sessionID, trace, service, ok := p.workspaceLeaseRequest(w, r)
	if !ok {
		return
	}
	lease, err := service.Acquire(store.WithWorkspaceTerminalRoute(r.Context()), device.UserID, device.ID, sessionID, workspaceLeaseDuration, trace)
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
	device, sessionID, trace, service, ok := p.workspaceLeaseRequest(w, r)
	if !ok {
		return
	}
	leaseID, err := uuid.Parse(r.PathValue("leaseId"))
	if err != nil || leaseID == uuid.Nil || leaseID.String() != r.PathValue("leaseId") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	result, err := service.Renew(store.WithWorkspaceTerminalRoute(r.Context()), device.UserID, device.ID, sessionID, leaseID, workspaceLeaseDuration, trace)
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
	device, sessionID, trace, service, ok := p.workspaceLeaseRequest(w, r)
	if !ok {
		return
	}
	leaseID, err := uuid.Parse(r.PathValue("leaseId"))
	if err != nil || leaseID == uuid.Nil || leaseID.String() != r.PathValue("leaseId") {
		writeWorkspaceDeviceResult(w, http.StatusBadRequest, "INVALID_REQUEST")
		return
	}
	if err := service.Release(store.WithWorkspaceTerminalRoute(r.Context()), device.UserID, device.ID, sessionID, leaseID, trace); err != nil {
		writeWorkspaceLeaseError(w, err, "LEASE_LOST")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusNoContent)
}
