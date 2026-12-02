package webportal

import (
	"errors"
	"net/http"

	"github.com/termlink/termlink/server/internal/store"
)

const workspacePath = "/app/"

func (p *Portal) workspace(w http.ResponseWriter, r *http.Request) {
	_, account, ok := p.requireAccount(w, r, workspacePath)
	if !ok {
		return
	}
	repository, ok := p.config.Repository.(userPortalRepository)
	if !ok {
		p.renderError(w, http.StatusServiceUnavailable, "工作台暂不可用", "服务端尚未完成设备与会话存储配置。")
		return
	}

	// shortcut: Show the latest 50 records per list until the workspace needs pagination.
	page := store.UserPortalPageRequest{Limit: 50}
	var data userPortalPageData
	var err error
	data.PCs, err = repository.ListUserPortalPCs(r.Context(), account.ID, page)
	if err == nil {
		data.Sessions, err = repository.ListUserPortalSessions(r.Context(), account.ID, page)
	}
	if errors.Is(err, store.ErrDenied) || errors.Is(err, store.ErrNotFound) {
		p.renderError(w, http.StatusForbidden, "账号不可用", "账号已被停用或浏览器会话需要重新登录。")
		return
	}
	if err != nil {
		p.internalError(w, err)
		return
	}
	if p.config.Presence != nil {
		p.applyCachedPortalPresence(account.ID, &data)
	}
	p.render(w, http.StatusOK, "workspace.html", data)
}
