package agentupdate

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"path"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	// The production catalog is deliberately bound to the repository that owns
	// the signed client release workflow. A future fork must opt in by using the
	// testable constructor instead of changing an environment variable.
	DefaultGitHubRepository          = "myucxy/TermLink"
	DefaultGitHubAPIBaseURL          = "https://api.github.com"
	DefaultGitHubWindowsSignerSHA1   = "91ae60bc06d866628b8eb2c62f32bde9dab56466"
	DefaultGitHubAndroidSignerSHA256 = "f374794c07dbc34299d6c141cba4eee034849efc625a031eb893dc5748df021b"
	DefaultGitHubMacOSSignerSHA1     = "61f328ff9b12224607aac227cf76c115abe924be"
	DefaultGitHubMacOSSignerSHA256   = "c472d20f36cc7968066e00a6a21f6d2170d47f5e46da3e8664121eb10494e81a"
	DefaultGitHubMacOSBundleID       = "dev.termlink.desktop"
	githubReleaseRequestTimeout      = 8 * time.Second
	githubReleaseResponseLimit       = 512 * 1024
	githubReleaseAssetMetadataLimit  = 2 * 1024 * 1024
	githubReleaseAssetMaximumBytes   = 2 * 1024 * 1024 * 1024
	githubReleaseRedirectLimit       = 3
	githubReleaseCacheTTL            = 5 * time.Minute
)

var (
	githubVersionPattern = regexp.MustCompile(`^v(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})\.(0|[1-9][0-9]{0,4})$`)
	githubCommitPattern  = regexp.MustCompile(`^[0-9a-f]{40}$`)
	githubSHA256Pattern  = regexp.MustCompile(`^[0-9a-f]{64}$`)
)

// GitHubReleaseCatalog reads only the immutable public metadata needed by the
// client update and public download contracts. Clients still verify downloaded
// binaries' signatures and SHA-256 digests before installing them.
type GitHubReleaseCatalog struct {
	repository        string
	apiBaseURL        *url.URL
	client            *http.Client
	windowsSignerSHA1 string
	cacheMu           sync.Mutex
	cache             githubReleaseSnapshot
	inflight          *githubReleaseFetch
}

type githubReleaseFetch struct {
	done     chan struct{}
	snapshot githubReleaseSnapshot
}

type githubReleaseSnapshot struct {
	expiresAt          time.Time
	release            githubRelease
	manifest           []byte
	metadata           []byte
	macosVerifications map[string][]byte
	err                error
}

type githubRelease struct {
	TagName         string        `json:"tag_name"`
	TargetCommitish string        `json:"target_commitish"`
	Draft           bool          `json:"draft"`
	Prerelease      bool          `json:"prerelease"`
	Body            string        `json:"body"`
	PublishedAt     string        `json:"published_at"`
	Assets          []githubAsset `json:"assets"`
}

type githubAsset struct {
	ID                 int64  `json:"id"`
	Name               string `json:"name"`
	Size               int64  `json:"size"`
	State              string `json:"state"`
	Digest             string `json:"digest"`
	BrowserDownloadURL string `json:"browser_download_url"`
}

type githubArtifactManifest struct {
	SchemaVersion int                    `json:"schema_version"`
	Version       string                 `json:"version"`
	BuildNumber   int64                  `json:"build_number"`
	ReleaseMode   string                 `json:"release_mode"`
	Source        string                 `json:"source_revision"`
	Artifacts     []githubArtifactRecord `json:"artifacts"`
}

type githubArtifactRecord struct {
	Path     string `json:"path"`
	Size     int64  `json:"size"`
	SHA256   string `json:"sha256"`
	Platform string `json:"platform"`
	Type     string `json:"type"`
	RID      string `json:"rid"`
	Version  string `json:"version"`
}

type githubReleaseMetadata struct {
	SchemaVersion     int                         `json:"schema_version"`
	Version           string                      `json:"version"`
	BuildNumber       int64                       `json:"build_number"`
	Source            string                      `json:"source_revision"`
	ArtifactTypes     []string                    `json:"artifact_types"`
	Signers           map[string]string           `json:"signers"`
	MacOS             bool                        `json:"macos"`
	MacOSSignerSHA1   string                      `json:"macos_signer_sha1"`
	MacOSSignerSHA256 string                      `json:"macos_signer_sha256"`
	MacOSBundleID     string                      `json:"macos_bundle_id"`
	Files             []githubReleaseMetadataFile `json:"files"`
}

