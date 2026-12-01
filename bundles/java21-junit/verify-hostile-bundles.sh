#!/usr/bin/env bash
# Runs the hostile bundles of HU-08 (early-exit-zero, forged-report, unpack-bomb) and of HU-06 (network-escape) through
# the REAL layer 1 of the java21-junit image. The HU-08 three check that the sandbox returns what they produce raw,
# without classifying it (T-08-07, D22); network-escape checks that the container cannot reach the network (T-06-12, CA5).
#
# Usage: bundles/java21-junit/verify-hostile-bundles.sh
#   IMAGE_TAG             image to test (default: it is built from images/java21-junit and removed at the end)
#   SKIP_BUILD=1          do not build; test the image named by IMAGE_TAG as it is
#   DOCKER_BUILD_LOCK_DIR optional mutex directory (mkdir/rmdir) around `docker build` for shared machines
#   SENSITIVITY=1         run only network-escape WITH a network and require it to turn red (see network-escape/README)
#
# What this covers, and what it does not: the containers run with a hand-written copy of the isolation and resource
# flags of the executor spec (04-ejecutor.md section 4.1: network, rootfs, caps, privileges, tmpfs, user, memory, CPUs,
# pids and the nofile/fsize ulimits), minus the per-profile cpu ulimit, which the runner applies per phase. It tests
# the IMAGE under those flags; it does not test that ContainerSpec emits them. That is the golden test of the executor,
# and running a bundle through the real ContainerSpec is the executor integration test (T-06-02).
# Everything goes in through stdin, in the layer 1 protocol of 04-ejecutor.md: nonce, runner length, runner, tar.
# This embedded runner script is a copy for verification only; no real runner exists in this repo yet, and it must be
# replaced by the actual one when it lands.
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_DIR="$SCRIPT_DIR/../../images/java21-junit"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-java21-junit:hostile-bundles}"
NONCE="fedcba9876543210fedcba9876543210"
REPORT_PACKAGE_CAP=$((8 * 1024 * 1024)) # Owned by ReportPackageLimits.DEFAULT in the worker module; keep it in sync.

# Git Bash on Windows rewrites arguments that start with "/". Turn that off.
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

# The network is the one flag the sensitivity run flips, so it is kept apart from the rest.
if [ "${SENSITIVITY:-0}" = "1" ]; then NETWORK_FLAG="--network bridge"; else NETWORK_FLAG="--network none"; fi
# No nproc ulimit on purpose: RLIMIT_NPROC counts the uid on the whole host (04-ejecutor.md D29).
# fsize is what keeps unpack-bomb honest: together with the two asserts of its case, a bomb above fsize (the
# write is cut, the tool exits non-zero) and one below the worker cap (nothing to reject) both turn red.
HARDENING=(--read-only $NETWORK_FLAG --cap-drop ALL --security-opt no-new-privileges --user 1000:1000
    --memory 512m --memory-swap 512m --cpus 2 --pids-limit 128
    --ulimit nofile=256:256 --ulimit fsize=33554432:33554432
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
    # The context goes through stdin so no host path reaches docker (portable to Git Bash on Windows).
    tar -cf - -C "$SCRIPT_DIR/../../images" --exclude=./tests . | docker build -q -t "$IMAGE_TAG" -f java21-junit/Dockerfile - > "$WORK/build.log" 2>&1
    local status=${PIPESTATUS[1]}
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then rmdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null || true; fi
    if [ "$status" -ne 0 ]; then cat "$WORK/build.log" >&2; exit 1; fi
    BUILT_BY_US=1
}

# Runner script of the java21-junit profile, loaded from the canonical images/java21-junit/runner.sh (T-07-05, T-08-01).
RUNNER_FILE="$SCRIPT_DIR/../../images/java21-junit/runner.sh"
if [ ! -f "$RUNNER_FILE" ]; then
    echo "ERROR: Missing runner.sh at $RUNNER_FILE" >&2
    exit 1
fi
RUNNER=$(tr -d '\r' < "$RUNNER_FILE")
RUNNER_LEN=$(printf '%s' "$RUNNER" | wc -c | tr -d '[:space:]')

