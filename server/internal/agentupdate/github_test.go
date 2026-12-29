package agentupdate

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

const githubTestSigner = "91ae60bc06d866628b8eb2c62f32bde9dab56466"

func TestGitHubReleaseCatalogAcceptsOnlyThePinnedWindowsAsset(t *testing.T) {
	setupDigest := strings.Repeat("ab", 32)
	apkDigest := strings.Repeat("cd", 32)
	manifest := []byte(`{
  "schema_version": 1,
  "version": "0.3.19",
  "build_number": 149,
  "release_mode": "production",
  "source_revision": "0123456789abcdef0123456789abcdef01234567",
  "core_revision": "fedcba9876543210fedcba9876543210fedcba98",
  "artifacts": [{
    "path": "artifacts/release/0.3.19-149/TermLink-Setup-0.3.19.149-x64.exe",
    "size": 1234,
    "sha256": "` + setupDigest + `",
    "platform": "windows-x64",
    "type": "setup",
    "version": "0.3.19"
  }, {
    "path": "artifacts/release/0.3.19-149/TermLink-Android-0.3.19-149.apk",
    "size": 2345,
    "sha256": "` + apkDigest + `",
    "platform": "android",
    "type": "apk",
    "version": "0.3.19"
  }]
}`)
	metadata := []byte(`{
  "schema_version": 1,
  "version": "0.3.19",
  "build_number": 149,
  "source_revision": "0123456789abcdef0123456789abcdef01234567",
  "artifact_types": ["apk", "setup"],
  "signers": {"android_signer_sha256": "f374794c07dbc34299d6c141cba4eee034849efc625a031eb893dc5748df021b", "windows_signer_sha1": "` + githubTestSigner + `"},
  "files": [{"name": "TermLink-Setup-0.3.19.149-x64.exe", "size": 1234, "sha256": "` + setupDigest + `"}]
}`)
	metadata = []byte(strings.Replace(string(metadata),
		`"files": [{"name": "TermLink-Setup-0.3.19.149-x64.exe"`,
		`"files": [{"name": "artifact-manifest.json", "size": `+fmt.Sprint(len(manifest))+`, "sha256": "`+sha256Hex(manifest)+`"}, {"name": "TermLink-Android-0.3.19-149.apk", "size": 2345, "sha256": "`+apkDigest+`"}, {"name": "TermLink-Setup-0.3.19.149-x64.exe"`, 1))
	server, catalog, assets := newGitHubFixture(t, manifest, metadata, setupDigest, apkDigest)
	defer server.Close()

	offer, err := catalog.LatestWindowsStable(context.Background(), 148)
	if err != nil {
		t.Fatal(err)
	}
	if !offer.Available || offer.Version != "0.3.19" || offer.Build != 149 || offer.SizeBytes != 1234 ||
		offer.SHA256Hex != setupDigest || offer.SignerFingerprint == nil || *offer.SignerFingerprint != githubTestSigner ||
		offer.DownloadURL != "https://github.com/myucxy/TermLink/releases/download/v0.3.19/TermLink-Setup-0.3.19.149-x64.exe" {
		t.Fatalf("unexpected GitHub offer: %+v", offer)
	}
	android, err := catalog.LatestStable(context.Background(), "android", "universal", 148)
	if err != nil || !android.Available || android.ArtifactType != "apk" || android.SHA256Hex != apkDigest ||
		android.SignerFingerprint == nil || *android.SignerFingerprint != DefaultGitHubAndroidSignerSHA256 {
		t.Fatalf("unexpected Android offer: %+v %v", android, err)
	}
	if assets["artifact-manifest.json"] != 1 || assets["github-release.json"] != 1 {
		t.Fatalf("metadata assets were fetched more than once: %+v", assets)
	}
	if assets["latest"] != 1 {
		t.Fatalf("GitHub latest endpoint was not cached: %+v", assets)
	}

	current, err := catalog.LatestWindowsStable(context.Background(), 149)
	if err != nil || current.Available {
		t.Fatalf("current build was offered: %+v %v", current, err)
	}
}