type githubReleaseMetadataFile struct {
	Name   string `json:"name"`
	Size   int64  `json:"size"`
	SHA256 string `json:"sha256"`
}

type githubMacOSVerification struct {
	SchemaVersion  int    `json:"schema_version"`
	Verified       bool   `json:"verified"`
	RID            string `json:"rid"`
	BundleID       string `json:"bundle_id"`
	SourceRevision string `json:"source_revision"`
	Version        string `json:"version"`
	BuildNumber    int64  `json:"build_number"`
	Filename       string `json:"filename"`
	Size           int64  `json:"size"`
	SHA256         string `json:"sha256"`
	SignerSHA1     string `json:"signer_sha1"`
	SignerSHA256   string `json:"signer_sha256"`
}

// NewGitHubReleaseCatalog creates the production catalog bound to the fixed
// TermLink repository and GitHub API origin.
func NewGitHubReleaseCatalog(client *http.Client) (*GitHubReleaseCatalog, error) {
	return newGitHubReleaseCatalog(DefaultGitHubAPIBaseURL, DefaultGitHubRepository,
		DefaultGitHubWindowsSignerSHA1, client)
}

// newGitHubReleaseCatalog is kept package-private so tests can use a local TLS
// fixture without weakening the production repository/origin constants.
func newGitHubReleaseCatalog(apiBaseURL, repository, windowsSignerSHA1 string, template *http.Client) (*GitHubReleaseCatalog, error) {
	if !validGitHubRepository(repository) {
		return nil, fmt.Errorf("%w: GitHub repository is invalid", ErrUnavailable)
	}
	base, err := url.Parse(strings.TrimSpace(apiBaseURL))
	if err != nil || !strings.EqualFold(base.Scheme, "https") || base.Host == "" ||
		base.User != nil || base.RawQuery != "" || base.Fragment != "" || base.Opaque != "" ||
		(base.Path != "" && base.Path != "/") || !validGitHubAPIHost(base.Hostname(), apiBaseURL != DefaultGitHubAPIBaseURL) {
		return nil, fmt.Errorf("%w: GitHub API origin is invalid", ErrUnavailable)
	}
	anchor := normalizeHex(windowsSignerSHA1)
	if len(anchor) != 40 || !isLowerHex(anchor) {
		return nil, fmt.Errorf("%w: GitHub Windows signer anchor is invalid", ErrUnavailable)
	}
	transport := http.DefaultTransport.(*http.Transport).Clone()
	if template != nil {
		if source, ok := template.Transport.(*http.Transport); ok && source != nil {
			transport.TLSClientConfig = source.TLSClientConfig
		}
	}
	// Release metadata is public and must not inherit proxy credentials, jars,
	// or a caller-controlled redirect policy.
	transport.Proxy = nil
	client := &http.Client{
		Transport: transport,
		Timeout:   githubReleaseRequestTimeout,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) > githubReleaseRedirectLimit || req.URL.Scheme != "https" || req.URL.User != nil ||
				(req.URL.Port() != "" && req.URL.Port() != "443") || !githubRedirectHost(req.URL.Hostname()) {
				return http.ErrUseLastResponse
			}
			return nil
		},
	}
	return &GitHubReleaseCatalog{
		repository:        repository,
		apiBaseURL:        base,
		client:            client,
		windowsSignerSHA1: anchor,
	}, nil
}

func (c *GitHubReleaseCatalog) LatestWindowsStable(ctx context.Context, currentBuild int64) (Offer, error) {
	return c.LatestStable(ctx, "windows", "x64", currentBuild)
}

