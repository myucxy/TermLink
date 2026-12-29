#!/usr/bin/env bash
# Push an already-verified TermLink Server multi-arch OCI archive to Docker Hub
# while preserving the exact OCI index digest across all tags.
set -euo pipefail
export LC_ALL=C

directory=""
repository="docker.io/myucxy/termlink"
tag_latest=true

while [[ $# -gt 0 ]]; do
  case "$1" in
    --directory)
      directory=${2:?missing value for --directory}
      shift 2
      ;;
    --repository)
      repository=${2:?missing value for --repository}
      shift 2
      ;;
    --tag-latest)
      tag_latest=true
      shift
      ;;
    --no-tag-latest)
      tag_latest=false
      shift
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 2
      ;;
  esac
done

[[ -n "$directory" && -d "$directory" ]] || { echo "Expected an existing --directory" >&2; exit 2; }
[[ "$repository" =~ ^docker\.io/[a-z0-9]+([._-][a-z0-9]+)*/[a-z0-9]+([._-][a-z0-9]+)*$ ]] || {
  echo "Refusing unexpected Docker Hub repository: $repository" >&2
  exit 2
}
[[ -n "${DOCKERHUB_USERNAME:-}" && -n "${DOCKERHUB_TOKEN:-}" ]] || {
  echo "DOCKERHUB_USERNAME and DOCKERHUB_TOKEN must be set" >&2
  exit 2
}

verified=$(python3 - "$directory" <<'PY'
import hashlib
import json
import re
import sys
from pathlib import Path

directory = Path(sys.argv[1]).resolve()
meta_path = directory / "server-release.json"
sums_path = directory / "SHA256SUMS"

def require(cond: bool, msg: str) -> None:
    if not cond:
        raise SystemExit(f"publish-dockerhub: {msg}")

def file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

require(meta_path.is_file() and not meta_path.is_symlink(), "missing server-release.json")
require(sums_path.is_file() and not sums_path.is_symlink(), "missing SHA256SUMS")

meta = json.loads(meta_path.read_text(encoding="utf-8"))
require(meta.get("schema_version") == 1, "unsupported schema_version")
require(meta.get("kind") == "termlink-server-release", "unexpected kind")
version = meta.get("version")
build = meta.get("build_number")
index_digest = meta.get("index_digest")
oci_archive = meta.get("oci_archive")
oci_sha = meta.get("oci_archive_sha256")
source_archive = meta.get("source_archive")
source_sha = meta.get("source_archive_sha256")

require(isinstance(version, str) and re.fullmatch(r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", version) is not None, "invalid version")
require(type(build) is int and 1 <= build <= 65535, "invalid build_number")
require(isinstance(index_digest, str) and re.fullmatch(r"sha256:[0-9a-f]{64}", index_digest) is not None, "invalid index_digest")
expected_prefix = f"TermLink-Server-{version}-{build}"
require(oci_archive == f"{expected_prefix}.oci.tar", "unexpected oci_archive name")
require(source_archive == f"{expected_prefix}-source.tar.gz", "unexpected source_archive name")
require(isinstance(oci_sha, str) and re.fullmatch(r"[0-9a-f]{64}", oci_sha) is not None, "invalid oci_archive_sha256")
require(isinstance(source_sha, str) and re.fullmatch(r"[0-9a-f]{64}", source_sha) is not None, "invalid source_archive_sha256")

sums: dict[str, str] = {}
for raw in sums_path.read_text(encoding="utf-8").splitlines():
    line = raw.strip()
    if not line:
        continue
    parts = line.split(None, 1)
    require(len(parts) == 2 and re.fullmatch(r"[0-9a-fA-F]{64}", parts[0]) is not None, "malformed SHA256SUMS line")
    name = parts[1].lstrip("*")
    require("/" not in name and "\\" not in name and name not in sums, f"unsafe or duplicate SHA256SUMS entry: {name}")
    sums[name] = parts[0].lower()

expected_files = {oci_archive, source_archive, "server-release.json"}
require(set(sums) == expected_files, "SHA256SUMS inventory mismatch")
for name, expected in sums.items():
    path = directory / name
    require(path.is_file() and not path.is_symlink(), f"missing regular asset: {name}")
    actual = file_sha256(path)
    require(actual == expected, f"SHA256SUMS digest mismatch for {name}")

require(sums[oci_archive] == oci_sha, "oci_archive_sha256 mismatch")
require(sums[source_archive] == source_sha, "source_archive_sha256 mismatch")
print(f"{version}\t{build}\t{index_digest}\t{directory / oci_archive}")
PY
)

IFS=$'\t' read -r version build expected_digest archive_path <<< "$verified"

tags=("$version" "$version-build.$build")
if [[ "$tag_latest" == true ]]; then
  tags+=("latest")
fi

authdir=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/termlink-dockerhub.XXXXXXXX")
chmod 700 "$authdir"
authfile="$authdir/auth.json"
trap 'rm -rf "$authdir"' EXIT

printf '%s' "$DOCKERHUB_TOKEN" | skopeo login --authfile "$authfile" --username "$DOCKERHUB_USERNAME" --password-stdin docker.io >/dev/null
chmod 600 "$authfile" 2>/dev/null || true

for tag in "${tags[@]}"; do
  dest="docker://$repository:$tag"
  echo "Pushing verified OCI archive to $dest ($expected_digest)"
  skopeo copy --retry-times 3 --all --preserve-digests --authfile "$authfile" \
    "oci-archive:$archive_path" "$dest"
  remote_digest=$(skopeo inspect --retry-times 3 --raw --authfile "$authfile" "$dest" | python3 -c 'import hashlib, sys; print("sha256:" + hashlib.sha256(sys.stdin.buffer.read()).hexdigest())')
  if [[ "$remote_digest" != "$expected_digest" ]]; then
    echo "Remote digest mismatch for $dest: expected $expected_digest, got $remote_digest" >&2
    exit 1
  fi
done

echo "Verified Docker Hub release: $repository (${tags[*]}) -> $expected_digest"
