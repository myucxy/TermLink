package main

import (
	"github.com/termlink/termlink/server/internal/agentupdate"
	"github.com/termlink/termlink/server/internal/webportal"
)

func newReleaseSources() (agentupdate.Catalog, webportal.PublicReleaseSource, error) {
	githubCatalog, err := agentupdate.NewGitHubReleaseCatalog(nil)
	if err != nil {
		return nil, nil, err
	}
	return githubCatalog, webportal.NewGitHubPublicReleaseSource(githubCatalog), nil
}
