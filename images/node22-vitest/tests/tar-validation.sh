#!/usr/bin/env bash
set -Eeuo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
IMAGE_TAG="ms-sandbox-node22-vitest"
# Optional mutex directory (mkdir/rmdir) for machines where several builds must not run at once.
DOCKER_LOCK_DIR="${DOCKER_BUILD_LOCK_DIR:-}"
# First interpreter that really runs (on Windows `python3` can be a Store stub that only prints a hint).
PYTHON=""
for candidate in python3 python; do
  if "$candidate" -c 'pass' >/dev/null 2>&1; then PYTHON="$candidate"; break; fi
done
[ -n "$PYTHON" ] || { echo "python3 is required to build the tar fixtures" >&2; exit 1; }
PASSED=0
FAILED=0
SCRIPT='echo ok'

acquire_docker_lock() {
  [ -n "$DOCKER_LOCK_DIR" ] || return 0
  until mkdir "$DOCKER_LOCK_DIR" 2>/dev/null; do
    sleep 5
  done
}

release_docker_lock() {
  [ -z "$DOCKER_LOCK_DIR" ] || rmdir "$DOCKER_LOCK_DIR" 2>/dev/null || true
}

run_case() {
  local name="$1"
  local expected="$2"
  local tar_path="$3"
  local nonce="${name}-$(date +%s%N)"
  local len=${#SCRIPT}
  local output rc result

  set +e
  output=$( { printf '%s\n' "$nonce"; printf '%s\n' "$len"; printf '%s' "$SCRIPT"; cat "$tar_path"; } | docker run --rm -i --read-only --network none --cap-drop ALL --security-opt no-new-privileges --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 "$IMAGE_TAG" 2>&1 )
  rc=$?
  set -e

  if printf '%s\n' "$output" | grep -q '"result":"INVALID_BUNDLE"'; then
    result="INVALID_BUNDLE"
  elif printf '%s\n' "$output" | grep -q '"result":"FINISHED"'; then
    result="FINISHED"
  else
    result="UNKNOWN"
  fi

  if [[ "$result" == "$expected" ]] && [[ "$expected" == "FINISHED" ]] && [[ "$rc" -eq 0 ]]; then
    PASSED=$((PASSED + 1))
    printf 'PASS %-34s expected=%-14s observed=%-14s rc=%s\n' "$name" "$expected" "$result" "$rc"
  elif [[ "$result" == "$expected" ]] && [[ "$expected" == "INVALID_BUNDLE" ]] && [[ "$rc" -eq 22 ]]; then
    PASSED=$((PASSED + 1))
    printf 'PASS %-34s expected=%-14s observed=%-14s rc=%s\n' "$name" "$expected" "$result" "$rc"
  else
    FAILED=$((FAILED + 1))
    printf 'FAIL %-34s expected=%-14s observed=%-14s rc=%s\n' "$name" "$expected" "$result" "$rc"
    printf '%s\n' "$output"
    return 1
  fi
}

build_image() {
  # Build from the new layout: context is images/ (parent dir), Dockerfile at images/node22-vitest/Dockerfile.
  # Stage a LF-only copy of the build context and send it to Docker via stdin (tar stream), so that
  # Windows host paths are not passed to Docker directly (they are fragile in Git Bash).
  local images_root ctx
  images_root="$(cd "$REPO_ROOT/images" && pwd)"
  ctx=$(mktemp -d)
  trap 'rm -rf "$ctx"' RETURN
  mkdir -p "$ctx/common" "$ctx/node22-vitest"
  tr -d '\r' < "$images_root/common/supervisor.sh" > "$ctx/common/supervisor.sh"
  tr -d '\r' < "$images_root/node22-vitest/Dockerfile" > "$ctx/node22-vitest/Dockerfile"
  mkdir -p "$ctx/node22-vitest/libs"
  for f in package.json package-lock.json vitest.config.mjs oom-reporter.mjs oom-guard.mjs; do
    tr -d '\r' < "$images_root/node22-vitest/libs/$f" > "$ctx/node22-vitest/libs/$f"
  done
  tr -d '\r' < "$images_root/.dockerignore" > "$ctx/.dockerignore"
  # Send the staged context as a tar stream; -f - tells Docker to read it from stdin.
  tar -cf - -C "$ctx" . | docker build -t "$IMAGE_TAG" -f node22-vitest/Dockerfile - > /dev/null
}

main() {
  local overall_rc=0
  local tmpdir workdir name
  tmpdir=$(mktemp -d)
  trap 'if [ -n "${tmpdir:-}" ]; then rm -rf "$tmpdir"; fi' EXIT

  acquire_docker_lock
  build_image
  release_docker_lock

  workdir="$tmpdir/accepted"
  mkdir -p "$workdir/sub/inner"
  printf 'hello\n' > "$workdir/root.txt"
  printf 'world\n' > "$workdir/sub/inner/file.txt"
  tar -cf "$tmpdir/accepted.tar" -C "$workdir" .
  run_case "accepted-regular-files" "FINISHED" "$tmpdir/accepted.tar" || overall_rc=1

  workdir="$tmpdir/depth-limit"
  mkdir -p "$workdir/d1/d2/d3/d4/d5/d6/d7/d8/d9"
  printf 'ok' > "$workdir/d1/d2/d3/d4/d5/d6/d7/d8/d9/file.txt"
  tar -cf "$tmpdir/depth-limit.tar" -C "$workdir" d1
  run_case "accepted-depth-limit" "FINISHED" "$tmpdir/depth-limit.tar" || overall_rc=1

  workdir="$tmpdir/entry-limit"
  mkdir -p "$workdir"
  for i in $(seq 1 499); do printf 'x' > "$workdir/$i.txt"; done
  tar -cf "$tmpdir/entry-limit.tar" -C "$workdir" .
  run_case "accepted-entry-limit" "FINISHED" "$tmpdir/entry-limit.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/path-length-256.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
name = 'd/' + ('A' * 254)
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo(name)
    data = b'ok'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "accepted-path-length-256" "FINISHED" "$tmpdir/path-length-256.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/path-length-257.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
name = 'd/' + ('A' * 255)
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo(name)
    data = b'ok'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-path-length-257" "INVALID_BUNDLE" "$tmpdir/path-length-257.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/symlink.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('link')
    ti.type = tarfile.SYMTYPE
    ti.linkname = '/etc/passwd'
    tf.addfile(ti)
PY
  run_case "rejected-symlink" "INVALID_BUNDLE" "$tmpdir/symlink.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/hardlink.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    a = tarfile.TarInfo('original')
    payload = b'hello'
    a.size = len(payload)
    tf.addfile(a, io.BytesIO(payload))
    b = tarfile.TarInfo('copy')
    b.type = tarfile.LNKTYPE
    b.linkname = 'original'
    tf.addfile(b)
PY
  run_case "rejected-hardlink" "INVALID_BUNDLE" "$tmpdir/hardlink.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/fifo.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('fifo')
    ti.type = tarfile.FIFOTYPE
    tf.addfile(ti)
PY
  run_case "rejected-fifo" "INVALID_BUNDLE" "$tmpdir/fifo.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/char-device.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('char')
    ti.type = tarfile.CHRTYPE
    tf.addfile(ti)
PY
  run_case "rejected-char-device" "INVALID_BUNDLE" "$tmpdir/char-device.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/block-device.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('block')
    ti.type = tarfile.BLKTYPE
    tf.addfile(ti)
PY
  run_case "rejected-block-device" "INVALID_BUNDLE" "$tmpdir/block-device.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/newline-name.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('bad\nname.txt')
    data = b'ok'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-newline-name" "INVALID_BUNDLE" "$tmpdir/newline-name.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/duplicate-names.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    for _ in range(2):
        ti = tarfile.TarInfo('dup.txt')
        data = b'ok'
        ti.size = len(data)
        tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-duplicate-names" "INVALID_BUNDLE" "$tmpdir/duplicate-names.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/duplicate-dir-file.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    d = tarfile.TarInfo('same')
    d.type = tarfile.DIRTYPE
    tf.addfile(d)
    f = tarfile.TarInfo('same')
    data = b'data'
    f.size = len(data)
    tf.addfile(f, io.BytesIO(data))
PY
  run_case "rejected-duplicate-dir-file" "INVALID_BUNDLE" "$tmpdir/duplicate-dir-file.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/sparse-file.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('sparse.bin')
    ti.type = tarfile.GNUTYPE_SPARSE
    ti.size = 1024 * 1024
    tf.addfile(ti, io.BytesIO(b'\x00' * (1024 * 1024)))
PY
  run_case "rejected-sparse-file" "INVALID_BUNDLE" "$tmpdir/sparse-file.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/setuid.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('setuid.txt')
    ti.mode = 0o4755
    data = b'ok'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-setuid" "INVALID_BUNDLE" "$tmpdir/setuid.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/exotic-type.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('xheader')
    ti.type = tarfile.XHDTYPE
    tf.addfile(ti)
PY
  run_case "rejected-exotic-type" "INVALID_BUNDLE" "$tmpdir/exotic-type.tar" || overall_rc=1

  printf 'socket: cannot be stored in a tar archive; not included as a tar fixture.\n'

  "$PYTHON" - "$tmpdir/absolute.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('/tmp/dir/ok.txt')
    data = b'x'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-absolute-path" "INVALID_BUNDLE" "$tmpdir/absolute.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/leading-dotdot.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('../escaped.txt')
    data = b'x'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-leading-dotdot" "INVALID_BUNDLE" "$tmpdir/leading-dotdot.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/middle-dotdot.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('dir/../escape.txt')
    data = b'x'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-middle-dotdot" "INVALID_BUNDLE" "$tmpdir/middle-dotdot.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/trailing-dotdot.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('dir/..')
    ti.type = tarfile.DIRTYPE
    tf.addfile(ti)
PY
  run_case "rejected-trailing-dotdot" "INVALID_BUNDLE" "$tmpdir/trailing-dotdot.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/encoded-dotdot.tar" <<'PY'
import io, sys, tarfile
p = sys.argv[1]
with tarfile.open(p, 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('./../escape.txt')
    data = b'x'
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "rejected-encoded-dotdot" "INVALID_BUNDLE" "$tmpdir/encoded-dotdot.tar" || overall_rc=1

  workdir="$tmpdir/long-name"
  mkdir -p "$workdir"
  name=$(printf 'A%.0s' $(seq 1 257))
  printf 'ok' > "$workdir/short.txt"
  tar -cf "$tmpdir/long-name.tar" --transform "s#^short.txt#$name#" -C "$workdir" short.txt
  run_case "rejected-name-too-long" "INVALID_BUNDLE" "$tmpdir/long-name.tar" || overall_rc=1

  workdir="$tmpdir/depth-over-limit"
  mkdir -p "$workdir/d1/d2/d3/d4/d5/d6/d7/d8/d9/d10"
  printf 'ok' > "$workdir/d1/d2/d3/d4/d5/d6/d7/d8/d9/d10/file.txt"
  tar -cf "$tmpdir/depth-over-limit.tar" -C "$workdir" d1
  run_case "rejected-depth-over-limit" "INVALID_BUNDLE" "$tmpdir/depth-over-limit.tar" || overall_rc=1

  workdir="$tmpdir/too-many-entries"
  mkdir -p "$workdir"
  for i in $(seq 1 501); do printf 'x' > "$workdir/$i.txt"; done
  tar -cf "$tmpdir/too-many-entries.tar" -C "$workdir" .
  run_case "rejected-entry-limit" "INVALID_BUNDLE" "$tmpdir/too-many-entries.tar" || overall_rc=1

  # The bundle is an uncompressed tar (04-ejecutor.md): a compressed one is rejected, never decompressed.
  gzip -c "$tmpdir/accepted.tar" > "$tmpdir/accepted.tar.gz"
  run_case "rejected-gzip-compressed-bundle" "INVALID_BUNDLE" "$tmpdir/accepted.tar.gz" || overall_rc=1

  printf 'not-a-tar' > "$tmpdir/not-a-tar.tar"
  run_case "rejected-not-a-tar" "INVALID_BUNDLE" "$tmpdir/not-a-tar.tar" || overall_rc=1


  "$PYTHON" - "$tmpdir/accepted-spaces.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('file with spaces.txt')
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-spaces" "FINISHED" "$tmpdir/accepted-spaces.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/accepted-unicode.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('año.txt')
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-unicode" "FINISHED" "$tmpdir/accepted-unicode.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/rejected-tab.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('file\tname.txt')
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-tab" "INVALID_BUNDLE" "$tmpdir/rejected-tab.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/accepted-backslash.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('file\\name.txt')
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-backslash" "FINISHED" "$tmpdir/accepted-backslash.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/accepted-leading-dash.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('-file.txt')
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-leading-dash" "FINISHED" "$tmpdir/accepted-leading-dash.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/accepted-gnu-long.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.GNU_FORMAT) as tf:
    ti = tarfile.TarInfo('d/' + ('A' * 150))
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-gnu-long" "FINISHED" "$tmpdir/accepted-gnu-long.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/rejected-gnu-long.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.GNU_FORMAT) as tf:
    ti = tarfile.TarInfo('d/' + ('A' * 260))
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-gnu-long" "INVALID_BUNDLE" "$tmpdir/rejected-gnu-long.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/accepted-ustar-prefix.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.USTAR_FORMAT) as tf:
    ti = tarfile.TarInfo('d/' + ('A' * 50) + '/' + ('B' * 50))
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-ustar-prefix" "FINISHED" "$tmpdir/accepted-ustar-prefix.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/rejected-hardlink-outside.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    b = tarfile.TarInfo('copy')
    b.type = tarfile.LNKTYPE
    b.linkname = '/etc/passwd'
    tf.addfile(b)
