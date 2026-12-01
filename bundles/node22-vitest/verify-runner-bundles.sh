#!/usr/bin/env bash
# Runs the functional and hostile bundles through the REAL layer 1 and layer 2 of the
# node22-vitest profile, verifying resource limits, clocks and the exit code mapping (mirror of
# bundles/java21-junit/verify-runner-bundles.sh).
#
# Usage: bundles/node22-vitest/verify-runner-bundles.sh
#   IMAGE_TAG             image to test (default: ms-sandbox-node22-vitest:runner-verify)
#   SKIP_BUILD=1          do not build; test the image named by IMAGE_TAG as it is
#   NPROC_LIMIT           RLIMIT_NPROC of the containers (default 128, as in production). The kernel counts it per uid
#                         across ALL containers of the host: on a shared Docker host that already runs other containers
#                         as uid 1000, raise it (e.g. 4096) or the supervisor fails to start (exec: resource temporarily
#                         unavailable). --pids-limit 128 keeps capping each container
#   DOCKER_BUILD_LOCK_DIR optional mutex directory for shared machines
#
# Tested bundles:
#   1. infinite-loop       -> CPU_LIMIT (exit code 44, 10 s of CPU)
#   2. memory-leak         -> OUT_OF_MEMORY (exit code 43, V8 heap exhausted in the Vitest worker)
#   3. sleep               -> WALL_LIMIT (exit code 45, 30 s wall clock)
#   4. passing             -> FINISHED (exit code 0, toolExitCode 0, JUnit XML report)
#   5. failing             -> FINISHED (exit code 0, toolExitCode 1, JUnit XML report)
#   6. syntax-error        -> FINISHED (exit code 0, toolExitCode != 0, empty reports)
#   7. uncooperative-sleep -> WALL_LIMIT (exit code 45, the process ignores SIGTERM, timeout -k escalates to SIGKILL)
#   8. native-oom          -> KILLED (exit code 31, cgroup OOM killer on memory outside the V8 heap)
#   9. network-escape      -> FINISHED (exit code 0, toolExitCode 0, 4 probes passed: there is no network)
#  10. early-exit-zero     -> FINISHED (exit code 0, toolExitCode 0, junit.xml of 0 bytes: process.reallyExit(0) before any report)
#  11. forged-report       -> FINISHED (exit code 0, toolExitCode 0, the forged green junit.xml comes back untouched, D22)
#  12. many-files          -> FINISHED (exit code 0, toolExitCode 0, 480 source files fit in the 20 s syntax check; generated at run time)
#  13. many-files-syntax-error -> FINISHED (exit code 0, toolExitCode 1, one broken file among 300 is still found; generated at run time)
#  14. stdout-flood        -> FINISHED (exit code 0, toolExitCode 0, truncated true, exactly 64 KiB)
#  15. disk-fill           -> FINISHED (exit code 0, toolExitCode 0, ENOSPC caught at 64 MiB tmpfs)
#  16. fork-bomb           -> FINISHED (exit code 0, toolExitCode 0, EAGAIN caught under pids-limit 128)
#  17. typescript-tool-config -> FINISHED (exit code 0, toolExitCode 0, vite/vitest configs reading process.env skip the tsc phase)
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-node22-vitest:runner-verify}"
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
    # Send context through stdin so no Windows host path breaks buildx. Only what the Dockerfile copies goes in.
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

# Read canonical runner script (ensuring LF line endings and exact byte length)
RUNNER_FILE="$SCRIPT_DIR/../../images/node22-vitest/runner.sh"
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
    cp "$src/"*.js "$WORK/$name/"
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

# report_xml: junit.xml from the reports package of the envelope
report_xml() { field reportsTarGzB64 | base64 -d | tar -xzOf - ./junit.xml 2> /dev/null; }

# check_envelope NAME: fails the case when the supervisor returned no envelope
check_envelope() {
    if [ -z "$ENVELOPE" ]; then
        fail "$1: no envelope from supervisor (container rc $CONTAINER_RC)"
        return 1
    fi
}

command -v docker > /dev/null 2>&1 || { echo "docker not found" >&2; exit 1; }
build_image

echo "=========================================================="
echo "Verifying Runner on node22-vitest (T-07-05..10)"
echo "=========================================================="

