package webportal

import (
	"context"
	"errors"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/termlink/termlink/server/internal/agentupdate"
)

type publicReleaseSourceFunc func(context.Context, PublicReleaseTarget) (PublicRelease, error)

func (f publicReleaseSourceFunc) Latest(ctx context.Context, target PublicReleaseTarget) (PublicRelease, error) {
	return f(ctx, target)
}

type testPlatformCatalogFunc func(context.Context, string, string, int64) (agentupdate.Offer, error)

func (f testPlatformCatalogFunc) LatestStable(ctx context.Context, platform, arch string, build int64) (agentupdate.Offer, error) {
	return f(ctx, platform, arch, build)
}

func TestPublicDownloadsAndReleasesUseValidatedGitHubData(t *testing.T) {
	var mutex sync.Mutex
	requests := make(map[string]int)
	signer := agentupdate.DefaultGitHubAndroidSignerSHA256
	catalog := testPlatformCatalogFunc(func(_ context.Context, platform, arch string, build int64) (agentupdate.Offer, error) {
		if build != 0 {
			t.Errorf("public GitHub query passed build=%d", build)
		}
		key := platform + "/" + arch
		mutex.Lock()
		requests[key]++
		mutex.Unlock()
		return agentupdate.Offer{
			Available: true, Version: "9.8.7", Build: 987,
			PublishedAt:       time.Date(2026, time.August, 27, 1, 2, 3, 0, time.UTC),
			ReleaseNotes:      `修复 <script>alert("xss")</script> 与重连显示。`,
			DownloadURL:       "https://github.com/myucxy/TermLink/releases/download/v9.8.7/fixture-" + platform + "-" + arch,
			ArtifactFilename:  "fixture-" + platform + "-" + arch,
			SizeBytes:         12345678,
			SHA256Hex:         "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
			SignerFingerprint: &signer,
			Platform:          platform,
			Architecture:      arch,
		}, nil
	})

	portal := newTestPortal(t, &testOIDCFlow{})
	portal.releaseSource = NewGitHubPublicReleaseSource(catalog)

	for _, target := range []string{"/downloads", "/releases"} {
		response := performRequest(portal.Handler(), http.MethodGet, target, nil)
		if response.Code != http.StatusOK {
			t.Fatalf("GET %s status=%d", target, response.Code)
		}
		body := response.Body.String()
		for _, expected := range []string{"Android", "Windows", "macOS (Apple Silicon)", "macOS (Intel)", "v9.8.7", "Build 987", "0123456789abcdef"} {
			if !strings.Contains(body, expected) {
				t.Errorf("GET %s omitted %q", target, expected)
			}
		}
		if strings.Contains(body, `<script>alert("xss")</script>`) {
			t.Fatalf("GET %s rendered unescaped release notes", target)
		}
		if target == "/releases" && !strings.Contains(body, "&lt;script&gt;alert") {
			t.Fatal("releases page did not render escaped GitHub notes")
		}
		if target == "/downloads" && !strings.Contains(body, "https://github.com/myucxy/TermLink/releases/download/v9.8.7/fixture-macos-arm64") {
			t.Fatal("downloads page omitted the validated macOS GitHub URL")
		}
	}
	mutex.Lock()
	defer mutex.Unlock()
	for _, key := range []string{"android/universal", "windows/x64", "macos/arm64", "macos/x64"} {
		if requests[key] != 1 {
			t.Fatalf("GitHub requests=%v, want one cached request for %s", requests, key)
		}
	}
}