func (c *GitHubReleaseCatalog) LatestStable(ctx context.Context, platform, architecture string, currentBuild int64) (Offer, error) {
	windows := platform == "windows" && architecture == "x64"
	android := platform == "android" && architecture == "universal"
	macos := platform == "macos" && (architecture == "arm64" || architecture == "x64")
	if !windows && !android && !macos {
		return Offer{}, nil
	}
	if c == nil || c.apiBaseURL == nil || c.client == nil || ctx == nil || currentBuild < 0 {
		return Offer{}, ErrUnavailable
	}
	snapshot, err := c.loadReleaseSnapshot(ctx)
	if err != nil {
		return Offer{}, err
	}
	release, manifestBytes, metadataBytes := snapshot.release, snapshot.manifest, snapshot.metadata
	publishedAt, err := time.Parse(time.RFC3339, release.PublishedAt)
	if release.Draft || release.Prerelease || !githubVersionPattern.MatchString(release.TagName) || err != nil {
		return Offer{}, fmt.Errorf("%w: GitHub release is not a published stable release", ErrInvalidArtifact)
	}
	version := strings.TrimPrefix(release.TagName, "v")
	var manifest githubArtifactManifest
	if err := decodeSingleJSON(manifestBytes, &manifest); err != nil {
		return Offer{}, fmt.Errorf("%w: GitHub artifact manifest is invalid", ErrInvalidArtifact)
	}
	if manifest.SchemaVersion != 1 || manifest.ReleaseMode != "production" || manifest.Version != version ||
		manifest.BuildNumber < 1 || manifest.BuildNumber > 65535 ||
		!githubCommitPattern.MatchString(manifest.Source) ||
		release.TargetCommitish != manifest.Source {
		return Offer{}, fmt.Errorf("%w: GitHub artifact manifest identity is invalid", ErrInvalidArtifact)
	}
	var metadata githubReleaseMetadata
	if err := decodeSingleJSON(metadataBytes, &metadata); err != nil {
		return Offer{}, fmt.Errorf("%w: GitHub release metadata is invalid", ErrInvalidArtifact)
	}
	if metadata.SchemaVersion != 1 || metadata.Version != version || metadata.BuildNumber != manifest.BuildNumber ||
		metadata.Source != manifest.Source {
		return Offer{}, fmt.Errorf("%w: GitHub release identity is invalid", ErrInvalidArtifact)
	}

	hasAPK := slices.Contains(metadata.ArtifactTypes, "apk")
	hasSetup := slices.Contains(metadata.ArtifactTypes, "setup")
	macosOnly := slices.Contains(metadata.ArtifactTypes, "macos-zip")
	if macosOnly {
		if len(metadata.ArtifactTypes) != 1 || !metadata.MacOS || len(manifest.Artifacts) != 2 {
			return Offer{}, fmt.Errorf("%w: GitHub macOS-only artifact types are inconsistent", ErrInvalidArtifact)
		}
	} else {
		expectedCount := 0
		if hasAPK {
			expectedCount++
		}
		if hasSetup {
			expectedCount++
		}
		if !hasAPK || len(metadata.ArtifactTypes) != expectedCount || len(manifest.Artifacts) != expectedCount {
			return Offer{}, fmt.Errorf("%w: GitHub client artifact types are inconsistent", ErrInvalidArtifact)
		}
	}

	var apk githubArtifactRecord
	if hasAPK {
		if normalizeHex(metadata.Signers["android_signer_sha256"]) != DefaultGitHubAndroidSignerSHA256 {
			return Offer{}, fmt.Errorf("%w: GitHub Android signer policy is invalid", ErrInvalidArtifact)
		}
		apk, err = githubAndroidArtifact(manifest)
		if err != nil {
			return Offer{}, err
		}
		if err := c.verifyClientArtifact(release, metadata, apk); err != nil {
			return Offer{}, err
		}
	}
	var setup githubArtifactRecord
	if hasSetup {
		if normalizeHex(metadata.Signers["windows_signer_sha1"]) != c.windowsSignerSHA1 {
			return Offer{}, fmt.Errorf("%w: GitHub Windows signer is invalid", ErrInvalidArtifact)
		}
		setup, err = githubWindowsArtifact(manifest)
		if err != nil {
			return Offer{}, err
		}
		if err := c.verifyClientArtifact(release, metadata, setup); err != nil {
			return Offer{}, err
		}
	}
	macosZips := map[string]githubArtifactRecord{}
	if metadata.MacOS {
		if normalizeHex(metadata.MacOSSignerSHA256) != DefaultGitHubMacOSSignerSHA256 ||
			normalizeHex(metadata.MacOSSignerSHA1) != DefaultGitHubMacOSSignerSHA1 ||
			metadata.MacOSBundleID != DefaultGitHubMacOSBundleID {
			return Offer{}, fmt.Errorf("%w: GitHub macOS signer or bundle policy is invalid", ErrInvalidArtifact)
		}
		for _, arch := range []string{"arm64", "x64"} {
			rid := "osx-" + arch
			zipName := fmt.Sprintf("TermLink-macOS-%s-%d-%s.zip", version, manifest.BuildNumber, rid)
			verName := fmt.Sprintf("macos-%s-verification.json", rid)
			zipAsset, assetErr := c.requireAsset(release, zipName)
			if assetErr != nil {
				return Offer{}, assetErr
			}
			zipDigest := normalizeGitHubDigest(zipAsset.Digest)
			if !metadataHasFile(metadata.Files, zipName, zipAsset.Size, zipDigest) {
				return Offer{}, fmt.Errorf("%w: GitHub macOS ZIP metadata mismatch", ErrInvalidArtifact)
			}
			verAsset, verErr := c.requireAsset(release, verName)
			if verErr != nil {
				return Offer{}, verErr
			}
			if !metadataHasFile(metadata.Files, verName, verAsset.Size, normalizeGitHubDigest(verAsset.Digest)) {
				return Offer{}, fmt.Errorf("%w: GitHub macOS verification metadata mismatch", ErrInvalidArtifact)
			}
			verBytes, ok := snapshot.macosVerifications[rid]
			if !ok {
				return Offer{}, fmt.Errorf("%w: GitHub macOS verification payload is missing", ErrInvalidArtifact)
			}
			var verification githubMacOSVerification
			if err := decodeSingleJSON(verBytes, &verification); err != nil {
				return Offer{}, fmt.Errorf("%w: GitHub macOS verification JSON is invalid", ErrInvalidArtifact)
			}
			if verification.SchemaVersion != 1 || !verification.Verified ||
				verification.RID != rid || verification.BundleID != DefaultGitHubMacOSBundleID ||
				verification.SourceRevision != manifest.Source ||
				verification.Version != version || verification.BuildNumber != manifest.BuildNumber ||
				verification.Filename != zipName || verification.Size != zipAsset.Size ||
				normalizeHex(verification.SHA256) != zipDigest ||
				normalizeHex(verification.SignerSHA1) != DefaultGitHubMacOSSignerSHA1 ||
				normalizeHex(verification.SignerSHA256) != DefaultGitHubMacOSSignerSHA256 {
				return Offer{}, fmt.Errorf("%w: GitHub macOS verification record does not match the release", ErrInvalidArtifact)
			}
			record := githubArtifactRecord{
				Path:     "artifacts/release/" + version + "-" + strconv.FormatInt(manifest.BuildNumber, 10) + "/" + zipName,
				Size:     zipAsset.Size,
				SHA256:   zipDigest,
				Platform: "macos",
				Type:     "macos-zip",
				RID:      rid,
				Version:  version,
			}
			if macosOnly {
				manifestRecord, manifestErr := githubMacOSManifestArtifact(manifest, rid)
				if manifestErr != nil || manifestRecord.Size != record.Size || manifestRecord.SHA256 != record.SHA256 || manifestRecord.Path != record.Path {
					return Offer{}, fmt.Errorf("%w: GitHub macOS manifest entry mismatch", ErrInvalidArtifact)
				}
			}
			macosZips[arch] = record
		}
	}
	if !matchesClientFiles(release, metadata, apk, setup, macosZips) {
		return Offer{}, fmt.Errorf("%w: GitHub release contains duplicate or undeclared client files", ErrInvalidArtifact)
	}
	manifestAsset, err := c.requireAsset(release, "artifact-manifest.json")
	if err != nil {
		return Offer{}, err
	}
	if !metadataHasFile(metadata.Files, "artifact-manifest.json", manifestAsset.Size, normalizeGitHubDigest(manifestAsset.Digest)) {
		return Offer{}, fmt.Errorf("%w: GitHub release metadata is not bound to its artifact manifest", ErrInvalidArtifact)
	}
	notes := strings.TrimSpace(release.Body)
	if len(notes) > 32*1024 || strings.IndexFunc(notes, func(r rune) bool { return r == '\u0000' }) >= 0 {
		return Offer{}, fmt.Errorf("%w: GitHub release notes are invalid", ErrInvalidArtifact)
	}
	if manifest.BuildNumber <= currentBuild ||
		(android && !hasAPK) ||
		(windows && !hasSetup) ||
		(macos && !metadata.MacOS) {
		return Offer{}, nil
	}
	var selected githubArtifactRecord
	var fileType, signer string
	switch {
	case windows:
		selected, fileType, signer = setup, "exe", c.windowsSignerSHA1
	case android:
		selected, fileType, signer = apk, "apk", DefaultGitHubAndroidSignerSHA256
	case macos:
		selected, fileType, signer = macosZips[architecture], "zip", DefaultGitHubMacOSSignerSHA256
	}
	return Offer{
		Available: true, Version: version, Build: manifest.BuildNumber, ReleaseNotes: notes, PublishedAt: publishedAt,
		DownloadURL:      githubBrowserDownloadURL(c.repository, release.TagName, path.Base(selected.Path)),
		ArtifactFilename: path.Base(selected.Path), SizeBytes: selected.Size,
		SHA256: mustDecodeSHA256(selected.SHA256), SHA256Hex: selected.SHA256,
		SignerFingerprint: stringPointer(signer), Platform: platform, Architecture: architecture,
		ArtifactType: fileType,
	}, nil
}

