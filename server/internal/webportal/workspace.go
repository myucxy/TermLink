package webportal

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"time"

	"github.com/google/uuid"
	"github.com/termlink/termlink/server/internal/store"
)

const (
	workspacePath         = "/app/"
	workspaceSessionLimit = 50
)

type workspaceRepository interface {
	ListUserPortalPCs(context.Context, uuid.UUID, store.UserPortalPageRequest) ([]store.UserPortalPC, error)
	ListWorkspaceSessions(context.Context, uuid.UUID, store.UserPortalPageRequest) ([]store.UserPortalSession, error)
}

func workspaceSessionCursor(rawQuery string) (*store.UserPortalUUIDCursor, error) {
	query, err := url.ParseQuery(rawQuery)
	if err != nil {
		return nil, store.ErrInvalidUserPortalPage
	}
	times, ids := query["before_created_at"], query["before_id"]
	if len(times) == 0 && len(ids) == 0 {
		return nil, nil
	}
	if len(times) != 1 || len(ids) != 1 {
		return nil, store.ErrInvalidUserPortalPage
	}
	createdAt, err := time.Parse(time.RFC3339Nano, times[0])
	if err != nil || createdAt.IsZero() || createdAt.UTC().Format(time.RFC3339Nano) != times[0] {
		return nil, store.ErrInvalidUserPortalPage
	}
	id, err := uuid.Parse(ids[0])
	if err != nil || id == uuid.Nil || id.String() != ids[0] {
		return nil, store.ErrInvalidUserPortalPage
	}
	return &store.UserPortalUUIDCursor{CreatedAt: createdAt, ID: id}, nil
}

func (p *Portal) workspace(w http.ResponseWriter, r *http.Request) {
	session, account, ok := p.requireAccount(w, r, workspacePath)
	if !ok {
		return
	}
	repository, ok := p.config.Repository.(workspaceRepository)
	if !ok {
		p.renderError(w, http.StatusServiceUnavailable, "工作台暂不可用", "服务端尚未完成设备与会话存储配置。")
		return
	}

	before, err := workspaceSessionCursor(r.URL.RawQuery)
	if err != nil {
		p.renderError(w, http.StatusBadRequest, "会话分页参数无效", "请从工作台首页重新查看会话。")
		return
	}
	data := struct {
		userPortalPageData
		HasSessionCursor  bool
		NextSessionsURL   string
		BrowserEnrollment bool
		BrowserRelay      bool
		BrowserTerminal   bool
		AccountID         string
		CSRF              string
	}{BrowserEnrollment: p.workspaceDeviceService() != nil, BrowserRelay: p.config.WorkspaceRelay != nil,
		BrowserTerminal: p.config.WorkspaceRelay != nil && p.config.WorkspaceTerminalCore != nil, AccountID: account.ID.String(), CSRF: session.CSRF}
	data.HasSessionCursor = before != nil
	data.PCs, err = repository.ListUserPortalPCs(r.Context(), account.ID, store.UserPortalPageRequest{Limit: 50})
	if err == nil {
		data.Sessions, err = repository.ListWorkspaceSessions(r.Context(), account.ID, store.UserPortalPageRequest{
			Limit: workspaceSessionLimit + 1, Before: before,
		})
	}
	if errors.Is(err, store.ErrDenied) || errors.Is(err, store.ErrNotFound) {
		p.renderError(w, http.StatusForbidden, "账号不可用", "账号已被停用或浏览器会话需要重新登录。")
		return
	}
	if err != nil {
		p.internalError(w, err)
		return
	}
	if len(data.Sessions) > workspaceSessionLimit {
		if data.Sessions[workspaceSessionLimit].State == "RUNNING" {
			last := data.Sessions[workspaceSessionLimit-1]
			query := url.Values{"before_created_at": {last.CreatedAt.UTC().Format(time.RFC3339Nano)}, "before_id": {last.ID.String()}}
			data.NextSessionsURL = workspacePath + "?" + query.Encode() + "#workspace-sessions"
		}
		data.Sessions = data.Sessions[:workspaceSessionLimit]
	}
	if p.config.Presence != nil {
		p.applyCachedPortalPresence(account.ID, &data.userPortalPageData)
	}
	p.render(w, http.StatusOK, "workspace.html", data)
}
