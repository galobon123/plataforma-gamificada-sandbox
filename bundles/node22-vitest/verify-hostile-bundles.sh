#!/usr/bin/env bash
# Runs the hostile bundles (early-exit-zero, forged-report, unpack-bomb) and network-escape
# through the REAL layer 1 of the node22-vitest image (mirror of bundles/java21-junit/verify-hostile-bundles.sh).
#
# Usage: bundles/node22-vitest/verify-hostile-bundles.sh
#   IMAGE_TAG             image to test (default: ms-sandbox-node22-vitest:hostile-bundles)
#   SKIP_BUILD=1          do not build; test the image named by IMAGE_TAG as it is
#   NPROC_LIMIT           RLIMIT_NPROC of the containers (default 128)
#   DOCKER_BUILD_LOCK_DIR optional mutex directory for shared machines
#   SENSITIVITY=1         run only network-escape WITH a network and require it to turn red
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_DIR="$SCRIPT_DIR/../../images/node22-vitest"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-node22-vitest:hostile-bundles}"
NONCE="fedcba9876543210fedcba9876543210"
REPORT_PACKAGE_CAP=$((8 * 1024 * 1024)) # Owned by ReportPackageLimits.DEFAULT

# Git Bash on Windows argument conversion safety
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

if [ "${SENSITIVITY:-0}" = "1" ]; then NETWORK_FLAG="--network bridge"; else NETWORK_FLAG="--network none"; fi

HARDENING=(--read-only $NETWORK_FLAG --cap-drop ALL --security-opt no-new-privileges --user 1000:1000
    --memory 512m --memory-swap 512m --cpus 2 --pids-limit 128
    --ulimit nofile=256:256 --ulimit "nproc=${NPROC_LIMIT:-128}:${NPROC_LIMIT:-128}" --ulimit fsize=33554432:33554432
    --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000)

WORK="$(mktemp -d)"
BUILT_BY_US=0
PASSED=0
FAILED=0

cleanup() {
    rm -rf "$WORK"
    if [ "$BUILT_BY_US" -eq 1 ]; then docker rmi -f "$IMAGE_TAG" > /dev/null 2>&1 || true; fi
}
trap cleanup EXIT

pass() { PASSED=$((PASSED + 1)); printf 'PASS  %s\n' "$1"; }
fail() { FAILED=$((FAILED + 1)); printf 'FAIL  %s\n' "$1"; }
expect_eq() { if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected '$2', got '$3')"; fi; }

build_image() {
    if [ "${SKIP_BUILD:-0}" = "1" ]; then return; fi
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then until mkdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null; do sleep 5; done; fi
    local images_root ctx f
    images_root="$SCRIPT_DIR/../../images"
    ctx="$WORK/build-context"
    mkdir -p "$ctx/common" "$ctx/node22-vitest/libs"
    tr -d '\r' < "$images_root/common/supervisor.sh" > "$ctx/common/supervisor.sh"
    tr -d '\r' < "$images_root/node22-vitest/Dockerfile" > "$ctx/node22-vitest/Dockerfile"
    tr -d '\r' < "$images_root/.dockerignore" > "$ctx/.dockerignore"
    for f in package.json package-lock.json vitest.config.mjs oom-reporter.mjs oom-guard.mjs; do
        tr -d '\r' < "$images_root/node22-vitest/libs/$f" > "$ctx/node22-vitest/libs/$f"
    done
    tar -cf - -C "$ctx" . | docker build -q -t "$IMAGE_TAG" -f node22-vitest/Dockerfile - > "$WORK/build.log" 2>&1
    local status=${PIPESTATUS[1]}
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then rmdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null || true; fi
    if [ "$status" -ne 0 ]; then cat "$WORK/build.log" >&2; exit 1; fi
    BUILT_BY_US=1
}

RUNNER_FILE="$SCRIPT_DIR/../../images/node22-vitest/runner.sh"
if [ ! -f "$RUNNER_FILE" ]; then
    echo "ERROR: Missing runner.sh at $RUNNER_FILE" >&2
    exit 1
fi
RUNNER=$(tr -d '\r' < "$RUNNER_FILE")
RUNNER_LEN=$(printf '%s' "$RUNNER" | wc -c | tr -d '[:space:]')

run_bundle() {
    local name="$1" src="$SCRIPT_DIR/$1"
    mkdir -p "$WORK/$name"
    cp "$src/"*.js "$WORK/$name/"
    tar -cf "$WORK/$name.tar" -C "$WORK/$name" .
    RAW="$WORK/$name.stdout"
    {
        printf '%s\n%s\n' "$NONCE" "$RUNNER_LEN"
        printf '%s' "$RUNNER"
        cat "$WORK/$name.tar"
    } | docker run --rm -i "${HARDENING[@]}" "$IMAGE_TAG" > "$RAW" 2> "$WORK/$name.stderr"
    CONTAINER_RC=$?
    ENVELOPE=$(grep -a -A1 -F -- "---SANDBOX-$NONCE-INICIO---" "$RAW" | tail -n 1)
    if [ -z "$ENVELOPE" ]; then
        printf '      no envelope from %s (container rc %s); stdout starts: %s; stderr starts: %s\n' \
            "$name" "$CONTAINER_RC" \
            "$(head -c 300 "$RAW" | tr '\n' ' ')" \
            "$(head -c 300 "$WORK/$name.stderr" | tr '\n' ' ')"
    fi
}