// Source archives, checksums and verification metadata may accompany the client files.
func matchesClientFiles(release githubRelease, metadata githubReleaseMetadata, apk, setup githubArtifactRecord, macosZips map[string]githubArtifactRecord) bool {
	allowedMacZips := make(map[string]bool, len(macosZips))
	for _, record := range macosZips {
		allowedMacZips[path.Base(record.Path)] = true
	}
	declared := func(name string) bool {
		switch strings.ToLower(path.Ext(name)) {
		case ".apk":
			return apk.Path != "" && name == path.Base(apk.Path)
		case ".exe":
			return setup.Path != "" && name == path.Base(setup.Path)
		case ".zip":
			if strings.HasPrefix(strings.ToLower(name), "termlink-macos-") {
				return allowedMacZips[name]
			}
			return true
		default:
			return true
		}
	}
	seen := make(map[string]bool, len(metadata.Files))
	for _, file := range metadata.Files {
		if seen[file.Name] || !declared(file.Name) {
			return false
		}
		seen[file.Name] = true
	}
	for _, asset := range release.Assets {
		if !declared(asset.Name) {
			return false
		}
	}
	return true
}

func (c *GitHubReleaseCatalog) verifyClientArtifact(release githubRelease, metadata githubReleaseMetadata, artifact githubArtifactRecord) error {
	name := path.Base(artifact.Path)
	asset, err := c.requireAsset(release, name)
	if err != nil {
		return err
	}
	if asset.Size != artifact.Size || normalizeGitHubDigest(asset.Digest) != artifact.SHA256 ||
		!metadataHasFile(metadata.Files, name, artifact.Size, artifact.SHA256) {
		return fmt.Errorf("%w: GitHub client asset differs from its manifest or release metadata", ErrInvalidArtifact)
	}
	return nil
}

