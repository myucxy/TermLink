package main

import (
	"context"
	"errors"
	"testing"

	"github.com/termlink/termlink/server/internal/agentupdate"
	"github.com/termlink/termlink/server/internal/webportal"
)

type githubPortalCatalog func(context.Context, string, string, int64) (agentupdate.Offer, error)

func (f githubPortalCatalog) LatestStable(ctx context.Context, platform, arch string, build int64) (agentupdate.Offer, error) {
	return f(ctx, platform, arch, build)
}

func TestNewReleaseSourcesBuildsGitHubCatalogAndPortalSource(t *testing.T) {
	catalog, publicSource, err := newReleaseSources()
	if err != nil {
		t.Fatalf("newReleaseSources failed: %v", err)
	}
	if catalog == nil || publicSource == nil {
		t.Fatalf("expected non-nil catalog and public source")
	}
}

func TestGitHubPublicReleaseSourceServesAllVerifiedPlatforms(t *testing.T) {
	signer := agentupdate.DefaultGitHubMacOSSignerSHA256
	source := webportal.NewGitHubPublicReleaseSource(githubPortalCatalog(func(_ context.Context, platform, arch string, build int64) (agentupdate.Offer, error) {
		if build != 0 {
			t.Fatalf("public catalog query passed build=%d", build)
		}
		return agentupdate.Offer{
			Available: true, Version: "0.4.1", Build: 151, ReleaseNotes: "Release notes",
			DownloadURL:       "https://github.com/myucxy/TermLink/releases/download/v0.4.1/TermLink-macOS-0.4.1-151-osx-arm64.zip",
			ArtifactFilename:  "TermLink-macOS-0.4.1-151-osx-arm64.zip",
			SizeBytes:         1024,
			SHA256Hex:         "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
			SignerFingerprint: &signer,
			Platform:          platform,
			Architecture:      arch,
			ArtifactType:      "zip",
		}, nil
	}))
	target := webportal.PublicReleaseTarget{
		Application: "termlink-macos-arm64", Platform: "macos", Architecture: "arm64", FileKind: "zip", DisplayName: "macOS (Apple Silicon)",
	}
	release, err := source.Latest(context.Background(), target)
	if err != nil {
		t.Fatalf("expected macOS GitHub release, got %v", err)
	}
	if release.Version != "0.4.1" || release.Build != 151 || release.SignerFingerprint != signer {
		t.Fatalf("unexpected release: %+v", release)
	}
}

func TestGitHubPublicReleaseSourceFailsClosedOnMissingSignerOrInvalidArtifact(t *testing.T) {
	target := webportal.PublicReleaseTarget{
		Application: "termlink-win64", Platform: "windows", Architecture: "x64", FileKind: "exe", DisplayName: "Windows",
	}
	for _, tc := range []struct {
		name  string
		offer agentupdate.Offer
		err   error
	}{
		{"invalid", agentupdate.Offer{}, agentupdate.ErrInvalidArtifact},
		{"unavailable", agentupdate.Offer{}, agentupdate.ErrUnavailable},
		{"missing signer", agentupdate.Offer{Available: true, Version: "0.4.1", Build: 151}, nil},
		{"not available", agentupdate.Offer{Available: false}, nil},
	} {
		t.Run(tc.name, func(t *testing.T) {
			source := webportal.NewGitHubPublicReleaseSource(githubPortalCatalog(func(context.Context, string, string, int64) (agentupdate.Offer, error) {
				return tc.offer, tc.err
			}))
			if _, err := source.Latest(context.Background(), target); !errors.Is(err, webportal.ErrPublicReleaseUnavailable) {
				t.Fatalf("expected ErrPublicReleaseUnavailable, got %v", err)
			}
		})
	}
}