PY
  run_case "rejected-hardlink-outside" "INVALID_BUNDLE" "$tmpdir/rejected-hardlink-outside.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/rejected-setuid-noexec.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('setuid.txt')
    ti.mode = 0o4644
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-setuid-noexec" "INVALID_BUNDLE" "$tmpdir/rejected-setuid-noexec.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/rejected-setgid.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('setgid.txt')
    ti.mode = 0o2755
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-setgid" "INVALID_BUNDLE" "$tmpdir/rejected-setgid.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/accepted-sticky.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('sticky.txt')
    ti.mode = 0o1777
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-sticky" "FINISHED" "$tmpdir/accepted-sticky.tar" || overall_rc=1

  workdir="$tmpdir/sparse-gnu"
  mkdir -p "$workdir"
  # Use python to create a sparse file instead of truncate, to work cross-platform inside the test script
  "$PYTHON" - "$workdir/sparse.bin" <<'PY'
import sys
with open(sys.argv[1], 'wb') as f:
    f.truncate(1024 * 1024)
PY
  tar -cf "$tmpdir/rejected-sparse-gnu.tar" --sparse -C "$workdir" sparse.bin
  run_case "rejected-sparse-gnu" "INVALID_BUNDLE" "$tmpdir/rejected-sparse-gnu.tar" || overall_rc=1

  # A regular file whose content has an 'S' where a header would hold its typeflag (byte 156 of a
  # 512-byte block). Only real headers may be read for the typeflag: this bundle is legitimate.
  "$PYTHON" - "$tmpdir/accepted-s-in-data.tar" <<'PY'
