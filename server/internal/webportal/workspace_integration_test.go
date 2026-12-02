package webportal

import (
	"context"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/auth"
	"github.com/termlink/termlink/server/internal/migrate"
	"github.com/termlink/termlink/server/internal/presence"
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
	portal.config.Repository = repo
	portal.config.Presence = presence.New(0)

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
	exec(`INSERT INTO sessions(id,pc_id,shell_type,state,columns,rows,created_at)
	      SELECT gen_random_uuid(),$1,'test','EXITED',80,24,now()-n*interval '1 hour' FROM generate_series(1,55) AS n`, freshPC)

	backend := httptest.NewServer(portal.Handler())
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
	encoded, err := portal.sessionCodec.seal(webSession{Subject: ownerID.String(), Role: string(store.RoleUser), CSRF: "test-csrf", ExpiresAtMS: portal.now().Add(webSessionTTL).UnixMilli()})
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
	rowContains("Database heartbeat", "在线", "已关闭")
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
	_, head := request(http.MethodHead, workspacePath, http.StatusOK)
	if head != "" {
		t.Fatal("HEAD returned a body")
	}
	request(http.MethodGet, "/admin", http.StatusForbidden)
	exec(`UPDATE users SET status='LOCKED' WHERE id=$1`, ownerID)
	request(http.MethodGet, workspacePath, http.StatusForbidden)
}