func TestGitHubReleaseCatalogFailsClosedWhenManifestDigestChanges(t *testing.T) {
	manifest := []byte(`{"schema_version":1,"version":"0.3.19","build_number":149,"release_mode":"production","source_revision":"0123456789abcdef0123456789abcdef01234567","artifacts":[]}`)
	metadata := []byte(`{"schema_version":1,"version":"0.3.19","build_number":149,"source_revision":"0123456789abcdef0123456789abcdef01234567","artifact_types":["apk","setup"],"signers":{"windows_signer_sha1":"` + githubTestSigner + `"}}`)
	server, catalog, _ := newGitHubFixture(t, manifest, metadata, strings.Repeat("cd", 32), strings.Repeat("cd", 32), strings.Repeat("00", 32))
	defer server.Close()
	if _, err := catalog.LatestWindowsStable(context.Background(), 148); !errors.Is(err, ErrInvalidArtifact) {
		t.Fatalf("tampered metadata error=%v, want ErrInvalidArtifact", err)
	}
}

func TestGitHubReleaseCatalogSupportsMacOSCombinedAndStandalone(t *testing.T) {
	t.Run("combined", func(t *testing.T) {
		b := newGitHubTestBundle(true)
		addMacOSArtifacts(b, false)
		c := b.catalog(t, 0)
		for _, arch := range []string{"arm64", "x64"} {
			offer, err := c.LatestStable(t.Context(), "macos", arch, 148)
			if err != nil || !offer.Available || offer.ArtifactType != "zip" || offer.Build != 149 ||
				offer.SignerFingerprint == nil || *offer.SignerFingerprint != DefaultGitHubMacOSSignerSHA256 ||
				!strings.HasSuffix(offer.ArtifactFilename, "-osx-"+arch+".zip") {
				t.Fatalf("combined macOS %s offer=%+v err=%v", arch, offer, err)
			}
		}
		if current, err := c.LatestStable(t.Context(), "macos", "arm64", 149); err != nil || current.Available {
			t.Fatalf("current macOS build was offered: %+v %v", current, err)
		}
	})
	t.Run("macos-only", func(t *testing.T) {
		const revision = "0123456789abcdef0123456789abcdef01234567"
		b := &githubTestBundle{
			release:  githubRelease{TagName: "v0.3.19", TargetCommitish: revision, PublishedAt: "2026-11-27T00:00:00Z"},
			manifest: githubArtifactManifest{SchemaVersion: 1, Version: "0.3.19", BuildNumber: 149, ReleaseMode: "production", Source: revision},
			metadata: githubReleaseMetadata{SchemaVersion: 1, Version: "0.3.19", BuildNumber: 149, Source: revision, ArtifactTypes: []string{"macos-zip"}},
		}
		addMacOSArtifacts(b, true)
		c := b.catalog(t, 0)
		offer, err := c.LatestStable(t.Context(), "macos", "arm64", 0)
		if err != nil || !offer.Available || offer.ArtifactType != "zip" {
			t.Fatalf("macos-only offer=%+v err=%v", offer, err)
		}
		win, err := c.LatestWindowsStable(t.Context(), 0)
		if err != nil || win.Available {
			t.Fatalf("macos-only release should not offer Windows: %+v %v", win, err)
		}
	})
	t.Run("macos-unverified-rejected", func(t *testing.T) {
		b := newGitHubTestBundle(true)
		addMacOSArtifacts(b, false)
		b.extraAssets[b.macosVerAssetIDs["osx-arm64"]] = []byte(strings.Replace(
			string(b.extraAssets[b.macosVerAssetIDs["osx-arm64"]]), `"verified":true`, `"verified":false`, 1))
		body := b.extraAssets[b.macosVerAssetIDs["osx-arm64"]]
		for i := range b.release.Assets {
			if b.release.Assets[i].ID == b.macosVerAssetIDs["osx-arm64"] {
				b.release.Assets[i].Size = int64(len(body))
				b.release.Assets[i].Digest = "sha256:" + sha256Hex(body)
			}
		}
		for i := range b.metadata.Files {
			if b.metadata.Files[i].Name == "macos-osx-arm64-verification.json" {
				b.metadata.Files[i].Size = int64(len(body))
				b.metadata.Files[i].SHA256 = sha256Hex(body)
			}
		}
		c := b.catalog(t, 0)
		if _, err := c.LatestStable(t.Context(), "macos", "arm64", 0); !errors.Is(err, ErrInvalidArtifact) {
			t.Fatalf("unverified macOS artifact error=%v, want ErrInvalidArtifact", err)
		}
	})
}