import io, sys, tarfile
data = b'a' * 156 + b'S' + b'b' * 400
with tarfile.open(sys.argv[1], 'w', format=tarfile.GNU_FORMAT) as tf:
    ti = tarfile.TarInfo('solution.js')
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "accepted-s-byte-in-file-data" "FINISHED" "$tmpdir/accepted-s-in-data.tar" || overall_rc=1

  # A real PAX sparse archive, written by the GNU tar of the image itself: its listing shows a plain
  # regular file and only the GNU.sparse.* attributes give it away. Nothing but the layer 1 check for
  # those attributes stops it, so this case is the one that fails if that check is removed.
  MSYS_NO_PATHCONV=1 docker run --rm --entrypoint /bin/bash "$IMAGE_TAG" -c \
    'cd /tmp && truncate -s 1M hole.bin && printf X | dd of=hole.bin bs=1 seek=500000 conv=notrunc 2>/dev/null && tar --sparse --format=posix -cf - hole.bin' \
    > "$tmpdir/rejected-pax-sparse-real.tar"
  run_case "rejected-pax-sparse-real" "INVALID_BUNDLE" "$tmpdir/rejected-pax-sparse-real.tar" || overall_rc=1

  # A malformed PAX sparse header: GNU tar itself refuses to list it.
  "$PYTHON" - "$tmpdir/rejected-pax-sparse.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('sparse.bin')
    ti.size = 2
    ti.pax_headers = {'GNU.sparse.major': '1', 'GNU.sparse.minor': '0', 'GNU.sparse.realsize': '1048576'}
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-pax-sparse" "INVALID_BUNDLE" "$tmpdir/rejected-pax-sparse.tar" || overall_rc=1

  # Only the PAX headers are searched for GNU.sparse: a file whose CONTENT mentions it is legitimate.
  "$PYTHON" - "$tmpdir/accepted-sparse-word-in-content.tar" <<'PY'