func (c *GitHubReleaseCatalog) loadReleaseSnapshot(ctx context.Context) (githubReleaseSnapshot, error) {
	if c == nil || c.client == nil || c.apiBaseURL == nil {
		return githubReleaseSnapshot{}, ErrUnavailable
	}
	if ctx.Err() != nil {
		return githubReleaseSnapshot{}, ErrUnavailable
	}
	c.cacheMu.Lock()
	if time.Now().Before(c.cache.expiresAt) {
		cached := c.cache
		c.cacheMu.Unlock()
		return cached, cached.err
	}
	inflight := c.inflight
	if inflight == nil {
		inflight = &githubReleaseFetch{done: make(chan struct{})}
		c.inflight = inflight
		go func() {
			// Detach from any single caller's cancellation so a disconnected
			// request cannot abort the shared fetch or poison the negative cache.
			fetchCtx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
			defer cancel()
			snapshot, err := c.fetchReleaseSnapshot(fetchCtx)
			if err != nil {
				// Negative cache hits must preserve integrity failures across platforms.
				snapshot = githubReleaseSnapshot{expiresAt: time.Now().Add(time.Minute), err: err}
			}
			c.cacheMu.Lock()
			c.cache = snapshot
			c.inflight = nil
			inflight.snapshot = snapshot
			close(inflight.done)
			c.cacheMu.Unlock()
		}()
	}
	c.cacheMu.Unlock()
	select {
	case <-inflight.done:
		return inflight.snapshot, inflight.snapshot.err
	case <-ctx.Done():
		return githubReleaseSnapshot{}, ErrUnavailable
	}
}

