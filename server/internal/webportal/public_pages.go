package webportal

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/termlink/termlink/server/internal/agentupdate"
)

const (
	publicReleaseRequestTimeout = 8 * time.Second
	publicReleaseCacheTTL       = 45 * time.Second
)

var ErrPublicReleaseUnavailable = errors.New("public release is unavailable")

// PublicReleaseTarget is one of the fixed public client download targets.
// Custom sources receive this value but must not broaden it to other apps or
// channels.
type PublicReleaseTarget struct {
	Application  string
	Platform     string
	Architecture string
	FileKind     string
	DisplayName  string
}

// PublicRelease is the validated subset of GitHub Releases metadata that may
// be rendered on an unauthenticated page.
type PublicRelease struct {
	Target                PublicReleaseTarget
	Required              bool
	Version               string
	Build                 int64
	PublishedAt           time.Time
	ReleaseNotes          string
	DownloadURL           string
	ArtifactFilename      string
	SizeBytes             int64
	SHA256                string
	MinimumOS             string
	MinimumSupportedBuild *int64
	ForceAfter            *time.Time
	SigningStatus         string
	SignerFingerprint     string
}

// PublicReleaseSource is deliberately read-only. Implementations may only
// retrieve already-published metadata for a fixed target.
type PublicReleaseSource interface {
	Latest(context.Context, PublicReleaseTarget) (PublicRelease, error)
}

var fixedPublicReleaseTargets = []PublicReleaseTarget{
	{
		Application: "termlink-android", Platform: "android", Architecture: "universal",
		FileKind: "apk", DisplayName: "Android",
	},
	{
		Application: "termlink-win64", Platform: "windows", Architecture: "x64",
		FileKind: "exe", DisplayName: "Windows",
	},
	{
		Application: "termlink-macos-arm64", Platform: "macos", Architecture: "arm64",
		FileKind: "zip", DisplayName: "macOS (Apple Silicon)",
	},
	{
		Application: "termlink-macos-x64", Platform: "macos", Architecture: "x64",
		FileKind: "zip", DisplayName: "macOS (Intel)",
	},
}

type githubPublicReleaseSource struct {
	catalog agentupdate.PlatformCatalog
}

// NewGitHubPublicReleaseSource adapts a verified GitHubReleaseCatalog for
// unauthenticated public download pages and read-only admin version summaries.
func NewGitHubPublicReleaseSource(catalog agentupdate.PlatformCatalog) PublicReleaseSource {
	return githubPublicReleaseSource{catalog: catalog}
}

func (s githubPublicReleaseSource) Latest(ctx context.Context, target PublicReleaseTarget) (PublicRelease, error) {
	if s.catalog == nil || !isFixedPublicReleaseTarget(target) {
		return PublicRelease{}, ErrPublicReleaseUnavailable
	}
	offer, err := s.catalog.LatestStable(ctx, target.Platform, target.Architecture, 0)
	if err != nil || !offer.Available {
		return PublicRelease{}, ErrPublicReleaseUnavailable
	}
	if offer.SignerFingerprint == nil || *offer.SignerFingerprint == "" {
		return PublicRelease{}, ErrPublicReleaseUnavailable
	}
	return PublicRelease{
		Target:            target,
		Required:          offer.Required,
		Version:           offer.Version,
		Build:             offer.Build,
		ReleaseNotes:      offer.ReleaseNotes,
		PublishedAt:       offer.PublishedAt,
		DownloadURL:       offer.DownloadURL,
		ArtifactFilename:  offer.ArtifactFilename,
		SizeBytes:         offer.SizeBytes,
		SHA256:            offer.SHA256Hex,
		SigningStatus:     "verified",
		SignerFingerprint: *offer.SignerFingerprint,
	}, nil
}

type publicPageData struct {
	PageTitle   string
	Description string
	ActivePage  string
	SignedIn    bool
	AccountURL  string
	LoginURL    string
}

type publicReleaseCard struct {
	Target        PublicReleaseTarget
	Available     bool
	Release       PublicRelease
	PublishedDate string
	SizeLabel     string
}

type publicReleasePageData struct {
	publicPageData
	Releases []publicReleaseCard
}

type publicServiceStatus struct {
	Name        string
	State       string
	StateClass  string
	Description string
}

type publicStatusPageData struct {
	publicPageData
	CheckedAt string
	Services  []publicServiceStatus
}