import io, sys, tarfile
data = b'// GNU.sparse.realsize=1048576 is only a comment here\n'
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('notes.js')
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
PY
  run_case "accepted-sparse-word-in-content" "FINISHED" "$tmpdir/accepted-sparse-word-in-content.tar" || overall_rc=1

  # GNU tar takes the size of an entry from a PAX "size=" record over the one in the ustar header, which is
  # the one the typeflag walk reads: the two would lose track of each other, so the record is rejected.
  "$PYTHON" - "$tmpdir/rejected-pax-size-record.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('sized.txt')
    ti.size = 2
    ti.pax_headers = {'size': '2'}
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-pax-size-record" "INVALID_BUNDLE" "$tmpdir/rejected-pax-size-record.tar" || overall_rc=1

  # PAX attributes that do not change how the archive is read are still accepted (long path, times).
  "$PYTHON" - "$tmpdir/accepted-pax-path-and-times.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('src/' + 'p' * 120 + '/solution.js')
    ti.size = 2
    ti.mtime = 1700000000.5
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-pax-path-and-times" "FINISHED" "$tmpdir/accepted-pax-path-and-times.tar" || overall_rc=1

  # A tar cut in the middle of a file: tar --list fails, and the bundle must be rejected, not accepted.
  "$PYTHON" - "$tmpdir/rejected-truncated.tar" <<'PY'