func (c *GitHubReleaseCatalog) fetchReleaseSnapshot(ctx context.Context) (githubReleaseSnapshot, error) {
	release, err := c.fetchLatestRelease(ctx)
	if err != nil {
		return githubReleaseSnapshot{}, err
	}
	manifestAsset, err := c.requireAsset(release, "artifact-manifest.json")
	if err != nil {
		return githubReleaseSnapshot{}, err
	}
	metadataAsset, err := c.requireAsset(release, "github-release.json")
	if err != nil {
		return githubReleaseSnapshot{}, err
	}
	manifest, err := c.fetchAsset(ctx, manifestAsset)
	if err != nil {
		return githubReleaseSnapshot{}, err
	}
	metadata, err := c.fetchAsset(ctx, metadataAsset)
	if err != nil {
		return githubReleaseSnapshot{}, err
	}
	var parsedMeta struct {
		MacOS bool `json:"macos"`
	}
	var macosVerifications map[string][]byte
	if err := json.Unmarshal(metadata, &parsedMeta); err == nil && parsedMeta.MacOS {
		macosVerifications = make(map[string][]byte, 2)
		for _, rid := range []string{"osx-arm64", "osx-x64"} {
			verAsset, verErr := c.requireAsset(release, "macos-"+rid+"-verification.json")
			if verErr != nil {
				return githubReleaseSnapshot{}, verErr
			}
			verBytes, fetchErr := c.fetchAsset(ctx, verAsset)
			if fetchErr != nil {
				return githubReleaseSnapshot{}, fetchErr
			}
			macosVerifications[rid] = verBytes
		}
	}
	return githubReleaseSnapshot{
		expiresAt:          time.Now().Add(githubReleaseCacheTTL),
		release:            release,
		manifest:           manifest,
		metadata:           metadata,
		macosVerifications: macosVerifications,
	}, nil
}

func (c *GitHubReleaseCatalog) fetchLatestRelease(ctx context.Context) (githubRelease, error) {
	endpoint := *c.apiBaseURL
	endpoint.Path = "/repos/" + c.repository + "/releases/latest"
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint.String(), nil)
	if err != nil {
		return githubRelease{}, ErrUnavailable
	}
	request.Header.Set("Accept", "application/vnd.github+json")
	request.Header.Set("X-GitHub-Api-Version", "2022-11-28")
	request.Header.Set("User-Agent", "TermLink-Server-GitHub-Releases/1")
	response, err := c.client.Do(request)
	if err != nil {
		return githubRelease{}, ErrUnavailable
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return githubRelease{}, ErrUnavailable
	}
	body, err := readGitHubBounded(response.Body, githubReleaseResponseLimit)
	if err != nil {
		return githubRelease{}, ErrUnavailable
	}
	var release githubRelease
	if err := decodeSingleJSON(body, &release); err != nil {
		return githubRelease{}, fmt.Errorf("%w: GitHub release response is invalid", ErrInvalidArtifact)
	}
	return release, nil
}

func (c *GitHubReleaseCatalog) requireAsset(release githubRelease, name string) (githubAsset, error) {
	var result githubAsset
	count := 0
	for _, asset := range release.Assets {
		if asset.Name != name {
			continue
		}
		result, count = asset, count+1
	}
	if count != 1 || result.ID < 1 || result.State != "uploaded" || result.Size < 1 || result.Size > githubReleaseAssetMaximumBytes ||
		normalizeGitHubDigest(result.Digest) == "" {
		return githubAsset{}, fmt.Errorf("%w: GitHub release asset is missing or not immutable", ErrInvalidArtifact)
	}
	if !validGitHubBrowserDownloadURL(result.BrowserDownloadURL, c.repository, release.TagName, name) {
		return githubAsset{}, fmt.Errorf("%w: GitHub release asset URL is not canonical", ErrInvalidArtifact)
	}
	return result, nil
}