type publicReleaseResult struct {
	index   int
	release PublicRelease
	err     error
}

type publicReleaseCache struct {
	mu       sync.Mutex
	ttl      time.Duration
	now      func() time.Time
	entries  map[string]publicReleaseCacheEntry
	inflight map[string]*publicReleaseFlight
}

type publicReleaseCacheEntry struct {
	release   PublicRelease
	expiresAt time.Time
}

type publicReleaseFlight struct {
	done    chan struct{}
	release PublicRelease
	err     error
}

func newPublicReleaseCache(ttl time.Duration, now func() time.Time) *publicReleaseCache {
	if now == nil {
		now = time.Now
	}
	return &publicReleaseCache{
		ttl: ttl, now: now, entries: make(map[string]publicReleaseCacheEntry),
		inflight: make(map[string]*publicReleaseFlight),
	}
}

func (c *publicReleaseCache) latest(ctx context.Context, source PublicReleaseSource, target PublicReleaseTarget) (PublicRelease, error) {
	if c == nil || source == nil || c.ttl <= 0 {
		return PublicRelease{}, ErrPublicReleaseUnavailable
	}
	key := target.Application + ":" + target.Platform + ":" + target.Architecture
	now := c.now().UTC()
	c.mu.Lock()
	if entry, ok := c.entries[key]; ok && now.Before(entry.expiresAt) {
		c.mu.Unlock()
		return clonePublicRelease(entry.release), nil
	}
	if flight, ok := c.inflight[key]; ok {
		c.mu.Unlock()
		select {
		case <-flight.done:
			return clonePublicRelease(flight.release), flight.err
		case <-ctx.Done():
			return PublicRelease{}, ErrPublicReleaseUnavailable
		}
	}
	flight := &publicReleaseFlight{done: make(chan struct{})}
	c.inflight[key] = flight
	c.mu.Unlock()

	fetchContext, cancel := context.WithTimeout(context.WithoutCancel(ctx), publicReleaseRequestTimeout)
	release, err := source.Latest(fetchContext, target)
	cancel()
	if err == nil && release.Target != target {
		err = ErrPublicReleaseUnavailable
	}

	c.mu.Lock()
	flight.release = clonePublicRelease(release)
	flight.err = err
	if err == nil {
		c.entries[key] = publicReleaseCacheEntry{release: clonePublicRelease(release), expiresAt: c.now().UTC().Add(c.ttl)}
	}
	delete(c.inflight, key)
	close(flight.done)
	c.mu.Unlock()
	return clonePublicRelease(release), err
}

func clonePublicRelease(release PublicRelease) PublicRelease {
	if release.MinimumSupportedBuild != nil {
		minimum := *release.MinimumSupportedBuild
		release.MinimumSupportedBuild = &minimum
	}
	if release.ForceAfter != nil {
		forceAfter := *release.ForceAfter
		release.ForceAfter = &forceAfter
	}
	return release
}

func (p *Portal) publicDownloads(w http.ResponseWriter, r *http.Request) {
	p.render(w, http.StatusOK, "public-downloads.html", publicReleasePageData{
		publicPageData: p.publicPage(r, "下载", "获取经过 GitHub Releases 发布校验的 Android、Windows 与 macOS 正式版本。", "downloads"),
		Releases:       p.loadPublicReleases(r.Context()),
	})
}

func (p *Portal) publicReleases(w http.ResponseWriter, r *http.Request) {
	p.render(w, http.StatusOK, "public-releases.html", publicReleasePageData{
		publicPageData: p.publicPage(r, "版本记录", "查看 GitHub Releases 稳定通道当前版本及其修复内容。", "releases"),
		Releases:       p.loadPublicReleases(r.Context()),
	})
}

func (p *Portal) publicSecurity(w http.ResponseWriter, r *http.Request) {
	p.render(w, http.StatusOK, "public-security.html", p.publicPage(r, "安全说明", "了解 TermLink 的加密边界、设备隔离与本地优先策略。", "security"))
}