func addMacOSArtifacts(b *githubTestBundle, inManifest bool) {
	if b.extraAssets == nil {
		b.extraAssets = map[int64][]byte{}
	}
	if b.macosVerAssetIDs == nil {
		b.macosVerAssetIDs = map[string]int64{}
	}
	b.metadata.MacOS = true
	b.metadata.MacOSSignerSHA1 = DefaultGitHubMacOSSignerSHA1
	b.metadata.MacOSSignerSHA256 = DefaultGitHubMacOSSignerSHA256
	b.metadata.MacOSBundleID = DefaultGitHubMacOSBundleID
	for idx, arch := range []string{"arm64", "x64"} {
		rid := "osx-" + arch
		zipName := "TermLink-macOS-0.3.19-149-" + rid + ".zip"
		verName := "macos-" + rid + "-verification.json"
		zipDigest := strings.Repeat(fmt.Sprintf("%02x", 0x30+idx), 32)
		verBytes, _ := json.Marshal(githubMacOSVerification{
			SchemaVersion:  1,
			Verified:       true,
			RID:            rid,
			BundleID:       DefaultGitHubMacOSBundleID,
			SourceRevision: b.manifest.Source,
			Version:        "0.3.19",
			BuildNumber:    149,
			Filename:       zipName,
			Size:           3456,
			SHA256:         zipDigest,
			SignerSHA1:     DefaultGitHubMacOSSignerSHA1,
			SignerSHA256:   DefaultGitHubMacOSSignerSHA256,
		})
		verDigest := sha256Hex(verBytes)
		zipID := int64(len(b.release.Assets) + 10)
		verID := zipID + 1
		b.extraAssets[verID] = verBytes
		b.macosVerAssetIDs[rid] = verID
		if inManifest {
			b.manifest.Artifacts = append(b.manifest.Artifacts, githubArtifactRecord{
				Path: "artifacts/release/0.3.19-149/" + zipName, Size: 3456, SHA256: zipDigest,
				Platform: "macos", Type: "macos-zip", RID: rid, Version: "0.3.19",
			})
		}
		b.metadata.Files = append(b.metadata.Files,
			githubReleaseMetadataFile{Name: zipName, Size: 3456, SHA256: zipDigest},
			githubReleaseMetadataFile{Name: verName, Size: int64(len(verBytes)), SHA256: verDigest},
		)
		b.release.Assets = append(b.release.Assets,
			githubAsset{ID: zipID, Name: zipName, State: "uploaded", Size: 3456, Digest: "sha256:" + zipDigest,
				BrowserDownloadURL: githubBrowserDownloadURL(DefaultGitHubRepository, b.release.TagName, zipName)},
			githubAsset{ID: verID, Name: verName, State: "uploaded", Size: int64(len(verBytes)), Digest: "sha256:" + verDigest,
				BrowserDownloadURL: githubBrowserDownloadURL(DefaultGitHubRepository, b.release.TagName, verName)},
		)
	}
}

