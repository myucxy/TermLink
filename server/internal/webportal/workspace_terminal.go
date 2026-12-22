package webportal

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"net/http"
	"os"
)

const maxWorkspaceTerminalCoreBytes = 8 << 20

// LoadWorkspaceTerminalCore accepts a prebuilt artifact from the separate core repository.
func LoadWorkspaceTerminalCore(path, digest string) ([]byte, error) {
	if path == "" && digest == "" {
		return nil, nil
	}
	expected, err := hex.DecodeString(digest)
	if path == "" || err != nil || len(expected) != sha256.Size {
		return nil, errors.New("terminal core requires a WASM path and a SHA-256 digest")
	}
	file, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || !info.Mode().IsRegular() {
		return nil, errors.New("terminal core must be a regular file")
	}
	artifact, err := io.ReadAll(io.LimitReader(file, maxWorkspaceTerminalCoreBytes+1))
	if err != nil {
		return nil, err
	}
	if len(artifact) > maxWorkspaceTerminalCoreBytes || !bytes.HasPrefix(artifact, []byte("\x00asm\x01\x00\x00\x00")) {
		return nil, errors.New("invalid terminal core WASM artifact")
	}
	actual := sha256.Sum256(artifact)
	if !bytes.Equal(actual[:], expected) {
		return nil, errors.New("terminal core WASM SHA-256 mismatch")
	}
	return artifact, nil
}

func (p *Portal) workspaceTerminalCore(w http.ResponseWriter, r *http.Request) {
	if p.config.WorkspaceTerminalCore == nil {
		http.NotFound(w, r)
		return
	}
	p.staticAsset(w, "application/wasm", p.config.WorkspaceTerminalCore)
}