import io, sys, tarfile
buf = io.BytesIO()
with tarfile.open(fileobj=buf, mode='w', format=tarfile.GNU_FORMAT) as tf:
    data = b'x' * 3000
    ti = tarfile.TarInfo('big.js')
    ti.size = len(data)
    tf.addfile(ti, io.BytesIO(data))
open(sys.argv[1], 'wb').write(buf.getvalue()[:1500])
PY
  run_case "rejected-truncated-tar" "INVALID_BUNDLE" "$tmpdir/rejected-truncated.tar" || overall_rc=1

  # A PAX header far bigger than any real one (a long path plus a few attributes is a few hundred bytes).
  "$PYTHON" - "$tmpdir/rejected-pax-header-too-big.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.PAX_FORMAT) as tf:
    ti = tarfile.TarInfo('big.txt')
    ti.size = 2
    ti.pax_headers = {'comment': 'x' * 9000}
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-pax-header-too-big" "INVALID_BUNDLE" "$tmpdir/rejected-pax-header-too-big.tar" || overall_rc=1

  # Two different names that only differ in how many spaces they have: awk field splitting would merge
  # them into one and report a false duplicate.
  "$PYTHON" - "$tmpdir/accepted-double-space.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.GNU_FORMAT) as tf:
    for name in ('a b', 'a  b'):
        ti = tarfile.TarInfo(name)
        ti.size = 2
        tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "accepted-double-space-names" "FINISHED" "$tmpdir/accepted-double-space.tar" || overall_rc=1

  # 307 characters that shrink to 11 if runs of spaces are merged: the length cap must see the real name.
  # Every component stays under NAME_MAX (255), so only the path length cap can reject this bundle.
  "$PYTHON" - "$tmpdir/rejected-space-run-length.tar" <<'PY'