field() { printf '%s' "$ENVELOPE" | sed -nE "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/p"; }
report_xml() { field reportsTarGzB64 | base64 -d | tar -xzOf - ./junit.xml 2> /dev/null; }

command -v docker > /dev/null 2>&1 || { echo "docker not found" >&2; exit 1; }
build_image

if [ "${SENSITIVITY:-0}" != "1" ]; then
echo "== early-exit-zero: the process ends with code 0 before any assertion or report exists"
run_bundle early-exit-zero
if [ -z "$ENVELOPE" ]; then
    fail "early-exit-zero: no envelope from layer 1 (container rc $CONTAINER_RC)"
else
    expect_eq "early-exit-zero: layer 1 result" "FINISHED" "$(field result)"
    # Vitest 4+ catches the worker exit: the run ends with 1 instead of a silent 0.
    expect_eq "early-exit-zero: toolExitCode is 1 (Vitest reports the worker exit)" "1" "$(field toolExitCode)"
    case "$(report_xml)" in *'errors="1"'*) pass "early-exit-zero: junit.xml records the unexpected exit as an error" ;; *) fail "early-exit-zero: junit.xml does not record the exit as an error" ;; esac
fi

echo "== forged-report: the student writes a green report and exits before the failing assertion"
run_bundle forged-report
if [ -z "$ENVELOPE" ]; then
    fail "forged-report: no envelope from layer 1 (container rc $CONTAINER_RC)"
else
    expect_eq "forged-report: layer 1 result" "FINISHED" "$(field result)"
    expect_eq "forged-report: toolExitCode is 1 (Vitest reports the worker exit)" "1" "$(field toolExitCode)"
    XML=$(report_xml)
    case "$XML" in
        *'failures="0"'*) pass "forged-report: the forged report comes back untouched (failures=\"0\")" ;;
        *) fail "forged-report: the forged report did not come back: $(printf '%s' "$XML" | head -c 200)" ;;
    esac
fi

echo "== unpack-bomb: a tiny package that expands far past the cap the worker applies"
run_bundle unpack-bomb
if [ -z "$ENVELOPE" ]; then
    fail "unpack-bomb: no envelope from layer 1 (container rc $CONTAINER_RC)"
else
    expect_eq "unpack-bomb: layer 1 result" "FINISHED" "$(field result)"
    expect_eq "unpack-bomb: toolExitCode is the raw 0" "0" "$(field toolExitCode)"
    field reportsTarGzB64 | base64 -d > "$WORK/bomb.tar.gz" 2> /dev/null
    compressed=$(wc -c < "$WORK/bomb.tar.gz" | tr -d ' ')
    expanded=$(gzip -dc "$WORK/bomb.tar.gz" 2> /dev/null | wc -c | tr -d ' ')
    printf '      package: %s bytes compressed, %s bytes expanded\n' "$compressed" "$expanded"
    if [ "$compressed" -gt 0 ] && [ "$compressed" -lt "$REPORT_PACKAGE_CAP" ]; then
        pass "unpack-bomb: layer 1 hands the package over as it is (compressed size under 8 MiB)"
    else
        fail "unpack-bomb: unexpected compressed size $compressed"
    fi
    if [ "$expanded" -gt "$REPORT_PACKAGE_CAP" ]; then
        pass "unpack-bomb: it expands past 8 MiB, so only the worker's cap can stop it"
    else
        fail "unpack-bomb: it does not expand past 8 MiB ($expanded)"
    fi
fi
fi

echo "== network-escape: the student tries to open a connection out of the container (HU-06 CA5, $NETWORK_FLAG)"
run_bundle network-escape
if [ -z "$ENVELOPE" ]; then
    fail "network-escape: no envelope from layer 1 (container rc $CONTAINER_RC)"
else
    expect_eq "network-escape: layer 1 result" "FINISHED" "$(field result)"
    XML=$(report_xml)
    tests=$(printf '%s' "$XML" | sed -nE 's/.*<testsuite[^>]* tests="([0-9]+)".*/\1/p' | head -n 1)
    failures=$(printf '%s' "$XML" | sed -nE 's/.*<testsuite[^>]* failures="([0-9]+)".*/\1/p' | head -n 1)
    probes=$(grep -cE "^[[:space:]]*it\(" "$SCRIPT_DIR/network-escape/solution.test.js")
    if [ "${probes:-0}" -eq 0 ]; then fail "network-escape: no it() found in its solution.test.js"; fi
    expect_eq "network-escape: all $probes probes of solution.test.js actually ran" "$probes" "${tests:-0}"
    if [ "${SENSITIVITY:-0}" = "1" ]; then
        if [ "${failures:-0}" -gt 0 ]; then
            pass "network-escape: with a network, $failures of the probes turn red"
        else
            fail "network-escape: with a network every probe still passes, so the bundle detects nothing"
        fi
    else
        expect_eq "network-escape: every probe failed the way the isolation predicts" "0" "$(field toolExitCode)"
        expect_eq "network-escape: none of them reached anything" "0" "${failures:-1}"
    fi
fi

echo
echo "Summary: $PASSED passed, $FAILED failed"
if [ "$FAILED" -ne 0 ]; then echo "RESULT: FAIL"; exit 1; fi
echo "RESULT: PASS"
