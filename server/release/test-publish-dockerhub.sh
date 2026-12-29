#!/usr/bin/env bash
# Offline trust-boundary tests for server/release/publish-dockerhub.sh.
set -euo pipefail
export LC_ALL=C

script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
publisher="$script_dir/publish-dockerhub.sh"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

fakebin="$tmp/bin"
mkdir -p "$fakebin"
log="$tmp/skopeo.log"
raw_manifest='{"schemaVersion":2,"mediaType":"application/vnd.oci.image.index.v1+json","manifests":[]}'
expected_digest=$(printf '%s' "$raw_manifest" | python3 -c 'import hashlib, sys; print("sha256:" + hashlib.sha256(sys.stdin.buffer.read()).hexdigest())')

cat > "$fakebin/skopeo" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
printf 'ARGS:%s\n' "$*" >> "$FAKE_SKOPEO_LOG"
case "$1" in
  login)
    token=$(cat)
    authfile=""
    prev=""
    for arg in "$@"; do
      if [[ "$prev" == "--authfile" ]]; then authfile="$arg"; fi
      prev="$arg"
    done
    [[ -n "$authfile" ]] || { echo "missing --authfile" >&2; exit 2; }
    [[ "$token" == "$FAKE_EXPECTED_TOKEN" ]] || { echo "unexpected stdin token" >&2; exit 2; }
    for arg in "$@"; do
      [[ "$arg" != *"$FAKE_EXPECTED_TOKEN"* ]] || { echo "token leaked in argv" >&2; exit 9; }
    done
    printf '{"auths":{"docker.io":{"auth":"dummy"}}}\n' > "$authfile"
    printf 'AUTHFILE:%s\n' "$authfile" >> "$FAKE_SKOPEO_LOG"
    ;;
  copy)
    [[ "$*" == *"--all"* && "$*" == *"--preserve-digests"* ]] || { echo "missing --all or --preserve-digests" >&2; exit 3; }
    ;;
  inspect)
    if [[ "${FAKE_BAD_DIGEST:-0}" == "1" ]]; then
      printf '{"tampered":true}'
    else
      printf '%s' "$FAKE_RAW_MANIFEST"
    fi
    ;;
  *)
    echo "unexpected skopeo command: $1" >&2
    exit 4
    ;;
esac
EOF
chmod +x "$fakebin/skopeo"

make_bundle() {
  local dir="$1"
  mkdir -p "$dir"
  printf 'fake-oci-bytes' > "$dir/TermLink-Server-0.4.1-151.oci.tar"
  printf 'fake-src-bytes' > "$dir/TermLink-Server-0.4.1-151-source.tar.gz"
  python3 - "$dir" "$expected_digest" <<'PY'
import hashlib, json, sys
from pathlib import Path
d = Path(sys.argv[1])
digest = sys.argv[2]
def h(p): return hashlib.sha256(p.read_bytes()).hexdigest()
oci = "TermLink-Server-0.4.1-151.oci.tar"
src = "TermLink-Server-0.4.1-151-source.tar.gz"
meta = {
    "schema_version": 1,
    "kind": "termlink-server-release",
    "tag": "server-v0.4.1",
    "version": "0.4.1",
    "build_number": 151,
    "source_revision": "9" * 40,
    "index_digest": digest,
    "unsigned": True,
    "local_signing_required": True,
    "oci_archive": oci,
    "oci_archive_sha256": h(d / oci),
    "source_archive": src,
    "source_archive_sha256": h(d / src),
}
(d / "server-release.json").write_text(json.dumps(meta), encoding="utf-8")
sums = "\n".join(f"{h(d / n)}  {n}" for n in [oci, src, "server-release.json"]) + "\n"
(d / "SHA256SUMS").write_text(sums, encoding="utf-8")
PY
}

# 1. Valid bundle pushes 0.4.1, 0.4.1-build.151, and latest, verifies digest, cleans authfile.
bundle="$tmp/valid"
make_bundle "$bundle"
fixture_cred="fixture-cred"
: > "$log"
output=$(PATH="$fakebin:$PATH" \
  FAKE_SKOPEO_LOG="$log" \
  FAKE_RAW_MANIFEST="$raw_manifest" \
  FAKE_EXPECTED_TOKEN="$fixture_cred" \
  DOCKERHUB_USERNAME="myucxy" \
  DOCKERHUB_TOKEN="$fixture_cred" \
  bash "$publisher" --directory "$bundle" --repository docker.io/myucxy/termlink --tag-latest)
