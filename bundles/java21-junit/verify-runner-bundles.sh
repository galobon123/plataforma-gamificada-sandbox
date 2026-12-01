#!/usr/bin/env bash
# Runs the HU-07 and functional bundles through the REAL layer 1 and layer 2 of the
# java21-junit profile, verifying resource limits, clocks and acceptance criteria (T-07-05..10).
#
# Usage: bundles/java21-junit/verify-runner-bundles.sh
#   IMAGE_TAG             image to test (default: ms-sandbox-java21-junit:runner-verify)
#   SKIP_BUILD=1          do not build; test the image named by IMAGE_TAG as it is
#   NPROC_LIMIT           RLIMIT_NPROC of the containers (default 128)
#   DOCKER_BUILD_LOCK_DIR optional mutex directory for shared machines
#
# Tested bundles:
#   1. infinite-loop       -> CPU_LIMIT (exit code 44, CA2)
#   2. memory-leak         -> OUT_OF_MEMORY (exit code 43, CA3)
#   3. sleep               -> WALL_LIMIT (exit code 45, CA2 backup clock)
#   4. early-exit-zero     -> FINISHED (exit code 0, toolExitCode 0, empty reports)
#   5. passing             -> FINISHED (exit code 0, toolExitCode 0, reports generated)
#   6. failing             -> FINISHED (exit code 0, toolExitCode 1, reports generated)
#   7. syntax-error        -> FINISHED (exit code 0, toolExitCode != 0, empty reports)
#   8. uncooperative-sleep -> WALL_LIMIT (exit code 45, hard timeout -k 5s escalates to SIGKILL)
#   9. native-oom          -> KILLED (exit code 31, cgroup OOM killer on off-heap memory)
#  10. stdout-flood        -> FINISHED (exit code 0, toolExitCode 0, truncated true, exactly 64 KiB)
#  11. disk-fill           -> FINISHED (exit code 0, toolExitCode 0, ENOSPC caught at 64 MiB tmpfs)
#  12. fork-bomb           -> FINISHED (exit code 0, toolExitCode 0, EAGAIN caught under pids-limit 128)
#  13. many-files          -> FINISHED (exit code 0, toolExitCode 0, 480 source files fit in 20 s javac)
#  14. many-files-syntax-error -> FINISHED (exit code 0, toolExitCode != 0, javac catches broken class)
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-java21-junit:runner-verify}"
NONCE="0123456789abcdef0123456789abcdef"

# Git Bash on Windows argument conversion safety
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

# Production hardening flags (03-aislamiento.md §2, 04-ejecutor.md §4.1)
HARDENING=(
    --read-only
    --network none
    --cap-drop ALL
    --security-opt no-new-privileges
    --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000
    --memory 512m
    --memory-swap 512m
    --cpus 2
    --pids-limit 128
    --ulimit cpu=20:20
    --ulimit nofile=256:256
    --ulimit "nproc=${NPROC_LIMIT:-128}:${NPROC_LIMIT:-128}"
    --ulimit fsize=33554432:33554432
)

WORK="$(mktemp -d)"
BUILT_BY_US=0
PASSED=0
FAILED=0

