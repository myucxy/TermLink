package webportal

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestWorkspaceTerminalArtifactAndCSP(t *testing.T) {
	const path = "/assets/workspace-terminal-core.wasm"
	portal := newTestPortal(t, &testOIDCFlow{})
	disabled := performRequest(portal.Handler(), http.MethodGet, path, nil)
	if disabled.Code != http.StatusNotFound {
		t.Fatalf("unconfigured terminal module returned %d", disabled.Code)
	}
	if contents, err := LoadWorkspaceTerminalCore("", ""); err != nil || contents != nil {
		t.Fatalf("empty terminal config: %v %v", contents, err)
	}
	artifact := []byte("\x00asm\x01\x00\x00\x00")
	artifactPath := filepath.Join(t.TempDir(), "core.wasm")
	if err := os.WriteFile(artifactPath, artifact, 0600); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(artifact)
	digest := hex.EncodeToString(sum[:])
	if _, err := LoadWorkspaceTerminalCore(artifactPath, strings.Repeat("0", 64)); err == nil {
		t.Fatal("incorrect artifact digest accepted")
	}
	if _, err := LoadWorkspaceTerminalCore(artifactPath, ""); err == nil {
		t.Fatal("missing artifact digest accepted")
	}
	contents, err := LoadWorkspaceTerminalCore(artifactPath, digest)
	if err != nil || !bytes.Equal(contents, artifact) {
		t.Fatalf("verified artifact failed: %v", err)
	}
	portal.config.WorkspaceTerminalCore = contents
	handler := portal.Handler()
	response := performRequest(handler, http.MethodGet, path, nil)
	if response.Code != http.StatusOK || response.Header().Get("Content-Type") != "application/wasm" || !bytes.Equal(response.Body.Bytes(), artifact) {
		t.Fatalf("terminal module response: %d, %q, %x", response.Code, response.Header().Get("Content-Type"), response.Body.Bytes())
	}
	for _, location := range []string{workspacePath, "/account", "/admin", path} {
		response := performRequest(handler, http.MethodGet, location, nil)
		wasmAllowed := strings.Contains(response.Header().Get("Content-Security-Policy"), "'wasm-unsafe-eval'")
		if wasmAllowed != (location == workspacePath) {
			t.Fatalf("unexpected WASM policy at %s: %s", location, response.Header().Get("Content-Security-Policy"))
		}
	}
}