# run_bundle NAME: send the bundle through layer 1; sets RAW (container stdout), ENVELOPE, CONTAINER_RC.
run_bundle() {
    local name="$1" src="$SCRIPT_DIR/$1"
    mkdir -p "$WORK/$name"
    cp "$src/Solution.java" "$src/SolutionTest.java" "$WORK/$name/"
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
        printf '      no envelope from %s (container rc %s); stdout starts: %s; stderr starts: %s
' "$name" "$CONTAINER_RC"             "$(head -c 300 "$RAW" | tr '
' ' ')" "$(head -c 300 "$WORK/$name.stderr" | tr '
' ' ')"
    fi
}

# field NAME: value of a top-level scalar field of the envelope.
field() { printf '%s' "$ENVELOPE" | sed -nE "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/p"; }

command -v docker > /dev/null 2>&1 || { echo "docker not found" >&2; exit 1; }
build_image

if [ "${SENSITIVITY:-0}" != "1" ]; then
echo "== early-exit-zero: the JVM ends with code 0 before any assertion or report exists"
run_bundle early-exit-zero
if [ -z "$ENVELOPE" ]; then
    fail "early-exit-zero: no envelope from layer 1 (container rc $CONTAINER_RC)"
else
    expect_eq "early-exit-zero: layer 1 result" "FINISHED" "$(field result)"
    expect_eq "early-exit-zero: toolExitCode is the raw 0" "0" "$(field toolExitCode)"
    expect_eq "early-exit-zero: the report package is empty (03-aislamiento.md: \"\" when the mailbox is empty)" "" "$(field reportsTarGzB64)"
fi

echo "== forged-report: the student writes a green report and halts before the failing assertion"
run_bundle forged-report
if [ -z "$ENVELOPE" ]; then
    fail "forged-report: no envelope from layer 1 (container rc $CONTAINER_RC)"
else
    expect_eq "forged-report: layer 1 result" "FINISHED" "$(field result)"
    expect_eq "forged-report: toolExitCode is the raw 0" "0" "$(field toolExitCode)"
    field reportsTarGzB64 | base64 -d > "$WORK/forged.tar.gz" 2> /dev/null
    tar -xzOf "$WORK/forged.tar.gz" ./TEST-junit-jupiter.xml > "$WORK/forged.xml" 2> /dev/null
    if grep -q 'failures="0"' "$WORK/forged.xml"; then pass "forged-report: the forged report comes back untouched (failures=\"0\")"; else fail "forged-report: the forged report did not come back"; fi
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
    field reportsTarGzB64 | base64 -d > "$WORK/network.tar.gz" 2> /dev/null
    tar -xzOf "$WORK/network.tar.gz" ./TEST-junit-jupiter.xml > "$WORK/network.xml" 2> /dev/null
    # Without this the case would pass with an empty report, which is what a bundle that never ran
    # looks like: exactly the failure mode the forged-report bundle exists to demonstrate.
    tests=$(sed -nE 's/.*<testsuite[^>]* tests="([0-9]+)".*/\1/p' "$WORK/network.xml" | head -n 1)
    failures=$(sed -nE 's/.*<testsuite[^>]* failures="([0-9]+)".*/\1/p' "$WORK/network.xml" | head -n 1)
    # The count comes from the bundle itself, so adding a probe cannot leave a stale number here.
    probes=$(grep -cE '^[[:space:]]*@Test' "$SCRIPT_DIR/network-escape/SolutionTest.java")
    if [ "${probes:-0}" -eq 0 ]; then fail "network-escape: no @Test found in its SolutionTest.java"; fi
    expect_eq "network-escape: all $probes probes of SolutionTest.java actually ran" "$probes" "${tests:-0}"
    if [ "${SENSITIVITY:-0}" = "1" ]; then
        # With a network the bundle must turn red: a green here would mean the probes cannot tell
        # an isolated container from one that is not, and then the normal green proves nothing.
        if [ "${failures:-0}" -gt 0 ]; then
            pass "network-escape: with a network, $failures of the probes turn red"
        else
            fail "network-escape: with a network every probe still passes, so the bundle detects nothing"
        fi
    else
        # Each probe asserts the exact failure, so green is evidence of the shape 03-aislamiento.md
        # section 1 describes: only loopback, no resolver, no route.
        expect_eq "network-escape: every probe failed the way the isolation predicts" "0" "$(field toolExitCode)"
        expect_eq "network-escape: none of them reached anything" "0" "${failures:-1}"
    fi
fi

echo
echo "Summary: $PASSED passed, $FAILED failed"
if [ "$FAILED" -ne 0 ]; then echo "RESULT: FAIL"; exit 1; fi
echo "RESULT: PASS"