func newGitHubFixture(t *testing.T, manifest, metadata []byte, setupDigest, apkDigest string, manifestDigestOverride ...string) (*httptest.Server, *GitHubReleaseCatalog, map[string]int) {
	t.Helper()
	manifestDigest := sha256Hex(manifest)
	if len(manifestDigestOverride) > 0 {
		manifestDigest = manifestDigestOverride[0]
	}
	metadataDigest := sha256Hex(metadata)
	assets := map[string]int{}
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/repos/myucxy/TermLink/releases/latest":
			assets["latest"]++
			writeJSON(t, w, map[string]any{
				"tag_name": "v0.3.19", "target_commitish": "0123456789abcdef0123456789abcdef01234567", "draft": false, "prerelease": false,
				"published_at": "2026-11-27T00:00:00Z", "body": "GitHub release notes",
				"assets": []any{
					map[string]any{"id": 1, "name": "artifact-manifest.json", "size": len(manifest), "state": "uploaded", "digest": "sha256:" + manifestDigest, "browser_download_url": "https://github.com/myucxy/TermLink/releases/download/v0.3.19/artifact-manifest.json"},
					map[string]any{"id": 2, "name": "github-release.json", "size": len(metadata), "state": "uploaded", "digest": "sha256:" + metadataDigest, "browser_download_url": "https://github.com/myucxy/TermLink/releases/download/v0.3.19/github-release.json"},
					map[string]any{"id": 3, "name": "TermLink-Setup-0.3.19.149-x64.exe", "size": 1234, "state": "uploaded", "digest": "sha256:" + setupDigest, "browser_download_url": "https://github.com/myucxy/TermLink/releases/download/v0.3.19/TermLink-Setup-0.3.19.149-x64.exe"},
					map[string]any{"id": 4, "name": "TermLink-Android-0.3.19-149.apk", "size": 2345, "state": "uploaded", "digest": "sha256:" + apkDigest, "browser_download_url": "https://github.com/myucxy/TermLink/releases/download/v0.3.19/TermLink-Android-0.3.19-149.apk"},
				},
			})
		case "/repos/myucxy/TermLink/releases/assets/1":
			assets["artifact-manifest.json"]++
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(manifest)
		case "/repos/myucxy/TermLink/releases/assets/2":
			assets["github-release.json"]++
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(metadata)
		default:
			http.NotFound(w, r)
		}
	}))
	roots := x509.NewCertPool()
	roots.AddCert(server.Certificate())
	client := &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{RootCAs: roots}}}
	catalog, err := newGitHubReleaseCatalog(server.URL, DefaultGitHubRepository, githubTestSigner, client)
	if err != nil {
		server.Close()
		t.Fatal(err)
	}
	return server, catalog, assets
}

func writeJSON(t *testing.T, w http.ResponseWriter, value any) {
	t.Helper()
	w.Header().Set("Content-Type", "application/json")
	if err := json.NewEncoder(w).Encode(value); err != nil {
		t.Fatal(err)
	}
}

func sha256Hex(value []byte) string {
	digest := sha256.Sum256(value)
	return hex.EncodeToString(digest[:])
}

type fakeCatalog struct {
	offer Offer
	err   error
	calls *int
}

func (f fakeCatalog) LatestWindowsStable(context.Context, int64) (Offer, error) {
	if f.calls != nil {
		(*f.calls)++
	}
	return f.offer, f.err
}

type fakePlatformCatalog struct {
	offer Offer
	err   error
}

func (f fakePlatformCatalog) LatestStable(context.Context, string, string, int64) (Offer, error) {
	return f.offer, f.err
}

var _ PlatformCatalog = fakePlatformCatalog{}
var _ Catalog = fakeCatalog{}

func ExampleGitHubReleaseCatalog() {
	// The production constructor is used by the server startup wiring.
	_, _ = NewGitHubReleaseCatalog(nil)
	fmt.Print(DefaultGitHubRepository)
	// Output: myucxy/TermLink
}

type githubTestTransport func(*http.Request) *http.Response

func (f githubTestTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	return f(r), nil
}