func (c *GitHubReleaseCatalog) fetchAsset(ctx context.Context, asset githubAsset) ([]byte, error) {
	if asset.Size < 1 || asset.Size > githubReleaseAssetMetadataLimit {
		return nil, fmt.Errorf("%w: GitHub release metadata size is invalid", ErrInvalidArtifact)
	}
	endpoint := *c.apiBaseURL
	endpoint.Path = "/repos/" + c.repository + "/releases/assets/" + strconv.FormatInt(asset.ID, 10)
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint.String(), nil)
	if err != nil {
		return nil, ErrUnavailable
	}
	request.Header.Set("Accept", "application/octet-stream")
	request.Header.Set("X-GitHub-Api-Version", "2022-11-28")
	request.Header.Set("User-Agent", "TermLink-Server-GitHub-Releases/1")
	response, err := c.client.Do(request)
	if err != nil {
		return nil, ErrUnavailable
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return nil, ErrUnavailable
	}
	body, err := io.ReadAll(io.LimitReader(response.Body, asset.Size+1))
	if err != nil && !errors.Is(err, io.ErrUnexpectedEOF) {
		return nil, ErrUnavailable
	}
	if err != nil || int64(len(body)) != asset.Size {
		return nil, fmt.Errorf("%w: GitHub release metadata size changed", ErrInvalidArtifact)
	}
	digest := sha256.Sum256(body)
	if hex.EncodeToString(digest[:]) != normalizeGitHubDigest(asset.Digest) {
		return nil, fmt.Errorf("%w: GitHub release metadata digest changed", ErrInvalidArtifact)
	}
	return body, nil
}

func githubWindowsArtifact(manifest githubArtifactManifest) (githubArtifactRecord, error) {
	var result githubArtifactRecord
	count := 0
	for _, artifact := range manifest.Artifacts {
		if artifact.Platform == "windows-x64" && artifact.Type == "setup" {
			result, count = artifact, count+1
		}
	}
	if count != 1 || result.Version != manifest.Version || result.Size < 1 || result.Size > githubReleaseAssetMaximumBytes ||
		!githubSHA256Pattern.MatchString(strings.ToLower(result.SHA256)) ||
		path.IsAbs(result.Path) || strings.Contains(result.Path, "\\") || strings.Contains(result.Path, "..") ||
		path.Ext(result.Path) != ".exe" {
		return githubArtifactRecord{}, fmt.Errorf("%w: GitHub Windows setup manifest entry is invalid", ErrInvalidArtifact)
	}
	expected := fmt.Sprintf("TermLink-Setup-%s.%d-x64.exe", manifest.Version, manifest.BuildNumber)
	if result.Path != "artifacts/release/"+manifest.Version+"-"+strconv.FormatInt(manifest.BuildNumber, 10)+"/"+expected {
		return githubArtifactRecord{}, fmt.Errorf("%w: GitHub Windows asset identity is invalid", ErrInvalidArtifact)
	}
	result.SHA256 = strings.ToLower(result.SHA256)
	return result, nil
}

func githubAndroidArtifact(manifest githubArtifactManifest) (githubArtifactRecord, error) {
	var result githubArtifactRecord
	count := 0
	for _, artifact := range manifest.Artifacts {
		if artifact.Platform == "android" && artifact.Type == "apk" {
			result, count = artifact, count+1
		}
	}
	if count != 1 || result.Version != manifest.Version || result.Size < 1 || result.Size > githubReleaseAssetMaximumBytes ||
		!githubSHA256Pattern.MatchString(strings.ToLower(result.SHA256)) ||
		path.IsAbs(result.Path) || strings.Contains(result.Path, "\\") || strings.Contains(result.Path, "..") ||
		path.Ext(result.Path) != ".apk" {
		return githubArtifactRecord{}, fmt.Errorf("%w: GitHub Android APK manifest entry is invalid", ErrInvalidArtifact)
	}
	expected := fmt.Sprintf("TermLink-Android-%s-%d.apk", manifest.Version, manifest.BuildNumber)
	if result.Path != "artifacts/release/"+manifest.Version+"-"+strconv.FormatInt(manifest.BuildNumber, 10)+"/"+expected {
		return githubArtifactRecord{}, fmt.Errorf("%w: GitHub Android asset identity is invalid", ErrInvalidArtifact)
	}
	result.SHA256 = strings.ToLower(result.SHA256)
	return result, nil
}