func (p *Portal) publicStatus(w http.ResponseWriter, r *http.Request) {
	releases := p.loadPublicReleases(r.Context())
	available := 0
	for _, release := range releases {
		if release.Available {
			available++
		}
	}
	distribution := publicServiceStatus{Name: "客户端版本分发", State: "暂不可用", StateClass: "unavailable", Description: "当前无法确认公开稳定版本。"}
	if available == len(releases) && available > 0 {
		distribution = publicServiceStatus{Name: "客户端版本分发", State: "正常", StateClass: "operational", Description: "Android、Windows 与 macOS 稳定版本元数据可用。"}
	} else if available > 0 {
		distribution = publicServiceStatus{Name: "客户端版本分发", State: "部分受影响", StateClass: "degraded", Description: "部分平台的稳定版本元数据暂不可用。"}
	}
	data := publicStatusPageData{
		publicPageData: p.publicPage(r, "服务状态", "仅公开服务级摘要，不披露内部拓扑或诊断细节。", "status"),
		CheckedAt:      p.now().Format("2006-01-02 15:04 UTC"),
		Services: []publicServiceStatus{
			{Name: "Web 门户", State: "正常", StateClass: "operational", Description: "公开页面当前可访问。"},
			{Name: "账号与身份", State: "未公开", StateClass: "unknown", Description: "详细依赖状态不在公开页面披露。"},
			{Name: "实时连接", State: "未公开", StateClass: "unknown", Description: "连接拓扑与路由信息保持私有。"},
			distribution,
		},
	}
	p.render(w, http.StatusOK, "public-status.html", data)
}

func (p *Portal) publicPage(r *http.Request, title, description, active string) publicPageData {
	data := publicPageData{
		PageTitle: title, Description: description, ActivePage: active,
		AccountURL: "/account", LoginURL: "/login",
	}
	if session, err := p.readSession(r); err == nil {
		if _, accountErr := p.currentAccount(r.Context(), session); accountErr == nil {
			data.SignedIn = true
		}
	}
	return data
}

func (p *Portal) loadPublicReleases(parent context.Context) []publicReleaseCard {
	cards := make([]publicReleaseCard, len(fixedPublicReleaseTargets))
	for index, target := range fixedPublicReleaseTargets {
		cards[index].Target = target
	}
	if p.releaseSource == nil || p.releaseCache == nil {
		return cards
	}
	ctx, cancel := context.WithTimeout(parent, publicReleaseRequestTimeout)
	defer cancel()
	results := make(chan publicReleaseResult, len(cards))
	for index, target := range fixedPublicReleaseTargets {
		go func(index int, target PublicReleaseTarget) {
			release, err := p.releaseCache.latest(ctx, p.releaseSource, target)
			results <- publicReleaseResult{index: index, release: release, err: err}
		}(index, target)
	}
	for remaining := len(cards); remaining > 0; remaining-- {
		select {
		case result := <-results:
			if result.err != nil || result.release.Target != cards[result.index].Target {
				continue
			}
			cards[result.index].Available = true
			cards[result.index].Release = result.release
			cards[result.index].PublishedDate = result.release.PublishedAt.Format("2006-01-02")
			cards[result.index].SizeLabel = formatPublicArtifactSize(result.release.SizeBytes)
		case <-ctx.Done():
			return cards
		}
	}
	return cards
}

func isFixedPublicReleaseTarget(candidate PublicReleaseTarget) bool {
	for _, target := range fixedPublicReleaseTargets {
		if candidate == target {
			return true
		}
	}
	return false
}

func safePublicVersion(value string) bool {
	value = strings.TrimSpace(value)
	if value == "" || len(value) > 64 {
		return false
	}
	for index, character := range value {
		if (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z') ||
			(character >= '0' && character <= '9') || (index > 0 && strings.ContainsRune("._+-", character)) {
			continue
		}
		return false
	}
	return true
}

func safePublicText(value string, maximumBytes int, allowLineBreaks bool) bool {
	if len(value) > maximumBytes || !utf8.ValidString(value) {
		return false
	}
	for _, character := range value {
		if !unicode.IsControl(character) {
			continue
		}
		if allowLineBreaks && (character == '\n' || character == '\r' || character == '\t') {
			continue
		}
		return false
	}
	return true
}

func validPublicSigningStatus(value string) bool {
	switch strings.ToLower(strings.TrimSpace(value)) {
	case "manual_approved", "approved", "signed", "verified":
		return true
	default:
		return false
	}
}

func formatPublicArtifactSize(size int64) string {
	if size < 1024*1024 {
		return strconv.FormatInt((size+1023)/1024, 10) + " KiB"
	}
	return fmt.Sprintf("%.1f MiB", float64(size)/(1024*1024))
}