// Construct the release index, manifest and metadata separately so tests can
// break just one binding without invalidating the enclosing JSON digest.
type githubTestBundle struct {
	release          githubRelease
	manifest         githubArtifactManifest
	metadata         githubReleaseMetadata
	extraAssets      map[int64][]byte
	macosVerAssetIDs map[string]int64
	latestCalls      int
}

func newGitHubTestBundle(withSetup bool) *githubTestBundle {
	const revision = "0123456789abcdef0123456789abcdef01234567"
	b := &githubTestBundle{
		release:  githubRelease{TagName: "v0.3.19", TargetCommitish: revision, PublishedAt: "2026-11-27T00:00:00Z"},
		manifest: githubArtifactManifest{SchemaVersion: 1, Version: "0.3.19", BuildNumber: 149, ReleaseMode: "production", Source: revision},
		metadata: githubReleaseMetadata{SchemaVersion: 1, Version: "0.3.19", BuildNumber: 149, Source: revision,
			Signers: map[string]string{"android_signer_sha256": DefaultGitHubAndroidSignerSHA256}},
	}
	add := func(name, platform, kind, digest string) {
		b.manifest.Artifacts = append(b.manifest.Artifacts, githubArtifactRecord{
			Path: "artifacts/release/0.3.19-149/" + name, Size: 1234, SHA256: digest, Platform: platform, Type: kind, Version: "0.3.19"})
		b.metadata.ArtifactTypes = append(b.metadata.ArtifactTypes, kind)
		b.metadata.Files = append(b.metadata.Files, githubReleaseMetadataFile{Name: name, Size: 1234, SHA256: digest})
		b.release.Assets = append(b.release.Assets, githubAsset{ID: int64(len(b.release.Assets) + 3), Name: name, State: "uploaded",
			Size: 1234, Digest: "sha256:" + digest, BrowserDownloadURL: githubBrowserDownloadURL(DefaultGitHubRepository, b.release.TagName, name)})
	}
	add("TermLink-Android-0.3.19-149.apk", "android", "apk", strings.Repeat("ab", 32))
	if withSetup {
		add("TermLink-Setup-0.3.19.149-x64.exe", "windows-x64", "setup", strings.Repeat("cd", 32))
		b.metadata.Signers["windows_signer_sha1"] = githubTestSigner
	}
	return b
}

func (b *githubTestBundle) catalog(t *testing.T, sizeDelta int64) *GitHubReleaseCatalog {
	t.Helper()
	encode := func(v any) []byte {
		body, err := json.Marshal(v)
		if err != nil {
			t.Fatal(err)
		}
		return body
	}
	manifest := encode(b.manifest)
	b.metadata.Files = append(b.metadata.Files, githubReleaseMetadataFile{Name: "artifact-manifest.json", Size: int64(len(manifest)), SHA256: sha256Hex(manifest)})
	metadata := encode(b.metadata)
	for id, name := range []string{"artifact-manifest.json", "github-release.json"} {
		body := [][]byte{manifest, metadata}[id]
		b.release.Assets = append(b.release.Assets, githubAsset{ID: int64(id + 1), Name: name, State: "uploaded",
			Size: int64(len(body)), Digest: "sha256:" + sha256Hex(body), BrowserDownloadURL: githubBrowserDownloadURL(DefaultGitHubRepository, b.release.TagName, name)})
	}
	b.release.Assets[len(b.release.Assets)-1].Size += sizeDelta
	index := encode(b.release)
	c, err := NewGitHubReleaseCatalog(nil)
	if err != nil {
		t.Fatal(err)
	}
	c.client.Transport = githubTestTransport(func(r *http.Request) *http.Response {
		w := httptest.NewRecorder()
		switch r.URL.Path {
		case "/repos/myucxy/TermLink/releases/latest":
			b.latestCalls++
			_, _ = w.Write(index)
		case "/repos/myucxy/TermLink/releases/assets/1":
			_, _ = w.Write(manifest)
		case "/repos/myucxy/TermLink/releases/assets/2":
			_, _ = w.Write(metadata)
		default:
			var served bool
			for id, payload := range b.extraAssets {
				if r.URL.Path == fmt.Sprintf("/repos/myucxy/TermLink/releases/assets/%d", id) {
					_, _ = w.Write(payload)
					served = true
					break
				}
			}
			if !served {
				t.Fatalf("unexpected GitHub path %q", r.URL.Path)
			}
		}
		return w.Result()
	})
	return c
}

