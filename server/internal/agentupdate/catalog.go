package agentupdate

import (
	"context"
	"errors"
	"strings"
	"time"
)

var (
	ErrUnavailable     = errors.New("Agent update catalog unavailable")
	ErrInvalidArtifact = errors.New("Agent update artifact is invalid")
)

type Offer struct {
	Available         bool
	Required          bool
	Version           string
	Build             int64
	ReleaseNotes      string
	PublishedAt       time.Time
	DownloadURL       string
	ArtifactFilename  string
	SizeBytes         int64
	SHA256            [32]byte
	SHA256Hex         string
	SignerFingerprint *string
	Platform          string
	Architecture      string
	ArtifactType      string
	AppleTeamID       string
}

type Catalog interface {
	LatestWindowsStable(context.Context, int64) (Offer, error)
}

// PlatformCatalog resolves verified stable client releases for a specific
// platform and architecture.
type PlatformCatalog interface {
	LatestStable(context.Context, string, string, int64) (Offer, error)
}

func normalizeHex(value string) string {
	return strings.ToLower(strings.TrimSpace(value))
}

func isLowerHex(value string) bool {
	if value == "" {
		return false
	}
	for _, r := range value {
		if (r < '0' || r > '9') && (r < 'a' || r > 'f') {
			return false
		}
	}
	return true
}
