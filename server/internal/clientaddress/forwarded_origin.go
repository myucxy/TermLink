package clientaddress

import (
	"net/http"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
)

// RequestHTTPSOrigin returns the HTTPS origin for dynamic browser redirects.
// A proxy may terminate TLS or rewrite Host independently.
func RequestHTTPSOrigin(r *http.Request) (string, bool) {
	if r == nil {
		return "", false
	}
	host, proto := forwardedOrigin(r)
	if proto == "http" || (proto == "" && r.TLS == nil) {
		return "", false
	}
	if host == "" {
		host = r.Host
	}
	if !validAuthority(host) {
		return "", false
	}
	return "https://" + host, true
}

// RequestUsesHost also accepts the original Host when the proxy preserved it.
// Host-only forwarding remains usable for same-origin form checks.
func RequestUsesHost(r *http.Request, expected string) bool {
	if r == nil || !validAuthority(expected) {
		return false
	}
	if strings.EqualFold(r.Host, expected) {
		return true
	}
	host, proto := forwardedOrigin(r)
	return proto != "http" && strings.EqualFold(host, expected)
}

// OriginUsesRequestHost accepts only an HTTPS origin, optionally with a root slash.
func OriginUsesRequestHost(value string, r *http.Request) bool {
	origin, err := url.Parse(value)
	return err == nil && origin.Scheme == "https" && origin.User == nil &&
		(origin.Path == "" || origin.Path == "/") && origin.RawPath == "" &&
		!strings.ContainsAny(value, "?#") && RequestUsesHost(r, origin.Host)
}

// Trust only the immediate socket peer. X-Forwarded-For and X-Real-IP describe
// clients, never proxies. Discard both origin headers if either is ambiguous.
func forwardedOrigin(r *http.Request) (string, string) {
	peer, ok := remoteAddress(r.RemoteAddr)
	if !ok || !(trustedProxyPeer(peer) || peer.IsLinkLocalUnicast()) {
		return "", ""
	}
	host, hostOK := singleOriginHeader(r.Header.Values("X-Forwarded-Host"))
	proto, protoOK := singleOriginHeader(r.Header.Values("X-Forwarded-Proto"))
	proto = strings.ToLower(proto)
	if !hostOK || !protoOK || (host != "" && !validAuthority(host)) ||
		(proto != "" && proto != "http" && proto != "https") {
		return "", ""
	}
	return host, proto
}

func singleOriginHeader(values []string) (string, bool) {
	if len(values) == 0 {
		return "", true
	}
	if len(values) != 1 {
		return "", false
	}
	value := strings.Trim(values[0], " \t")
	return value, value != "" && !strings.Contains(value, ",")
}

// Accept DNS names, IPv4 and bracketed IPv6, each with an optional TCP port.
// Parse the authority itself so URL delimiters and escaped bytes cannot be
// reinterpreted when it is used to construct a redirect.
func validAuthority(host string) bool {
	if strings.HasPrefix(host, "[") {
		literal, rest, ok := strings.Cut(host[1:], "]")
		ip, err := netip.ParseAddr(literal)
		return ok && err == nil && ip.Is6() && ip.Zone() == "" &&
			(rest == "" || (strings.HasPrefix(rest, ":") && validPort(rest[1:])))
	}
	name, port, hasPort := strings.Cut(host, ":")
	if hasPort && !validPort(port) {
		return false
	}
	name = strings.TrimSuffix(name, ".")
	if name == "" || len(name) > 253 {
		return false
	}
	if strings.Trim(name, "0123456789.") == "" {
		ip, err := netip.ParseAddr(name)
		return err == nil && ip.Is4()
	}
	for _, label := range strings.Split(name, ".") {
		if len(label) == 0 || len(label) > 63 || label[0] == '-' || label[len(label)-1] == '-' {
			return false
		}
		for _, c := range label {
			if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-') {
				return false
			}
		}
	}
	return true
}

func validPort(port string) bool {
	n, err := strconv.ParseUint(port, 10, 16)
	return err == nil && n != 0
}
