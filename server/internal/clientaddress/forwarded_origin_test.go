package clientaddress

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestForwardedOriginDependsOnlyOnDirectPeer(t *testing.T) {
	for _, peer := range []string{"127.0.0.1:8080", "[::1]:80", "172.18.0.2:31245", "10.0.0.1:80",
		"192.168.1.1:80", "[fd00::1]:8080", "169.254.1.1:9000", "[fe80::1%en0]:1234", "[::ffff:10.0.0.2]:80"} {
		r := httptest.NewRequest(http.MethodGet, "http://server:8080/", nil)
		r.RemoteAddr = peer
		r.Header.Set("X-Forwarded-For", "203.0.113.5")
		r.Header.Set("X-Forwarded-Host", "[2001:db8::1]:9443")
		r.Header.Set("X-Forwarded-Proto", "HTTPS")
		const want = "https://[2001:db8::1]:9443"
		if got, ok := RequestHTTPSOrigin(r); !ok || got != want || !OriginUsesRequestHost(want, r) {
			t.Errorf("trusted peer %q: origin %q ok=%v", peer, got, ok)
		}
	}
	for _, peer := range []string{"", "unknown", "203.0.113.2:5678", "[2001:db8::1]:443", "[::ffff:198.51.100.1]:443"} {
		r := httptest.NewRequest(http.MethodGet, "http://server:8080/", nil)
		r.RemoteAddr = peer
		r.Header.Set("X-Forwarded-For", "127.0.0.1")
		r.Header.Set("X-Real-IP", "10.0.0.1")
		r.Header.Set("X-Forwarded-Host", "alias.example")
		r.Header.Set("X-Forwarded-Proto", "https")
		if got, ok := RequestHTTPSOrigin(r); ok || got != "" || OriginUsesRequestHost("https://alias.example", r) {
			t.Errorf("untrusted peer %q supplied origin %q", peer, got)
		}
		r.TLS = httptest.NewRequest(http.MethodGet, "https://server:8080/", nil).TLS
		r.Header.Set("X-Forwarded-Proto", "http")
		if got, ok := RequestHTTPSOrigin(r); !ok || got != "https://server:8080" {
			t.Errorf("untrusted peer %q changed real TLS origin %q", peer, got)
		}
	}
}

func TestForwardedOriginValidatesAuthorityAndProtocolTogether(t *testing.T) {
	for _, host := range []string{"portal.example", "portal.example.:443", "localhost", "192.168.1.2:1", "[::1]", "[2001:db8::a]:65535"} {
		r := httptest.NewRequest(http.MethodGet, "https://upstream/", nil)
		r.RemoteAddr = "10.0.0.1:80"
		r.Header.Set("X-Forwarded-Host", host)
		if got, ok := RequestHTTPSOrigin(r); !ok || got != "https://"+host {
			t.Errorf("valid host %q rejected: %q", host, got)
		}
	}
	for _, host := range []string{"", " ", "host,host", "host/", "user@host", "host?query", "host#fragment", "host\\path", "host%2Fpath",
		"host:", "host:-1", "host:0", "host:65536", "host:1:2", "host:xyz", ":443", "-host", "host-", "host..example",
		"host example", "bad\r\n", "256.0.0.1", "[127.0.0.1]", "::1", "[::1", "[::1]x", "[::1]:0", "[fe80::1%25en0]",
		strings.Repeat("a", 64) + ".example"} {
		r := httptest.NewRequest(http.MethodGet, "http://upstream/", nil)
		r.RemoteAddr = "127.0.0.1:1234"
		r.Header.Set("X-Forwarded-Host", host)
		r.Header.Set("X-Forwarded-Proto", "https")
		if got, ok := RequestHTTPSOrigin(r); ok || RequestUsesHost(r, host) {
			t.Errorf("malformed host %q accepted or proto retained: %q", host, got)
		}
		r.Host = host
		r.Header.Del("X-Forwarded-Host")
		if _, ok := RequestHTTPSOrigin(r); ok {
			t.Errorf("malformed direct Host %q accepted", host)
		}
	}
	for _, tc := range []struct{ hosts, protos []string }{
		{[]string{"alias.example", "alias.example"}, []string{"https"}},
		{[]string{"alias.example"}, []string{"https", "https"}},
		{[]string{"alias.example"}, []string{"https,http"}},
		{[]string{"alias.example"}, []string{"https:"}},
		{[]string{"alias.example"}, []string{""}},
		{[]string{"alias.example"}, []string{"http"}},
	} {
		r := httptest.NewRequest(http.MethodGet, "http://upstream/", nil)
		r.RemoteAddr = "172.18.0.1:1234"
		r.Header["X-Forwarded-Host"] = tc.hosts
		r.Header["X-Forwarded-Proto"] = tc.protos
		if got, ok := RequestHTTPSOrigin(r); ok || RequestUsesHost(r, "alias.example") {
			t.Errorf("headers %+v produced %q or authorized alias", tc, got)
		}
	}
}

func TestForwardedProtoOnlyAndDirectOrigin(t *testing.T) {
	r := httptest.NewRequest(http.MethodGet, "http://portal.example:8443/", nil)
	r.RemoteAddr = "192.168.2.1:80"
	r.Header.Set("X-Forwarded-Proto", "https")
	if got, ok := RequestHTTPSOrigin(r); !ok || got != "https://portal.example:8443" {
		t.Fatalf("proto-only proxy origin = %q", got)
	}
	for _, suffix := range []string{"/path", "?", "?q=1", "#", "#fragment", "@other.example"} {
		if OriginUsesRequestHost("https://portal.example:8443"+suffix, r) {
			t.Errorf("accepted origin suffix %q", suffix)
		}
	}
}