func TestGitHubClientCombinations(t *testing.T) {
	for _, withSetup := range []bool{false, true} {
		b := newGitHubTestBundle(withSetup)
		b.metadata.Files = append(b.metadata.Files, githubReleaseMetadataFile{Name: "SHA256SUMS"})
		b.release.Assets = append(b.release.Assets, githubAsset{Name: "TermLink-macOS.zip"})
		c := b.catalog(t, 0)
		win, err := c.LatestWindowsStable(t.Context(), 0)
		if err != nil || (!withSetup && win != (Offer{})) || (withSetup && (!win.Available || win.ArtifactType != "exe")) {
			t.Fatalf("withSetup=%v Windows: %+v %v", withSetup, win, err)
		}
		android, err := c.LatestStable(t.Context(), "android", "universal", 0)
		if err != nil || !android.Available || android.ArtifactType != "apk" || android.Build != 149 ||
			android.SignerFingerprint == nil || *android.SignerFingerprint != DefaultGitHubAndroidSignerSHA256 || b.latestCalls != 1 {
			t.Fatalf("withSetup=%v Android: %+v %v, latest calls=%d", withSetup, android, err, b.latestCalls)
		}
	}
}

func TestGitHubRejectsInconsistentClientArtifacts(t *testing.T) {
	for name, change := range map[string]func(*githubTestBundle){
		"APK digest mismatch":  func(b *githubTestBundle) { b.release.Assets[0].Digest = "sha256:" + strings.Repeat("ff", 32) },
		"Setup size mismatch":  func(b *githubTestBundle) { b.release.Assets[1].Size++ },
		"missing Setup asset":  func(b *githubTestBundle) { b.release.Assets = b.release.Assets[:1] },
		"missing Setup file":   func(b *githubTestBundle) { b.metadata.Files = b.metadata.Files[:1] },
		"missing Setup record": func(b *githubTestBundle) { b.manifest.Artifacts = b.manifest.Artifacts[:1] },
		"missing Setup signer": func(b *githubTestBundle) { delete(b.metadata.Signers, "windows_signer_sha1") },
		"undeclared Setup":     func(b *githubTestBundle) { b.metadata.ArtifactTypes = []string{"apk"} },
		"stray Setup asset": func(b *githubTestBundle) {
			b.metadata.ArtifactTypes = []string{"apk"}
			b.manifest.Artifacts = b.manifest.Artifacts[:1]
			b.metadata.Files = b.metadata.Files[:1]
		},
		"stray APK metadata": func(b *githubTestBundle) {
			b.metadata.Files = append(b.metadata.Files, githubReleaseMetadataFile{Name: "other.apk"})
		},
		"stray Setup metadata": func(b *githubTestBundle) {
			b.metadata.ArtifactTypes = []string{"apk"}
			b.manifest.Artifacts = b.manifest.Artifacts[:1]
			b.release.Assets = b.release.Assets[:1]
		},
		"duplicate manifest type": func(b *githubTestBundle) {
			b.manifest.Artifacts[1] = b.manifest.Artifacts[0]
		},
		"unknown type":   func(b *githubTestBundle) { b.metadata.ArtifactTypes = []string{"apk", "zip"} },
		"duplicate type": func(b *githubTestBundle) { b.metadata.ArtifactTypes = []string{"apk", "apk"} },
		"duplicate file": func(b *githubTestBundle) { b.metadata.Files = append(b.metadata.Files, b.metadata.Files[0]) },
		"conflicting file": func(b *githubTestBundle) {
			dup := b.metadata.Files[1]
			dup.Size++
			b.metadata.Files = append(b.metadata.Files, dup)
		},
		"invalid APK signer": func(b *githubTestBundle) { delete(b.metadata.Signers, "android_signer_sha256") },
	} {
		t.Run(name, func(t *testing.T) {
			b := newGitHubTestBundle(true)
			change(b)
			c := b.catalog(t, 0)
			if _, err := c.LatestStable(t.Context(), "android", "universal", 0); !errors.Is(err, ErrInvalidArtifact) {
				t.Fatalf("Android accepted invalid release: %v", err)
			}
			if _, err := c.LatestWindowsStable(t.Context(), 149); !errors.Is(err, ErrInvalidArtifact) {
				t.Fatalf("current Windows build masked invalid release: %v", err)
			}
		})
	}
}

