#!/usr/bin/env bash
#
# oom-verdict.sh — A build that dies of memory pressure is OUT_OF_MEMORY (exit 43), never "does not compile" (81).
#
# Runs the supervised scripts (runner.sh and runner-web.sh) against a fake `dotnet` on PATH, so no Docker, image or
# .NET SDK is needed. The fake simulates the three build outcomes: a genuine compile error, `csc` killed by the kernel
# (MSB6006 "exited with code 137" and `dotnet build` returning 1, with or without the cgroup oom_kill counter moving).
# Requirements: Bash, coreutils (timeout, sed, grep).
#
# Exit code: 0 when every check passes, 1 otherwise.

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RES_DIR="$(cd "$SCRIPT_DIR/../../../grader-agent/src/main/resources/supervised/dotnet10-mstest" && pwd)"
WORK="$(mktemp -d)"
PASSED=0
FAILED=0
trap 'rm -rf "$WORK"' EXIT

mkdir -p "$WORK/bin"
cat > "$WORK/bin/dotnet" <<'FAKE'
#!/usr/bin/env bash
# Fake dotnet: restore and test succeed; `build` follows $FAKE_BUILD.
case "$1" in
    build)
        case "${FAKE_BUILD:-ok}" in
            compile-error)
                echo "Program.cs(3,1): error CS1002: ; expected [Exercise.csproj]"; exit 1 ;;
            csc-killed-log)
                echo "error MSB6006: \"csc.dll\" exited with code 137."; exit 1 ;;
            csc-killed-counter)
                echo "oom_kill 1" > "$FAKE_EVENTS"
                echo "error MSB6006: \"csc.dll\" exited with code 137."; exit 1 ;;
            counter-moved-no-log)
                echo "oom_kill 1" > "$FAKE_EVENTS"; echo "Build FAILED."; exit 1 ;;
            log-but-counter-flat)
                echo "error MSB6006: \"csc.dll\" exited with code 137."; exit 1 ;;
        esac
        exit 0 ;;
    test)
        while [[ $# -gt 0 ]]; do
            [[ "$1" == --results-directory ]] && { mkdir -p "$2"; echo "<TestRun/>" > "$2/results.trx"; }
            shift
        done
        exit 0 ;;
esac
exit 0
FAKE
chmod +x "$WORK/bin/dotnet"

# run_script <runner> <fake-mode> <events-file-content or "-" for no counter file> -> sets RC and VERDICT
run_script() {
    local runner=$1 mode=$2 events=$3 d
    d="$(mktemp -d -p "$WORK")"
    mkdir -p "$d/in/tests/hidden" "$d/tmp" "$d/libs" "$d/status" "$d/reports"
    : > "$d/libs/global.json"; : > "$d/libs/NuGet.Config"; : > "$d/libs/Exercise.csproj"
    : > "$d/libs/Exercise.packages.lock.json"; : > "$d/libs/WebExercise.csproj"
    : > "$d/libs/WebExercise.packages.lock.json"
    if [[ "$events" == "-" ]]; then
        events_file="$d/missing/memory.events"
    else
        printf '%s\n' "$events" > "$d/events"
        events_file="$d/events"
    fi
    sed "s|/sys/fs/cgroup/memory.events|$events_file|" "$RES_DIR/$runner" > "$d/runner.sh"
    PATH="$WORK/bin:$PATH" FAKE_BUILD="$mode" FAKE_EVENTS="$events_file" SANDBOX_IN="$d/in" SANDBOX_TMP="$d/tmp" SANDBOX_LIBS="$d/libs" \
        SANDBOX_STATUS="$d/status" SANDBOX_REPORTS="$d/reports" SANDBOX_DOTNET_SECONDS=20 \
        bash "$d/runner.sh" > "$d/out" 2>&1
    RC=$?
    VERDICT=$(cat "$d/status/tool-exit-code" 2> /dev/null || echo none)
}

check() { # check <label> <expected-rc> <expected-verdict>
    if [[ "$RC" == "$2" && "$VERDICT" == "$3" ]]; then
        PASSED=$((PASSED + 1)); echo "ok   - $1"
    else
        FAILED=$((FAILED + 1)); echo "FAIL - $1 (exit=$RC verdict=$VERDICT, wanted exit=$2 verdict=$3)"
    fi
}

for runner in runner-web.sh runner.sh; do
    run_script "$runner" compile-error "oom_kill 0"; check "$runner: genuine compile error is 81" 0 81
    run_script "$runner" compile-error -;            check "$runner: compile error without a counter is 81" 0 81
    run_script "$runner" csc-killed-counter "oom_kill 0"; check "$runner: csc OOM-killed (counter) is 43" 43 none
    run_script "$runner" csc-killed-log -;           check "$runner: csc OOM-killed (log fallback) is 43" 43 none
    run_script "$runner" counter-moved-no-log "oom_kill 0"; check "$runner: counter moved without log is 43" 43 none
    run_script "$runner" log-but-counter-flat "oom_kill 0"; check "$runner: flat counter does not hide a 137 in the log (43)" 43 none
    run_script "$runner" compile-error "oom_kill 0"; check "$runner: flat counter and no 137 in the log is 81" 0 81
done

echo "passed=$PASSED failed=$FAILED"
[[ "$FAILED" -eq 0 ]]
