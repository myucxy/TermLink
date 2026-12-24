package webportal

import (
	"bytes"
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"os"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/gorilla/websocket"
	"github.com/termlink/termlink/server/internal/auth"
	"github.com/termlink/termlink/server/internal/kv"
	"github.com/termlink/termlink/server/internal/migrate"
	"github.com/termlink/termlink/server/internal/presence"
	"github.com/termlink/termlink/server/internal/realtime"
	"github.com/termlink/termlink/server/internal/realtimewire"
	"github.com/termlink/termlink/server/internal/store"
)

func TestWorkspacePostgresThroughTLSProxy(t *testing.T) {
	dsn := os.Getenv("TERMLINK_INTEGRATION_DATABASE_URL")
	if dsn == "" {
		t.Skip("TERMLINK_INTEGRATION_DATABASE_URL is required")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
	defer cancel()
	if err := migrate.Up(ctx, dsn); err != nil {
		t.Fatal(err)
	}
	repo, err := store.Open(ctx, dsn)
	if err != nil {
		t.Fatal(err)
	}
	defer repo.Close()
	portal := newTestPortal(t, &testOIDCFlow{})
	portal.config.Clock = time.Now
	repo.AutoTrustDevices = true
	portal.config.Repository = repo
	portal.config.Presence = presence.New(0)
	coordinator, err := kv.NewMemoryCoordinator(repo)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = coordinator.Close() }()
	portal.config.WorkspaceNonces = coordinator
	hub := realtime.NewHub(repo, coordinator, nil)
	defer func() { _ = hub.Close(context.Background()) }()
	portal.config.WorkspaceRelay = hub.Handler()
	portal.config.WorkspaceTerminalCore = []byte("\x00asm\x01\x00\x00\x00")

	exec := func(query string, args ...any) {
		t.Helper()
		if _, err := repo.Pool.Exec(ctx, query, args...); err != nil {
			t.Fatal(err)
		}
	}
	ownerID, otherID := uuid.New(), uuid.New()
	defer func() {
		if _, err := repo.Pool.Exec(context.Background(), `DELETE FROM users WHERE id IN ($1,$2)`, ownerID, otherID); err != nil {
			t.Errorf("clear workspace fixtures: %v", err)
		}
	}()
	for _, id := range []uuid.UUID{ownerID, otherID} {
		hash := auth.SubjectHash(portal.config.SubjectKey, auth.Identity{Issuer: portal.config.Issuer, Subject: id.String()})
		exec(`INSERT INTO users(id,oidc_subject_hash) VALUES($1,$2)`, id, hash[:])
	}

	seedPC := func(userID uuid.UUID, name, trust string, publish, fresh, routing bool) (uuid.UUID, uuid.UUID) {
		t.Helper()
		pcID, deviceID := uuid.New(), uuid.New()
		// Derive unique, fixed-width placeholder public keys from this fixture ID.
		key := append(append([]byte(nil), deviceID[:]...), deviceID[:]...)
		exec(`INSERT INTO devices(id,user_id,device_type,name,signing_public_key,exchange_public_key,key_id,trust_state,last_seen_at,approved_by)
		      VALUES($1,$2,'PC_AGENT',$3,$4,$4,$5,$6,now(),$1)`, deviceID, userID, name, key, deviceID.String(), trust)
		if publish {
			exec(`INSERT INTO pcs(id,owner_user_id,device_id,name,agent_version,remote_routing_enabled,last_seen_at,session_heartbeat_capable,session_heartbeat_enabled_at)
			      VALUES($1,$2,$3,$4,'test',$5,CASE WHEN $6::boolean THEN now() ELSE now()-interval '1 hour' END,true,now())`,
				pcID, userID, deviceID, name, routing, fresh)
		}
		return pcID, deviceID
	}
	freshPC, _ := seedPC(ownerID, "Database heartbeat", "TRUSTED", true, true, false)
	_, staleDevice := seedPC(ownerID, "Active Relay", "TRUSTED", true, false, true)
	disabledPC, disabledDevice := seedPC(ownerID, "Disabled workstation", "TRUSTED", true, true, true)
	_, _ = seedPC(ownerID, "Pending enrollment", "PENDING", false, true, true)
	_, revokedDevice := seedPC(ownerID, "Revoked workstation", "REVOKED", true, true, true)
	otherPC, _ := seedPC(otherID, "Other account host", "TRUSTED", true, true, true)
	exec(`UPDATE devices SET disabled_at=now() WHERE id=$1`, disabledDevice)
	portal.config.Presence.Register(ownerID, staleDevice, uuid.New(), "pc")
	portal.config.Presence.Register(ownerID, disabledDevice, uuid.New(), "pc")
	portal.config.Presence.Register(ownerID, revokedDevice, uuid.New(), "pc")
	pcPublic, pcPrivate, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	freshDevice := uuid.Nil
	if err := repo.Pool.QueryRow(ctx, `SELECT device_id FROM pcs WHERE id=$1`, freshPC).Scan(&freshDevice); err != nil {
		t.Fatal(err)
	}
	exec(`UPDATE devices SET signing_public_key=$2 WHERE id=$1`, freshDevice, pcPublic)
	exec(`UPDATE pcs SET remote_routing_enabled=true,capabilities=ARRAY['host_session_catalog_v1'] WHERE id=$1`, freshPC)

	seedSession := func(pcID uuid.UUID, state string) uuid.UUID {
		t.Helper()
		id := uuid.New()
		exec(`INSERT INTO sessions(id,pc_id,shell_type,title_cipher,state,columns,rows,last_seen_at)
		      VALUES($1,$2,'test',convert_to('PRIVATE_TITLE_SENTINEL','UTF8'),$3,80,24,now())`, id, pcID, state)
		return id
	}
	activeSession := seedSession(freshPC, "RUNNING")
	disabledSession := seedSession(disabledPC, "RUNNING")
	deletedSession := seedSession(freshPC, "DELETED")
	otherSession := seedSession(otherPC, "RUNNING")
	// Both live and stale RUNNING rows predate every recent history row.
	exec(`UPDATE sessions SET created_at=now()-interval '5 days' WHERE id IN ($1,$2)`, activeSession, disabledSession)
	exec(`INSERT INTO sessions(id,pc_id,shell_type,state,columns,rows,created_at)
	      SELECT gen_random_uuid(),$1,'test','EXITED',80,24,now()-n*interval '1 hour' FROM generate_series(1,60) AS n`, freshPC)

	mux := http.NewServeMux()
	native := auth.Middleware{Tokens: workspaceIntegrationToken{auth.Identity{Issuer: portal.config.Issuer, Subject: ownerID.String()}},
		Devices: repo, Nonces: workspaceNonceFixture{}, SubjectKey: portal.config.SubjectKey, Clock: portal.now}
	mux.Handle("GET /native", native.Authenticate(hub.Handler()))
	mux.Handle("/", portal.Handler())
	backend := httptest.NewServer(mux)
	defer backend.Close()
	upstream, err := url.Parse(backend.URL)
	if err != nil {
		t.Fatal(err)
	}
	proxy := httptest.NewTLSServer(httputil.NewSingleHostReverseProxy(upstream))
	defer proxy.Close()
	origin, err := url.Parse(proxy.URL)
	if err != nil {
		t.Fatal(err)
	}
	client := proxy.Client()
	client.Jar, err = cookiejar.New(nil)
	if err != nil {
		t.Fatal(err)
	}
	client.CheckRedirect = func(_ *http.Request, _ []*http.Request) error { return http.ErrUseLastResponse }
	request := func(method, path string, want int) (http.Header, string) {
		t.Helper()
		req, err := http.NewRequestWithContext(ctx, method, proxy.URL+path, nil)
		if err != nil {
			t.Fatal(err)
		}
		response, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer response.Body.Close()
		body, err := io.ReadAll(response.Body)
		if err != nil || response.StatusCode != want {
			t.Fatalf("%s %s: status %d, want %d, body %s, read error %v", method, path, response.StatusCode, want, body, err)
		}
		return response.Header, string(body)
	}
	headers, _ := request(http.MethodGet, workspacePath, http.StatusSeeOther)
	if headers.Get("Location") != "/login?return_to=/app/" || headers.Get("Cache-Control") != "no-store" {
		t.Fatalf("TLS proxy changed anonymous redirect: %v", headers)
	}
	session := webSession{Subject: ownerID.String(), Role: string(store.RoleUser), CSRF: "test-csrf", ExpiresAtMS: portal.now().Add(webSessionTTL).UnixMilli(), SensitiveMethod: sensitiveMethodPassword, SensitiveVerifiedAtMS: portal.now().UnixMilli()}
	encoded, err := portal.sessionCodec.seal(session)
	if err != nil {
		t.Fatal(err)
	}
	client.Jar.SetCookies(origin, []*http.Cookie{{Name: sessionCookieName, Value: encoded, Path: "/", Secure: true, HttpOnly: true}})
	_, home := request(http.MethodGet, "/", http.StatusOK)
	if !strings.Contains(home, `href="/app/"`) {
		t.Fatal("home does not link to the current instance's workspace")
	}
	_, account := request(http.MethodGet, "/account", http.StatusOK)
	if !strings.Contains(account, `href="/app/"`) {
		t.Fatal("account portal does not link to the workspace")
	}
	headers, body := request(http.MethodGet, workspacePath, http.StatusOK)
	if headers.Get("Cache-Control") != "no-store" || !strings.Contains(headers.Get("Content-Security-Policy"), "script-src 'self'") {
		t.Fatalf("unexpected workspace headers: %v", headers)
	}
	rowContains := func(name string, texts ...string) {
		t.Helper()
		for _, row := range strings.Split(body, "</tr>") {
			if strings.Contains(row, name) {
				for _, text := range texts {
					if !strings.Contains(row, text) {
						t.Errorf("row for %s omits %s", name, text)
					}
				}
				return
			}
		}
		t.Errorf("missing workspace row %s", name)
	}
	rowContains("Database heartbeat", "在线", "已开启")
	rowContains("Active Relay", "在线", "已开启")
	rowContains("Disabled workstation", "离线", "不可用")
	rowContains("Pending enrollment", "离线", "不可用")
	rowContains("Revoked workstation", "离线", "不可用")
	rowContains(activeSession.String()[:8], "运行中")
	rowContains(disabledSession.String()[:8], "状态待同步")
	for _, text := range []string{otherSession.String()[:8], deletedSession.String()[:8], "Other account host", "PRIVATE_TITLE_SENTINEL", origin.Host} {
		if strings.Contains(body, text) {
			t.Errorf("workspace exposed %s", text)
		}
	}
	if got := strings.Count(body, "已结束"); got != 48 {
		t.Errorf("workspace rendered %d ended sessions, want 48 after bounding to 50 rows", got)
	}
	if strings.Contains(body, `rel="next"`) || strings.Index(body, "已结束") < strings.Index(body, shortID(activeSession)) {
		t.Error("workspace must show old running sessions first and must not paginate history")
	}
	accountSessions, err := repo.ListUserPortalSessions(ctx, ownerID, store.UserPortalPageRequest{Limit: 50})
	if err != nil || len(accountSessions) != 50 || slices.ContainsFunc(accountSessions, func(s store.UserPortalSession) bool {
		return s.State != "EXITED"
	}) {
		t.Fatalf("account sessions must retain newest-first history: %d rows, err=%v", len(accountSessions), err)
	}
	// Cross the page boundary inside a single timestamp. The UUID breaks ties,
	// and the older running rows must still precede much newer history on page 2.
	tied := make([]uuid.UUID, 53)
	for i := range tied {
		tied[i] = uuid.New()
		tied[i][0] = byte(len(tied) - i)
	}
	exec(`INSERT INTO sessions(id,pc_id,shell_type,state,columns,rows,created_at,last_seen_at)
	      SELECT id,$1,'test','RUNNING',80,24,now()-interval '4 days',now() FROM unnest($2::uuid[]) AS id`, freshPC, tied)
	_, firstPage := request(http.MethodGet, workspacePath, http.StatusOK)
	_, lastPage := request(http.MethodGet, nextWorkspacePage(t, firstPage), http.StatusOK)
	if strings.Count(firstPage, ">运行中</span>") != 50 || strings.Contains(firstPage, "已结束") ||
		strings.Count(lastPage, "已结束") != 45 || !strings.Contains(lastPage, shortID(activeSession)) ||
		!strings.Contains(lastPage, shortID(disabledSession)) || strings.Contains(lastPage, `rel="next"`) {
		t.Fatal("unexpected page sizes or history fill for 55 running sessions")
	}
	for i, id := range tied {
		if strings.Contains(firstPage, shortID(id)) != (i < 50) || strings.Contains(lastPage, shortID(id)) != (i >= 50) {
			t.Errorf("session %s lost, duplicated or on wrong page", id)
		}
	}
	exec(`DELETE FROM sessions WHERE pc_id=$1 AND id=ANY($2::uuid[])`, freshPC, tied)
	_, head := request(http.MethodHead, workspacePath, http.StatusOK)
	if head != "" {
		t.Fatal("HEAD returned a body")
	}
	registration, private := signedWorkspaceRegistration(t, portal.now(), ownerID)
	deviceID := uuid.MustParse(registration.ID)
	missingSubject := sha256.Sum256([]byte(uuid.NewString()))
	if _, _, _, err := repo.RegisterDevice(ctx, missingSubject, store.RegisterDeviceInput{ID: uuid.New(), Type: store.DeviceTypeWeb}, "workspace-unknown-account"); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("workspace registration for unknown subject: %v", err)
	}
	postDevice := func(path string, data []byte, proof map[string]string, want int, state string) {
		t.Helper()
		r, err := http.NewRequestWithContext(ctx, http.MethodPost, proxy.URL+path, bytes.NewReader(data))
		if err != nil {
			t.Fatal(err)
		}
		r.Header.Set("Content-Type", "application/json")
		r.Header.Set("Origin", proxy.URL)
		r.Header.Set("X-TermLink-CSRF", session.CSRF)
		for name, value := range proof {
			r.Header.Set(name, value)
		}
		response, err := client.Do(r)
		if err != nil {
			t.Fatal(err)
		}
		defer response.Body.Close()
		var result struct{ State string }
		if err := json.NewDecoder(response.Body).Decode(&result); err != nil || response.StatusCode != want || result.State != state {
			t.Fatalf("POST %s returned %d %q (%v), want %d %q", path, response.StatusCode, result.State, err, want, state)
		}
	}
	payload, err := json.Marshal(registration)
	if err != nil {
		t.Fatal(err)
	}
	postDevice("/app/device/register", payload, nil, http.StatusCreated, "TRUSTED")
	postDevice("/app/device/register", payload, nil, http.StatusConflict, "REPLAYED_PROOF")
	_, devices := request(http.MethodGet, "/account?section=devices", http.StatusOK)
	if !strings.Contains(devices, "Web 浏览器") {
		t.Fatal("browser enrollment is not visible in owned devices")
	}
	statusProof := func() map[string]string {
		return workspaceStatusProof(private, deviceID, "/app/device/status", portal.now())
	}

	ticketRequest, err := http.NewRequestWithContext(ctx, http.MethodPost, proxy.URL+"/app/relay/ticket", nil)
	if err != nil {
		t.Fatal(err)
	}
	ticketRequest.Header.Set("Origin", proxy.URL)
	ticketRequest.Header.Set("X-TermLink-CSRF", session.CSRF)
	for k, v := range workspaceStatusProof(private, deviceID, "/app/relay/ticket", portal.now()) {
		ticketRequest.Header.Set(k, v)
	}
	ticketResponse, err := client.Do(ticketRequest)
	if err != nil {
		t.Fatal(err)
	}
	ticketResponse.Body.Close()
	if ticketResponse.StatusCode != http.StatusNoContent {
		t.Fatalf("ticket HTTP %d", ticketResponse.StatusCode)
	}
	var grant *http.Cookie
	for _, c := range ticketResponse.Cookies() {
		if strings.HasPrefix(c.Name, workspaceRelayCookie+"-") {
			grant = c
			break
		}
	}
	if grant == nil || grant.Path != workspaceRelayPath || !grant.HttpOnly || !grant.Secure || grant.SameSite != http.SameSiteStrictMode {
		t.Fatalf("invalid relay ticket cookie: %+v", grant)
	}
	if host, err := repo.WorkspaceCatalogHost(ctx, ownerID, deviceID, freshPC); err != nil || host.DeviceID != freshDevice || host.KeyEpoch < 1 {
		t.Fatalf("catalog host: %+v %v", host, err)
	}
	if _, err := repo.WorkspaceCatalogHost(ctx, ownerID, deviceID, otherPC); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("foreign catalog host: %v", err)
	}
	if _, err := repo.SessionCleanupDevice(ctx, ownerID, deviceID, freshPC); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("unscoped browser device must not have AI/cleanup authority: %v", err)
	}
	if _, err := repo.SessionCleanupDevice(store.WithWorkspaceTerminalRoute(ctx), ownerID, deviceID, freshPC); err != nil {
		t.Fatalf("trusted workspace browser device should have AI/cleanup authority under auto-trust: %v", err)
	}
	if _, err := repo.SessionCleanupDevice(store.WithWorkspaceTerminalRoute(ctx), otherID, deviceID, otherPC); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("foreign browser device must not have AI/cleanup authority: %v", err)
	}
	if _, err := repo.SessionRoute(ctx, ownerID, deviceID, activeSession); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("unscoped browser device must not have terminal authority: %v", err)
	}
	if _, err := repo.SessionControlPolicy(ctx, ownerID, deviceID, activeSession); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("unscoped browser device must not have control policy authority: %v", err)
	}
	if routes, err := repo.SessionRoutes(ctx, ownerID, deviceID, []uuid.UUID{activeSession}); err != nil || len(routes) != 0 {
		t.Fatalf("unscoped browser device must not have batch terminal authority: %v %v", routes, err)
	}
	terminalContext := store.WithWorkspaceTerminalRoute(ctx)
	route, err := repo.SessionRoute(terminalContext, ownerID, deviceID, activeSession)
	if err != nil || route.Permission != "MANAGE" || route.PCDeviceID != freshDevice {
		t.Fatalf("browser terminal route must be MANAGE under auto-trust: %+v %v", route, err)
	}
	policy, err := repo.SessionControlPolicy(terminalContext, ownerID, deviceID, activeSession)
	if err != nil || !policy.Valid() || policy.PCDeviceID != freshDevice {
		t.Fatalf("browser control policy must succeed when scoped: %+v %v", policy, err)
	}
	if _, err := repo.SessionControlPolicy(terminalContext, ownerID, deviceID, deletedSession); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("browser control policy must reject deleted session: %v", err)
	}
	if _, err := repo.SessionControlPolicy(terminalContext, otherID, deviceID, activeSession); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("foreign account received control policy: %v", err)
	}
	if routes, err := repo.SessionRoutes(terminalContext, ownerID, deviceID, []uuid.UUID{activeSession, deletedSession}); err != nil || len(routes) != 1 || routes[activeSession].Permission != "MANAGE" {
		t.Fatalf("browser batched routes must retain only the live authorized session: %+v %v", routes, err)
	}
	if _, err := repo.SessionRoute(terminalContext, otherID, deviceID, activeSession); !errors.Is(err, store.ErrDenied) {
		t.Fatalf("foreign account received terminal route: %v", err)
	}
	if _, recipients, err := repo.ListPCGrants(ctx, ownerID, freshDevice, freshPC); err != nil || !slices.ContainsFunc(recipients, func(r store.PCGrantRecord) bool {
		return r.DeviceID == deviceID && r.DeviceType == store.DeviceTypeWeb && r.Permission == "MANAGE"
	}) {
		t.Fatalf("trusted browser missing from owning Agent MANAGE recipients: %v", err)
	}

	dialer := websocket.Dialer{Subprotocols: []string{"termlink.realtime.v1"}, HandshakeTimeout: 3 * time.Second, TLSClientConfig: proxy.Client().Transport.(*http.Transport).TLSClientConfig}
	socketBase := "wss" + strings.TrimPrefix(proxy.URL, "https")
	connectPeer := func(path, role string, header http.Header) (*websocket.Conn, []string) {
		t.Helper()
		socket, response, err := dialer.DialContext(ctx, socketBase+path, header)
		if err != nil {
			t.Fatalf("%s socket failed: %v (%v)", role, err, response)
		}
		t.Cleanup(func() { _ = socket.Close() })
		_ = socket.SetReadDeadline(time.Now().Add(3 * time.Second))
		caps := []string{"cumulative_ack", "e2ee_x25519_chacha20poly1305", "flow_control_v1", "lease_v1", "host_session_catalog_v1", "ai_agent_v1", "host_history_v1", "terminal_attach_v1"}
		if err := socket.WriteJSON(map[string]any{"role": role, "protocol_versions": []int{1}, "capabilities": caps}); err != nil {
			t.Fatal(err)
		}
		var hello struct {
			Type         string
			Capabilities []string
		}
		if err := socket.ReadJSON(&hello); err != nil || hello.Type != "welcome" || !slices.Contains(hello.Capabilities, "host_session_catalog_v1") {
			t.Fatalf("%s welcome=%+v error=%v", role, hello, err)
		}
		return socket, hello.Capabilities
	}
	pcHeaders := http.Header{"Authorization": {"Bearer fixture"}}
	for k, v := range workspaceRequestProof(pcPrivate, freshDevice, http.MethodGet, "/native", portal.now()) {
		pcHeaders.Set(k, v)
	}
	pcSocket, pcCaps := connectPeer("/native", "pc", pcHeaders)
	if !slices.Contains(pcCaps, "ai_agent_v1") {
		t.Fatal("native Agent lost capability")
	}
	webHeaders := http.Header{"Origin": {proxy.URL}, "Cookie": {(&http.Cookie{Name: sessionCookieName, Value: encoded}).String() + "; " + grant.String()}}
	webSocket, caps := connectPeer(workspaceRelayPath, "android", webHeaders)
	if !slices.Contains(caps, "ai_agent_v1") || !slices.Contains(caps, "terminal_attach_v1") || !slices.Contains(caps, "host_history_v1") {
		t.Fatalf("browser workspace negotiation missing required capabilities: %v", caps)
	}
	relayFrame := func(sender, receiver *websocket.Conn, messageType realtimewire.MessageType, direction realtimewire.Direction, senderID, recipientID, route uuid.UUID, seq uint64) {
		t.Helper()
		envelope := realtimewire.Envelope{ProtocolVersion: 1, MessageType: messageType, Direction: direction, SessionID: route[:],
			SenderDeviceID: senderID[:], RecipientDeviceID: recipientID[:], Sequence: seq, SentAtMS: time.Now().UnixMilli(),
			KeyID: []byte("epoch-00000001"), Nonce: make([]byte, 12), Ciphertext: []byte("opaque fixture ciphertext")}
		frame, err := envelope.Marshal()
		if err != nil {
			t.Fatal(err)
		}
		if err := sender.WriteMessage(websocket.BinaryMessage, frame); err != nil {
			t.Fatal(err)
		}
		if receiver == nil {
			return
		}
		kind, received, err := receiver.ReadMessage()
		if err != nil || kind != websocket.BinaryMessage || !bytes.Equal(frame, received) {
			t.Fatalf("ciphertext relay type %d: kind=%d identical=%v error=%v", messageType, kind, bytes.Equal(frame, received), err)
		}
	}
	relayFrame(webSocket, pcSocket, realtimewire.SessionCatalogRequest, realtimewire.AndroidToPC, deviceID, freshDevice, freshPC, 1)
	relayFrame(pcSocket, webSocket, realtimewire.SessionCatalogResponse, realtimewire.PCToAndroid, freshDevice, deviceID, freshPC, 1)
	relayFrame(webSocket, pcSocket, realtimewire.Subscribe, realtimewire.AndroidToPC, deviceID, freshDevice, activeSession, 2)
	relayFrame(pcSocket, webSocket, realtimewire.TerminalAttachResult, realtimewire.PCToAndroid, freshDevice, deviceID, activeSession, 2)
	leasePath := "/app/sessions/" + activeSession.String() + "/lease"
	leaseReq, err := http.NewRequestWithContext(ctx, http.MethodPost, proxy.URL+leasePath, nil)
	if err != nil {
		t.Fatal(err)
	}
	leaseReq.Header.Set("Origin", proxy.URL)
	leaseReq.Header.Set("X-TermLink-CSRF", session.CSRF)
	for k, v := range workspaceStatusProof(private, deviceID, leasePath, portal.now()) {
		leaseReq.Header.Set(k, v)
	}
	leaseResp, err := client.Do(leaseReq)
	if err != nil {
		t.Fatal(err)
	}
	leaseResp.Body.Close()
	if leaseResp.StatusCode != http.StatusOK {
		t.Fatalf("workspace acquire lease returned %d, want 200", leaseResp.StatusCode)
	}
	relayFrame(webSocket, pcSocket, realtimewire.InputEvent, realtimewire.AndroidToPC, deviceID, freshDevice, activeSession, 3)
	relayFrame(webSocket, pcSocket, realtimewire.AiAgentRequest, realtimewire.AndroidToPC, deviceID, freshDevice, freshPC, 4)
	relayFrame(pcSocket, webSocket, realtimewire.AiAgentResponse, realtimewire.PCToAndroid, freshDevice, deviceID, freshPC, 4)
	relayFrame(webSocket, pcSocket, realtimewire.HostHistoryRequest, realtimewire.AndroidToPC, deviceID, freshDevice, activeSession, 5)
	relayFrame(pcSocket, webSocket, realtimewire.HostHistoryResponse, realtimewire.PCToAndroid, freshDevice, deviceID, activeSession, 5)
	relayFrame(webSocket, pcSocket, realtimewire.Unsubscribe, realtimewire.AndroidToPC, deviceID, freshDevice, activeSession, 6)
	if repeated, response, err := dialer.DialContext(ctx, socketBase+workspaceRelayPath, webHeaders); err == nil {
		repeated.Close()
		t.Fatal("browser ticket replay upgraded a second socket")
	} else if response == nil || response.StatusCode != http.StatusUnauthorized {
		t.Fatalf("unexpected replay failure: %v", err)
	}
	webSocket.Close()
	pcSocket.Close()

	postDevice("/app/device/status", nil, statusProof(), http.StatusOK, "TRUSTED")
	foreign := session
	foreign.Subject = otherID.String()
	foreignCookie, err := portal.sessionCodec.seal(foreign)
	if err != nil {
		t.Fatal(err)
	}
	client.Jar.SetCookies(origin, []*http.Cookie{{Name: sessionCookieName, Value: foreignCookie, Path: "/", Secure: true}})
	postDevice("/app/device/status", nil, statusProof(), http.StatusNotFound, "UNREGISTERED")
	client.Jar.SetCookies(origin, []*http.Cookie{{Name: sessionCookieName, Value: encoded, Path: "/", Secure: true}})
	if _, err := repo.RevokeUserPortalDevice(ctx, ownerID, deviceID, "workspace-device-revoke-"+deviceID.String(), uuid.NewString()); err != nil {
		t.Fatal(err)
	}
	postDevice("/app/device/status", nil, statusProof(), http.StatusForbidden, "DEVICE_UNAVAILABLE")
	request(http.MethodGet, "/admin", http.StatusForbidden)
	exec(`UPDATE users SET status='LOCKED' WHERE id=$1`, ownerID)
	request(http.MethodGet, workspacePath, http.StatusForbidden)
}

type workspaceIntegrationToken struct{ identity auth.Identity }

func (v workspaceIntegrationToken) Verify(context.Context, string) (auth.Identity, error) {
	return v.identity, nil
}