grep -Fq "docker.io/myucxy/termlink (0.4.1 0.4.1-build.151 latest) -> $expected_digest" <<< "$output"
grep -Fq "docker://docker.io/myucxy/termlink:0.4.1" "$log"
grep -Fq "docker://docker.io/myucxy/termlink:0.4.1-build.151" "$log"
grep -Fq "docker://docker.io/myucxy/termlink:latest" "$log"
authfile=$(grep '^AUTHFILE:' "$log" | head -n 1 | cut -d: -f2-)
[[ -n "$authfile" && ! -e "$authfile" ]] || { echo "authfile was not cleaned up: $authfile" >&2; exit 1; }

# 2. --no-tag-latest omits latest tag.
: > "$log"
PATH="$fakebin:$PATH" \
  FAKE_SKOPEO_LOG="$log" \
  FAKE_RAW_MANIFEST="$raw_manifest" \
  FAKE_EXPECTED_TOKEN="$fixture_cred" \
  DOCKERHUB_USERNAME="myucxy" \
  DOCKERHUB_TOKEN="$fixture_cred" \
  bash "$publisher" --directory "$bundle" --repository docker.io/myucxy/termlink --no-tag-latest >/dev/null
! grep -Fq ":latest" "$log" || { echo "--no-tag-latest still pushed latest" >&2; exit 1; }

# 3. Tampered OCI archive fails closed before invoking skopeo.
tampered="$tmp/tampered"
make_bundle "$tampered"
printf 'corrupted' >> "$tampered/TermLink-Server-0.4.1-151.oci.tar"
: > "$log"
if PATH="$fakebin:$PATH" \
  FAKE_SKOPEO_LOG="$log" \
  FAKE_RAW_MANIFEST="$raw_manifest" \
  FAKE_EXPECTED_TOKEN="$fixture_cred" \
  DOCKERHUB_USERNAME="myucxy" \
  DOCKERHUB_TOKEN="$fixture_cred" \
  bash "$publisher" --directory "$tampered" --repository docker.io/myucxy/termlink --tag-latest 2>/dev/null; then
  echo "Tampered archive was accepted" >&2
  exit 1
fi
[[ ! -s "$log" ]] || { echo "skopeo was invoked despite tampered archive" >&2; exit 1; }

# 4. Remote digest mismatch fails closed.
: > "$log"
if PATH="$fakebin:$PATH" \
  FAKE_SKOPEO_LOG="$log" \
  FAKE_RAW_MANIFEST="$raw_manifest" \
  FAKE_BAD_DIGEST=1 \
  FAKE_EXPECTED_TOKEN="$fixture_cred" \
  DOCKERHUB_USERNAME="myucxy" \
  DOCKERHUB_TOKEN="$fixture_cred" \
  bash "$publisher" --directory "$bundle" --repository docker.io/myucxy/termlink --no-tag-latest 2>/dev/null; then
  echo "Remote digest mismatch was accepted" >&2
  exit 1
fi

# 5. Non-Docker-Hub repository is rejected before touching skopeo.
: > "$log"
if PATH="$fakebin:$PATH" \
  FAKE_SKOPEO_LOG="$log" \
  FAKE_RAW_MANIFEST="$raw_manifest" \
  FAKE_EXPECTED_TOKEN="$fixture_cred" \
  DOCKERHUB_USERNAME="myucxy" \
  DOCKERHUB_TOKEN="$fixture_cred" \
  bash "$publisher" --directory "$bundle" --repository ghcr.io/myucxy/termlink --no-tag-latest 2>/dev/null; then
  echo "Non-docker.io repository was accepted" >&2
  exit 1
fi
[[ ! -s "$log" ]] || { echo "skopeo was invoked for invalid repository" >&2; exit 1; }

echo "PASS publish-dockerhub: digest preservation, stdin auth cleanup, tag options, tamper & mismatch fences"