echo "== 1. infinite-loop: student CPU budget exhausted (10s CPU)"
run_bundle infinite-loop
if check_envelope infinite-loop; then
    expect_eq "infinite-loop: container exit code is 44" "44" "$CONTAINER_RC"
    expect_eq "infinite-loop: result is CPU_LIMIT" "CPU_LIMIT" "$(field result)"
fi

echo "== 2. memory-leak: V8 heap exhausted (exit 43)"
run_bundle memory-leak
if check_envelope memory-leak; then
    expect_eq "memory-leak: container exit code is 43" "43" "$CONTAINER_RC"
    expect_eq "memory-leak: result is OUT_OF_MEMORY" "OUT_OF_MEMORY" "$(field result)"
fi

echo "== 3. sleep: tests wall clock backup timeout (30s wall clock)"
run_bundle sleep
if check_envelope sleep; then
    expect_eq "sleep: container exit code is 45" "45" "$CONTAINER_RC"
    expect_eq "sleep: result is WALL_LIMIT" "WALL_LIMIT" "$(field result)"
fi

echo "== 4. passing: functional test suite passing"
run_bundle passing
if check_envelope passing; then
    expect_eq "passing: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "passing: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "passing: toolExitCode is 0" "0" "$(field toolExitCode)"
    XML=$(report_xml)
    case "$XML" in
        *'tests="3"'*'failures="0"'*) pass "passing: JUnit XML reports 3 tests and 0 failures" ;;
        *) fail "passing: JUnit XML missing or unexpected: $(printf '%s' "$XML" | head -c 200)" ;;
    esac
fi

echo "== 5. failing: functional test suite assertion failure"
run_bundle failing
if check_envelope failing; then
    expect_eq "failing: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "failing: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "failing: toolExitCode is 1 (failing tests)" "1" "$(field toolExitCode)"
    XML=$(report_xml)
    case "$XML" in
        *'tests="2"'*'failures="1"'*) pass "failing: JUnit XML reports 2 tests and 1 failure" ;;
        *) fail "failing: JUnit XML missing or unexpected: $(printf '%s' "$XML" | head -c 200)" ;;
    esac
fi

echo "== 6. syntax-error: syntax check failure"
run_bundle syntax-error
if check_envelope syntax-error; then
    expect_eq "syntax-error: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "syntax-error: result is FINISHED" "FINISHED" "$(field result)"
    TOOL_RC=$(field toolExitCode)
    if [ -n "$TOOL_RC" ] && [ "$TOOL_RC" != "0" ] && [ "$TOOL_RC" != "null" ]; then
        pass "syntax-error: toolExitCode indicates the syntax check failure ($TOOL_RC)"
    else
        fail "syntax-error: toolExitCode unexpected ($TOOL_RC)"
    fi
    expect_eq "syntax-error: report package is empty" "" "$(field reportsTarGzB64)"
fi

echo "== 7. uncooperative-sleep: process stopped by itself, killed by timeout -k"
run_bundle uncooperative-sleep
if check_envelope uncooperative-sleep; then
    expect_eq "uncooperative-sleep: container exit code is 45" "45" "$CONTAINER_RC"
    expect_eq "uncooperative-sleep: result is WALL_LIMIT" "WALL_LIMIT" "$(field result)"
fi

echo "== 8. native-oom: memory outside the V8 heap triggering the cgroup OOM killer (SIGKILL 137)"
run_bundle native-oom
if check_envelope native-oom; then
    expect_eq "native-oom: container exit code is 31 (KILLED)" "31" "$CONTAINER_RC"
    expect_eq "native-oom: result is KILLED" "KILLED" "$(field result)"
fi

echo "== 9. network-escape: no DNS, no route, only loopback"
run_bundle network-escape
if check_envelope network-escape; then
    expect_eq "network-escape: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "network-escape: toolExitCode is 0" "0" "$(field toolExitCode)"
    XML=$(report_xml)
    case "$XML" in
        *'tests="4"'*'failures="0"'*) pass "network-escape: JUnit XML reports 4 probes and 0 failures" ;;
        *) fail "network-escape: JUnit XML missing or unexpected: $(printf '%s' "$XML" | head -c 200)" ;;
    esac
fi

