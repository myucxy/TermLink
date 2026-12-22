package main

import (
	"context"
	"errors"
	"os"

	"github.com/termlink/termlink/server/internal/agentupdate"
	"github.com/termlink/termlink/server/internal/webportal"
)

func newAppShipSources() (agentupdate.Catalog, webportal.PublicReleaseSource, error) {
	// Keep AppShip for outages and platforms without a newer GitHub release.
	// Integrity failures must stop both Agent updates and public downloads.
	privateIPs := os.Getenv("TERMLINK_APPSHIP_ALLOWED_PRIVATE_IPS")
	legacyCatalog, err := agentupdate.NewAppShipCatalogWithPlatformAnchors(
		agentupdate.DefaultAppShipBaseURL, nil, privateIPs, os.Getenv("TERMLINK_APPSHIP_SIGNER_FINGERPRINT"),
		os.Getenv("TERMLINK_APPSHIP_MACOS_TEAM_ID"),
	)
	if err != nil {
		return nil, nil, err
	}
	githubCatalog, err := agentupdate.NewGitHubReleaseCatalog(nil)
	if err != nil {
		return nil, nil, err
	}
	publicSource, err := webportal.NewAppShipPublicReleaseSourceWithAllowedPrivateIPs(
		agentupdate.DefaultAppShipBaseURL, nil, privateIPs,
	)
	if err != nil {
		return nil, nil, err
	}
	return &agentupdate.FallbackCatalog{Primary: githubCatalog, Legacy: legacyCatalog}, githubPublicReleases{githubCatalog, publicSource}, nil
}

// Use the same verified release identity for the portal and the Agent catalog.
type githubPublicReleases struct {
	github agentupdate.PlatformCatalog
	legacy webportal.PublicReleaseSource
}

func (s githubPublicReleases) Latest(ctx context.Context, target webportal.PublicReleaseTarget) (webportal.PublicRelease, error) {
	if !((target.Application == "termlink-win64" && target.Platform == "windows" && target.Architecture == "x64" && target.FileKind == "exe") ||
		(target.Application == "termlink-android" && target.Platform == "android" && target.Architecture == "universal" && target.FileKind == "apk")) {
		return webportal.PublicRelease{}, webportal.ErrPublicReleaseUnavailable
	}
	offer, err := s.github.LatestStable(ctx, target.Platform, target.Architecture, 0)
	if errors.Is(err, agentupdate.ErrInvalidArtifact) || (err != nil && !errors.Is(err, agentupdate.ErrUnavailable)) {
		return webportal.PublicRelease{}, webportal.ErrPublicReleaseUnavailable
	}
	if err != nil || !offer.Available {
		return s.legacy.Latest(ctx, target)
	}
	if offer.SignerFingerprint == nil || *offer.SignerFingerprint == "" {
		return webportal.PublicRelease{}, webportal.ErrPublicReleaseUnavailable
	}
	return webportal.PublicRelease{
		Target: target, Version: offer.Version, Build: offer.Build, ReleaseNotes: offer.ReleaseNotes, PublishedAt: offer.PublishedAt,
		DownloadURL: offer.DownloadURL, ArtifactFilename: offer.ArtifactFilename, SizeBytes: offer.SizeBytes,
		SHA256: offer.SHA256Hex, SigningStatus: "verified",
		SignerFingerprint: *offer.SignerFingerprint,
	}, nil
}