func TestGitHubSizeMismatchStaysInvalidInNegativeCache(t *testing.T) {
	for _, delta := range []int64{-1, 1} {
		b := newGitHubTestBundle(true)
		c := b.catalog(t, delta)
		if _, err := c.LatestWindowsStable(t.Context(), 0); !errors.Is(err, ErrInvalidArtifact) {
			t.Fatalf("size delta %d: %v", delta, err)
		}
		if _, err := c.LatestStable(t.Context(), "android", "universal", 0); !errors.Is(err, ErrInvalidArtifact) || b.latestCalls != 1 {
			t.Fatalf("cached error=%v, GitHub calls=%d", err, b.latestCalls)
		}
	}
}

func TestGitHubOutageStaysUnavailableInNegativeCache(t *testing.T) {
	c, err := NewGitHubReleaseCatalog(nil)
	if err != nil {
		t.Fatal(err)
	}
	calls := 0
	c.client.Transport = githubTestTransport(func(_ *http.Request) *http.Response {
		calls++
		w := httptest.NewRecorder()
		w.WriteHeader(http.StatusServiceUnavailable)
		return w.Result()
	})
	for range 2 {
		if got, err := c.LatestWindowsStable(t.Context(), 0); !errors.Is(err, ErrUnavailable) || got.Available || calls != 1 {
			t.Fatalf("outage offer=%+v err=%v calls=%d", got, err, calls)
		}
	}
}

func TestGitHubCallerCancellationDoesNotPoisonNegativeCache(t *testing.T) {
	b := newGitHubTestBundle(true)
	c := b.catalog(t, 0)
	canceledCtx, cancel := context.WithCancel(t.Context())
	cancel()
	if _, err := c.LatestWindowsStable(canceledCtx, 0); !errors.Is(err, ErrUnavailable) {
		t.Fatalf("canceled caller error=%v, want ErrUnavailable", err)
	}
	offer, err := c.LatestWindowsStable(t.Context(), 0)
	if err != nil || !offer.Available {
		t.Fatalf("subsequent live caller after canceled caller failed: offer=%+v err=%v", offer, err)
	}
}

func TestGitHubRedirectBudget(t *testing.T) {
	for _, hops := range []int{3, 4} {
		c, err := NewGitHubReleaseCatalog(nil)
		if err != nil {
			t.Fatal(err)
		}
		calls := 0
		c.client.Transport = githubTestTransport(func(r *http.Request) *http.Response {
			calls++
			w := httptest.NewRecorder()
			if calls <= hops {
				http.Redirect(w, r, "https://release-assets.githubusercontent.com/asset", http.StatusFound)
			}
			return w.Result()
		})
		resp, err := c.client.Get("https://api.github.com/release")
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if calls != 4 || (hops == 3 && resp.StatusCode != http.StatusOK) || (hops == 4 && resp.StatusCode != http.StatusFound) {
			t.Fatalf("hops=%d calls=%d status=%d", hops, calls, resp.StatusCode)
		}
	}
}