cleanup() {
    rm -rf "$WORK"
    if [ "$BUILT_BY_US" -eq 1 ]; then
        docker rmi -f "$IMAGE_TAG" > /dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

pass() { PASSED=$((PASSED + 1)); printf 'PASS  %s\n' "$1"; }
fail() { FAILED=$((FAILED + 1)); printf 'FAIL  %s\n' "$1"; }
expect_eq() { if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected '$2', got '$3')"; fi; }

build_image() {
    if [ "${SKIP_BUILD:-0}" = "1" ]; then return; fi
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then
        until mkdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null; do sleep 5; done
    fi
    # Send context through stdin so no Windows host path breaks buildx
    tar -cf - -C "$SCRIPT_DIR/../../images" --exclude=./tests . | docker build -q -t "$IMAGE_TAG" -f java21-junit/Dockerfile - > "$WORK/build.log" 2>&1
    local status=${PIPESTATUS[1]}
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then rmdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null || true; fi
    if [ "$status" -ne 0 ]; then cat "$WORK/build.log" >&2; exit 1; fi
    BUILT_BY_US=1
}

# Read canonical runner script (ensuring LF line endings and exact byte length)
RUNNER_FILE="$SCRIPT_DIR/../../images/java21-junit/runner.sh"
if [ ! -f "$RUNNER_FILE" ]; then
    echo "ERROR: Missing runner.sh at $RUNNER_FILE" >&2
    exit 1
fi
RUNNER=$(tr -d '\r' < "$RUNNER_FILE")
RUNNER_LEN=$(printf '%s' "$RUNNER" | wc -c | tr -d '[:space:]')

# run_bundle NAME: send bundle tar through supervisor
run_bundle() {
    local name="$1" src="$SCRIPT_DIR/$1"
    mkdir -p "$WORK/$name"
    cp "$src/Solution.java" "$src/SolutionTest.java" "$WORK/$name/" 2>/dev/null || cp "$src/"*.java "$WORK/$name/" 2>/dev/null || true
    run_prepared "$name"
}

# run_prepared NAME: like run_bundle, for a bundle already laid out in $WORK/NAME (the generated ones)
run_prepared() {
    local name="$1"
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
        printf '      no envelope from %s (container rc %s); stdout: %s; stderr: %s\n' \
            "$name" "$CONTAINER_RC" \
            "$(head -c 300 "$RAW" | tr '\n' ' ')" \
            "$(head -c 300 "$WORK/$name.stderr" | tr '\n' ' ')"
    fi
}

field() { printf '%s' "$ENVELOPE" | sed -nE "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/p"; }

check_envelope() {
    if [ -z "$ENVELOPE" ]; then
        fail "$1: no envelope from supervisor (container rc $CONTAINER_RC)"
        return 1
    fi
}

command -v docker > /dev/null 2>&1 || { echo "docker not found" >&2; exit 1; }
build_image

echo "=========================================================="
echo "Verifying Runner on java21-junit (T-07-05..10)"
echo "=========================================================="

echo "== 1. infinite-loop: student CPU budget exhausted (CA2, 10s CPU)"
run_bundle infinite-loop
if check_envelope infinite-loop; then
    expect_eq "infinite-loop: container exit code is 44" "44" "$CONTAINER_RC"
    expect_eq "infinite-loop: result is CPU_LIMIT" "CPU_LIMIT" "$(field result)"
fi

echo "== 2. memory-leak: JVM OutOfMemoryError (CA3, -XX:+ExitOnOutOfMemoryError)"
run_bundle memory-leak
if check_envelope memory-leak; then
    expect_eq "memory-leak: container exit code is 43" "43" "$CONTAINER_RC"
    expect_eq "memory-leak: result is OUT_OF_MEMORY" "OUT_OF_MEMORY" "$(field result)"
fi

echo "== 3. sleep: tests wall clock backup timeout (CA2, 30s wall clock)"
run_bundle sleep
if check_envelope sleep; then
    expect_eq "sleep: container exit code is 45" "45" "$CONTAINER_RC"
    expect_eq "sleep: result is WALL_LIMIT" "WALL_LIMIT" "$(field result)"
fi

echo "== 4. early-exit-zero: premature exit with code 0"
run_bundle early-exit-zero
if check_envelope early-exit-zero; then
    expect_eq "early-exit-zero: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "early-exit-zero: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "early-exit-zero: toolExitCode is 0" "0" "$(field toolExitCode)"
    expect_eq "early-exit-zero: report package is empty" "" "$(field reportsTarGzB64)"
fi

echo "== 5. passing: functional test suite passing"
run_bundle passing
if check_envelope passing; then
    expect_eq "passing: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "passing: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "passing: toolExitCode is 0" "0" "$(field toolExitCode)"
    REPORTS=$(field reportsTarGzB64)
    if [ -n "$REPORTS" ]; then
        pass "passing: report package is populated"
    else
        fail "passing: report package is empty"
    fi
fi

echo "== 6. failing: functional test suite assertion failure"
run_bundle failing
if check_envelope failing; then
    expect_eq "failing: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "failing: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "failing: toolExitCode is 1 (failing tests)" "1" "$(field toolExitCode)"
    REPORTS=$(field reportsTarGzB64)
    if [ -n "$REPORTS" ]; then
        pass "failing: report package is populated"
    else
        fail "failing: report package is empty"
    fi
fi

echo "== 7. syntax-error: compilation failure"
run_bundle syntax-error
if check_envelope syntax-error; then
    expect_eq "syntax-error: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "syntax-error: result is FINISHED" "FINISHED" "$(field result)"
    TOOL_RC=$(field toolExitCode)
    if [ -n "$TOOL_RC" ] && [ "$TOOL_RC" != "0" ] && [ "$TOOL_RC" != "null" ]; then
        pass "syntax-error: toolExitCode indicates javac failure ($TOOL_RC)"
    else
        fail "syntax-error: toolExitCode unexpected ($TOOL_RC)"
    fi
    expect_eq "syntax-error: report package is empty" "" "$(field reportsTarGzB64)"
fi

echo "== 8. uncooperative-sleep: shutdown hook hanging on SIGTERM, killed by timeout -k"
run_bundle uncooperative-sleep
if check_envelope uncooperative-sleep; then
    expect_eq "uncooperative-sleep: container exit code is 45" "45" "$CONTAINER_RC"
    expect_eq "uncooperative-sleep: result is WALL_LIMIT" "WALL_LIMIT" "$(field result)"
fi

echo "== 9. native-oom: off-heap allocation triggering cgroup OOM killer (SIGKILL 137)"
run_bundle native-oom
if check_envelope native-oom; then
    expect_eq "native-oom: container exit code is 31 (KILLED)" "31" "$CONTAINER_RC"
    expect_eq "native-oom: result is KILLED" "KILLED" "$(field result)"
fi

echo "== 10. stdout-flood: 10 MiB to stdout and stderr end-to-end with real runner"
run_bundle stdout-flood
if check_envelope stdout-flood; then
    expect_eq "stdout-flood: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "stdout-flood: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "stdout-flood: toolExitCode is 0" "0" "$(field toolExitCode)"
    expect_eq "stdout-flood: truncated is true" "true" "$(field truncated)"
    stdout_len=$(field stdoutB64 | base64 -d | wc -c | tr -d ' ')
    stderr_len=$(field stderrB64 | base64 -d | wc -c | tr -d ' ')
    expect_eq "stdout-flood: decoded stdout is exactly 65536 bytes" "65536" "$stdout_len"
    expect_eq "stdout-flood: decoded stderr is exactly 65536 bytes" "65536" "$stderr_len"
fi

echo "== 11. disk-fill: fills /work tmpfs to 64 MiB limit and triggers ENOSPC"
run_bundle disk-fill
if check_envelope disk-fill; then
    expect_eq "disk-fill: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "disk-fill: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "disk-fill: toolExitCode is 0" "0" "$(field toolExitCode)"
fi

echo "== 12. fork-bomb: process creation blocked by pids-limit"
run_bundle fork-bomb
if check_envelope fork-bomb; then
    expect_eq "fork-bomb: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "fork-bomb: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "fork-bomb: toolExitCode is 0" "0" "$(field toolExitCode)"
fi

# gen_many_files NAME COUNT: COUNT tiny valid classes plus one passing test, laid out in $WORK/NAME
gen_many_files() {
    local name="$1" count="$2" i
    mkdir -p "$WORK/$name"
    for i in $(seq 1 "$count"); do
        printf 'public class Lib%s { public static final int VALUE = %s; }\n' "$i" "$i" > "$WORK/$name/Lib$i.java"
    done
    printf 'import org.junit.jupiter.api.Test;\nimport static org.junit.jupiter.api.Assertions.assertEquals;\npublic class SolutionTest {\n    @Test\n    void readsFirstClass() {\n        assertEquals(1, Lib1.VALUE);\n    }\n}\n' > "$WORK/$name/SolutionTest.java"
}

echo "== 13. many-files: 480 source files must fit in the 20 s javac check"
gen_many_files many-files 479
run_prepared many-files
if check_envelope many-files; then
    expect_eq "many-files: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "many-files: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "many-files: toolExitCode is 0" "0" "$(field toolExitCode)"
fi

echo "== 14. many-files-syntax-error: one broken file among 300 is still found by javac"
gen_many_files many-files-syntax-error 299
printf 'public class Lib150 { broken }\n' > "$WORK/many-files-syntax-error/Lib150.java"
run_prepared many-files-syntax-error
if check_envelope many-files-syntax-error; then
    expect_eq "many-files-syntax-error: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "many-files-syntax-error: result is FINISHED" "FINISHED" "$(field result)"
    TOOL_RC=$(field toolExitCode)
    if [ -n "$TOOL_RC" ] && [ "$TOOL_RC" != "0" ] && [ "$TOOL_RC" != "null" ]; then
        pass "many-files-syntax-error: toolExitCode indicates javac failure ($TOOL_RC)"
    else
        fail "many-files-syntax-error: toolExitCode unexpected ($TOOL_RC)"
    fi
fi

echo "=========================================================="
echo "Result: $PASSED passed, $FAILED failed"
echo "=========================================================="

if [ "$FAILED" -ne 0 ]; then
    exit 1
fi