func githubMacOSManifestArtifact(manifest githubArtifactManifest, rid string) (githubArtifactRecord, error) {
	var result githubArtifactRecord
	count := 0
	for _, artifact := range manifest.Artifacts {
		if artifact.Platform == "macos" && artifact.Type == "macos-zip" && artifact.RID == rid {
			result, count = artifact, count+1
		}
	}
	if count != 1 || result.Version != manifest.Version || result.Size < 1 || result.Size > githubReleaseAssetMaximumBytes ||
		!githubSHA256Pattern.MatchString(strings.ToLower(result.SHA256)) ||
		path.IsAbs(result.Path) || strings.Contains(result.Path, "\\") || strings.Contains(result.Path, "..") ||
		path.Ext(result.Path) != ".zip" {
		return githubArtifactRecord{}, fmt.Errorf("%w: GitHub macOS ZIP manifest entry is invalid", ErrInvalidArtifact)
	}
	expected := fmt.Sprintf("TermLink-macOS-%s-%d-%s.zip", manifest.Version, manifest.BuildNumber, rid)
	if result.Path != "artifacts/release/"+manifest.Version+"-"+strconv.FormatInt(manifest.BuildNumber, 10)+"/"+expected {
		return githubArtifactRecord{}, fmt.Errorf("%w: GitHub macOS asset identity is invalid", ErrInvalidArtifact)
	}
	result.SHA256 = strings.ToLower(result.SHA256)
	return result, nil
}

func metadataHasFile(files []githubReleaseMetadataFile, name string, size int64, digest string) bool {
	found := false
	for _, file := range files {
		if file.Name != name {
			continue
		}
		if found || file.Size != size || !strings.EqualFold(file.SHA256, digest) {
			return false
		}
		found = true
	}
	return found
}

func decodeSingleJSON(body []byte, target any) error {
	decoder := json.NewDecoder(strings.NewReader(string(body)))
	if err := decoder.Decode(target); err != nil {
		return err
	}
	var trailing any
	if err := decoder.Decode(&trailing); !errors.Is(err, io.EOF) {
		return errors.New("trailing JSON")
	}
	return nil
}

func readGitHubBounded(reader io.Reader, maximum int64) ([]byte, error) {
	if reader == nil || maximum < 1 {
		return nil, errors.New("invalid bounded reader")
	}
	body, err := io.ReadAll(io.LimitReader(reader, maximum+1))
	if err != nil || int64(len(body)) > maximum {
		return nil, errors.New("response exceeds limit")
	}
	return body, nil
}

func validGitHubRepository(value string) bool {
	parts := strings.Split(value, "/")
	return len(parts) == 2 && parts[0] != "" && parts[1] != "" &&
		regexp.MustCompile(`^[A-Za-z0-9_.-]+$`).MatchString(parts[0]) &&
		regexp.MustCompile(`^[A-Za-z0-9_.-]+$`).MatchString(parts[1])
}

func validGitHubAPIHost(host string, testOrigin bool) bool {
	return testOrigin || strings.EqualFold(host, "api.github.com")
}

func githubRedirectHost(host string) bool {
	host = strings.ToLower(strings.TrimSuffix(host, "."))
	return host == "api.github.com" || host == "github.com" || host == "release-assets.githubusercontent.com" || host == "objects.githubusercontent.com"
}

func validGitHubBrowserDownloadURL(value, repository, tag, name string) bool {
	parsed, err := url.Parse(value)
	if err != nil || parsed.Scheme != "https" || parsed.Host != "github.com" || parsed.User != nil || parsed.RawQuery != "" || parsed.Fragment != "" {
		return false
	}
	expected := githubBrowserDownloadURL(repository, tag, name)
	return value == expected
}

func githubBrowserDownloadURL(repository, tag, name string) string {
	return "https://github.com/" + repository + "/releases/download/" + tag + "/" + name
}

func normalizeGitHubDigest(value string) string {
	value = strings.TrimSpace(strings.ToLower(value))
	if !strings.HasPrefix(value, "sha256:") {
		return ""
	}
	digest := strings.TrimPrefix(value, "sha256:")
	if len(digest) != 64 || !isLowerHex(digest) {
		return ""
	}
	return digest
}

func mustDecodeSHA256(value string) [32]byte {
	var result [32]byte
	decoded, _ := hex.DecodeString(value)
	copy(result[:], decoded)
	return result
}

func stringPointer(value string) *string {
	return &value
}