func TestPublicReleaseCacheCoalescesConcurrentRequestsAndExpires(t *testing.T) {
	portal := newTestPortal(t, &testOIDCFlow{})
	now := time.Date(2026, time.August, 27, 2, 0, 0, 0, time.UTC)
	portal.releaseCache = newPublicReleaseCache(45*time.Second, func() time.Time { return now })
	var mutex sync.Mutex
	calls := make(map[string]int)
	fail := false
	portal.releaseSource = publicReleaseSourceFunc(func(_ context.Context, target PublicReleaseTarget) (PublicRelease, error) {
		mutex.Lock()
		calls[target.Application]++
		shouldFail := fail
		mutex.Unlock()
		time.Sleep(10 * time.Millisecond)
		if shouldFail {
			return PublicRelease{}, ErrPublicReleaseUnavailable
		}
		return PublicRelease{
			Target: target, Version: "1.2.3", Build: 123, PublishedAt: now,
			ReleaseNotes: "fresh", DownloadURL: "https://github.com/myucxy/TermLink/releases/download/v1.2.3/fixture." + target.FileKind,
			ArtifactFilename: "fixture." + target.FileKind, SizeBytes: 1024, SHA256: strings.Repeat("a", 64),
		}, nil
	})

	var wait sync.WaitGroup
	for index := 0; index < 12; index++ {
		wait.Add(1)
		go func() {
			defer wait.Done()
			cards := portal.loadPublicReleases(context.Background())
			if len(cards) != len(fixedPublicReleaseTargets) {
				t.Errorf("concurrent release load returned %d cards", len(cards))
				return
			}
			for _, card := range cards {
				if !card.Available {
					t.Errorf("concurrent release load returned unavailable card: %+v", card)
				}
			}
		}()
	}
	wait.Wait()
	mutex.Lock()
	for _, target := range fixedPublicReleaseTargets {
		if calls[target.Application] != 1 {
			t.Fatalf("concurrent calls=%v, want one per target", calls)
		}
	}
	fail = true
	mutex.Unlock()

	if cards := portal.loadPublicReleases(context.Background()); !cards[0].Available || !cards[1].Available {
		t.Fatal("fresh cache was not served within its TTL")
	}
	now = now.Add(46 * time.Second)
	cards := portal.loadPublicReleases(context.Background())
	if cards[0].Available || cards[1].Available {
		t.Fatal("expired cached releases were served after refresh failure")
	}
	mutex.Lock()
	defer mutex.Unlock()
	for _, target := range fixedPublicReleaseTargets {
		if calls[target.Application] != 2 {
			t.Fatalf("post-expiry calls=%v, want a refresh per target", calls)
		}
	}
}

func TestPublicPagesExposeResponsiveThemeDOMContract(t *testing.T) {
	portal := newTestPortal(t, &testOIDCFlow{})
	response := performRequest(portal.Handler(), http.MethodGet, "/security", nil)
	if response.Code != http.StatusOK {
		t.Fatalf("security status=%d", response.Code)
	}
	body := response.Body.String()
	for _, expected := range []string{
		`name="viewport"`, "viewport-fit=cover", "data-public-shell", "data-public-main",
		"data-desktop-nav", "data-mobile-nav", "data-theme-toggle", `data-security-grid`,
	} {
		if !strings.Contains(body, expected) {
			t.Errorf("public DOM omitted %q", expected)
		}
	}
	initIndex := strings.Index(body, "/assets/theme-init.js")
	styleIndex := strings.Index(body, "/assets/public-pages.css")
	if initIndex < 0 || styleIndex < 0 || initIndex > styleIndex {
		t.Fatal("pre-paint theme setup must load before public page CSS")
	}

	css := performRequest(portal.Handler(), http.MethodGet, "/assets/public-pages.css", nil)
	if css.Code != http.StatusOK || !strings.Contains(css.Header().Get("Content-Type"), "text/css") {
		t.Fatalf("public CSS response=%d %q", css.Code, css.Header().Get("Content-Type"))
	}
	for _, expected := range []string{"[data-desktop-nav]", "[data-mobile-nav]", "@media (max-width: 820px)", "grid-template-columns"} {
		if !strings.Contains(css.Body.String(), expected) {
			t.Errorf("public responsive CSS omitted %q", expected)
		}
	}
}