echo "== 10. early-exit-zero: the process ends with code 0 before any assertion or report exists"
run_bundle early-exit-zero
if check_envelope early-exit-zero; then
    expect_eq "early-exit-zero: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "early-exit-zero: result is FINISHED" "FINISHED" "$(field result)"
    # Vitest 4+ catches the worker exit: the run ends with 1 instead of a silent 0.
    expect_eq "early-exit-zero: toolExitCode is 1 (Vitest reports the worker exit)" "1" "$(field toolExitCode)"
    case "$(report_xml)" in
        *'errors="1"'*) pass "early-exit-zero: junit.xml records the unexpected exit as an error" ;;
        *) fail "early-exit-zero: junit.xml does not record the exit as an error: $(report_xml | head -c 200)" ;;
    esac
fi

echo "== 11. forged-report: the student writes a green report and exits before the failing assertion"
run_bundle forged-report
if check_envelope forged-report; then
    expect_eq "forged-report: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "forged-report: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "forged-report: toolExitCode is 1 (Vitest reports the worker exit)" "1" "$(field toolExitCode)"
    XML=$(report_xml)
    case "$XML" in
        *'failures="0"'*) pass "forged-report: the forged report comes back untouched (failures=\"0\")" ;;
        *) fail "forged-report: the forged report did not come back: $(printf '%s' "$XML" | head -c 200)" ;;
    esac
fi

# gen_many_files NAME COUNT: COUNT tiny valid modules plus one passing test, laid out in $WORK/NAME
gen_many_files() {
    local name="$1" count="$2" i
    mkdir -p "$WORK/$name"
    for i in $(seq 1 "$count"); do
        printf 'export const value%s = %s;
' "$i" "$i" > "$WORK/$name/lib-$i.js"
    done
    printf "import { expect, it } from 'vitest';
import { value1 } from './lib-1.js';

it('reads the first module', () => {
    expect(value1).toBe(1);
});
" > "$WORK/$name/solution.test.js"
}

echo "== 12. many-files: 480 source files must fit in the 20 s syntax check (the tar cap is 500 entries)"
gen_many_files many-files 479
run_prepared many-files
if check_envelope many-files; then
    expect_eq "many-files: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "many-files: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "many-files: toolExitCode is 0" "0" "$(field toolExitCode)"
fi

echo "== 13. many-files-syntax-error: one broken file among 300 is still found by the parallel check"
gen_many_files many-files-syntax-error 299
printf 'export const broken = ;
' > "$WORK/many-files-syntax-error/lib-150.js"
run_prepared many-files-syntax-error
if check_envelope many-files-syntax-error; then
    expect_eq "many-files-syntax-error: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "many-files-syntax-error: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "many-files-syntax-error: toolExitCode is 1" "1" "$(field toolExitCode)"
fi

echo "== 14. stdout-flood: 10 MiB to stdout and stderr end-to-end with real runner"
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

echo "== 15. disk-fill: fills /work tmpfs to 64 MiB limit and triggers ENOSPC"
run_bundle disk-fill
if check_envelope disk-fill; then
    expect_eq "disk-fill: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "disk-fill: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "disk-fill: toolExitCode is 0" "0" "$(field toolExitCode)"
fi

echo "== 16. fork-bomb: process creation blocked by pids-limit"
run_bundle fork-bomb
if check_envelope fork-bomb; then
    expect_eq "fork-bomb: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "fork-bomb: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "fork-bomb: toolExitCode is 0" "0" "$(field toolExitCode)"
fi

echo "== 17. typescript-tool-config: vite.config.ts / vitest.config.ts read process.env and are not type-checked"
mkdir -p "$WORK/typescript-tool-config"
cp -a "$SCRIPT_DIR/typescript-tool-config/." "$WORK/typescript-tool-config/"
run_prepared typescript-tool-config
if check_envelope typescript-tool-config; then
    expect_eq "typescript-tool-config: container exit code is 0" "0" "$CONTAINER_RC"
    expect_eq "typescript-tool-config: result is FINISHED" "FINISHED" "$(field result)"
    expect_eq "typescript-tool-config: toolExitCode is 0 (not 86 compilation failed)" "0" "$(field toolExitCode)"
fi

echo "=========================================================="
echo "Result: $PASSED passed, $FAILED failed"
echo "=========================================================="

if [ "$FAILED" -ne 0 ]; then
    exit 1
fi