import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w', format=tarfile.GNU_FORMAT) as tf:
    ti = tarfile.TarInfo('/'.join(['a' + ' ' * 100] * 3 + ['f']))
    ti.size = 2
    tf.addfile(ti, io.BytesIO(b'ok'))
PY
  run_case "rejected-space-run-over-length" "INVALID_BUNDLE" "$tmpdir/rejected-space-run-length.tar" || overall_rc=1

  # GNU tar stops reading at the first zero block, so a whole extra 512-byte block after the end marker
  # is ignored by it and must not be read as a header by the typeflag scan either.
  cp "$tmpdir/accepted.tar" "$tmpdir/trailing-block.tar"
  head -c 512 /dev/urandom >> "$tmpdir/trailing-block.tar"
  run_case "accepted-trailing-512-block" "FINISHED" "$tmpdir/trailing-block.tar" || overall_rc=1

  # GNU tar accepts a size field with a leading space (it reads 6 here). A scan that read it differently
  # would lose track of where the headers are, so the field must be plain octal digits: rejected.
  "$PYTHON" - "$tmpdir/rejected-size-leading-space.tar" <<'PY'
import io, sys, tarfile
buf = io.BytesIO()
with tarfile.open(fileobj=buf, mode='w', format=tarfile.GNU_FORMAT) as tf:
    ti = tarfile.TarInfo('f')
    ti.size = 6
    tf.addfile(ti, io.BytesIO(b'hello\n'))
raw = bytearray(buf.getvalue())
raw[124:136] = b' 0000000006\x00'
raw[148:156] = b' ' * 8
raw[148:156] = ('%06o' % sum(raw[:512])).encode() + b'\x00 '
open(sys.argv[1], 'wb').write(bytes(raw))
PY
  run_case "rejected-size-leading-space" "INVALID_BUNDLE" "$tmpdir/rejected-size-leading-space.tar" || overall_rc=1

  cp "$tmpdir/accepted.tar" "$tmpdir/trailing-garbage.tar"
  echo "garbage" >> "$tmpdir/trailing-garbage.tar"
  run_case "accepted-trailing-garbage" "FINISHED" "$tmpdir/trailing-garbage.tar" || overall_rc=1

  "$PYTHON" - "$tmpdir/empty.tar" <<'PY'
import tarfile, sys
with tarfile.open(sys.argv[1], 'w') as tf:
    pass
PY
  run_case "rejected-empty" "INVALID_BUNDLE" "$tmpdir/empty.tar" || overall_rc=1

  bzip2 -c "$tmpdir/accepted.tar" > "$tmpdir/rejected-bzip2.tar.bz2"
  run_case "rejected-bzip2" "INVALID_BUNDLE" "$tmpdir/rejected-bzip2.tar.bz2" || overall_rc=1

  xz -c "$tmpdir/accepted.tar" > "$tmpdir/rejected-xz.tar.xz"
  run_case "rejected-xz" "INVALID_BUNDLE" "$tmpdir/rejected-xz.tar.xz" || overall_rc=1

  echo
  echo "Summary: $PASSED passed, $FAILED failed"
  exit "$overall_rc"
}

main "$@"