func TestPublicNavigationKeepsDownloadsAndHidesReleaseCatalogAndStatusEntries(t *testing.T) {
	portal := newTestPortal(t, &testOIDCFlow{})
	hiddenEntries := []string{`href="/releases"`, `href="/plans"`, `href="/status"`}
	pages := map[string]string{
		"/downloads": "下载 TermLink",
		"/releases":  "版本记录",
		"/status":    "服务状态",
		"/security":  "安全说明",
	}
	for target, expectedContent := range pages {
		response := performRequest(portal.Handler(), http.MethodGet, target, nil)
		if response.Code != http.StatusOK {
			t.Fatalf("GET %s status=%d, want 200", target, response.Code)
		}
		body := response.Body.String()
		if !strings.Contains(body, expectedContent) {
			t.Errorf("GET %s omitted retained page content %q", target, expectedContent)
		}
		if !strings.Contains(body, `href="/downloads"`) {
			t.Errorf("GET %s omitted the retained download entry", target)
		}
		for _, hiddenEntry := range hiddenEntries {
			if strings.Contains(body, hiddenEntry) {
				t.Errorf("GET %s exposed hidden public entry %s", target, hiddenEntry)
			}
		}
	}
	response := performRequest(portal.Handler(), http.MethodGet, "/plans", nil)
	if response.Code != http.StatusNotFound {
		t.Fatalf("GET /plans status=%d, want 404", response.Code)
	}
}

func TestPublicFailuresShowUnavailableWithoutLeakingDiagnosticsOrStaleData(t *testing.T) {
	portal := newTestPortal(t, &testOIDCFlow{})
	portal.releaseSource = publicReleaseSourceFunc(func(context.Context, PublicReleaseTarget) (PublicRelease, error) {
		return PublicRelease{}, errors.New("postgres db.internal queue=payments password=secret")
	})

	downloads := performRequest(portal.Handler(), http.MethodGet, "/downloads", nil)
	if downloads.Code != http.StatusOK || strings.Count(downloads.Body.String(), "暂不可用") < len(fixedPublicReleaseTargets) {
		t.Fatalf("downloads did not degrade all targets: %s", downloads.Body.String())
	}
	status := performRequest(portal.Handler(), http.MethodGet, "/status", nil)
	body := status.Body.String()
	for _, forbidden := range []string{"db.internal", "queue=", "password=", "postgres"} {
		if strings.Contains(body, forbidden) {
			t.Errorf("status page leaked %q", forbidden)
		}
	}
	for _, expected := range []string{"Web 门户", "账号与身份", "实时连接", "客户端版本分发", "暂不可用"} {
		if !strings.Contains(body, expected) {
			t.Errorf("status page omitted coarse status %q", expected)
		}
	}
}

func TestPublicPagesRenderVerifiedGitHubDownloadIndependently(t *testing.T) {
	const filename = "TermLink-Android-0.3.7-137.apk"
	const download = "https://github.com/myucxy/TermLink/releases/download/v0.3.7/" + filename
	portal := newTestPortal(t, &testOIDCFlow{})
	portal.releaseSource = publicReleaseSourceFunc(func(_ context.Context, target PublicReleaseTarget) (PublicRelease, error) {
		if target.Platform != "android" {
			return PublicRelease{}, ErrPublicReleaseUnavailable
		}
		return PublicRelease{Target: target, Version: "0.3.7", Build: 137, PublishedAt: portal.now(),
			ArtifactFilename: filename, DownloadURL: download, SHA256: strings.Repeat("ab", 32),
			SizeBytes: 1024, SigningStatus: "verified", ReleaseNotes: "GitHub <fix>"}, nil
	})
	for _, page := range []string{"/downloads", "/releases"} {
		response := performRequest(portal.Handler(), http.MethodGet, page, nil)
		body := response.Body.String()
		if response.Code != http.StatusOK || !strings.Contains(body, "Build 137") ||
			strings.Count(body, "data-platform-card=") != len(fixedPublicReleaseTargets) || !strings.Contains(body, "暂不可用") {
			t.Fatalf("%s did not render the available and unavailable targets independently", page)
		}
		if page == "/downloads" && (strings.Count(body, `href="`+download+`"`) != 1 || strings.Contains(body, "下载 Windows")) {
			t.Fatal("download links do not match the verified GitHub asset")
		}
		if page == "/releases" && (!strings.Contains(body, "GitHub &lt;fix&gt;") || strings.Contains(body, "AppShip")) {
			t.Fatal("release notes must be escaped and correctly attributed")
		}
	}
}
