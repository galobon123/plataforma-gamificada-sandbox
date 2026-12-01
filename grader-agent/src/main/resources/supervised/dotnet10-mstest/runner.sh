#!/usr/bin/env bash
set -uo pipefail
cd "$SANDBOX_IN" || exit 70
mkdir -p "$SANDBOX_TMP/dotnet" || exit 70
export HOME="$SANDBOX_TMP" DOTNET_CLI_HOME="$SANDBOX_TMP" TMPDIR="$SANDBOX_TMP"
export DOTNET_CLI_UI_LANGUAGE=en-US DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
export MSBUILDDISABLENODEREUSE=1 NUGET_PACKAGES="$SANDBOX_LIBS/nuget"
export NUGET_HTTP_CACHE_PATH="$SANDBOX_TMP/http-cache"
# Only the agent supplies the total budget; all phases share its monotonic deadline.
budget=${SANDBOX_DOTNET_SECONDS:-}
[[ "$budget" =~ ^[0-9]+$ ]] && (( budget >= 1 && budget <= 50 )) || exit 70
deadline=$((SECONDS + budget))
cp "$SANDBOX_LIBS/global.json" global.json || exit 70
mkdir -p src/Exercise || exit 70
cp "$SANDBOX_LIBS/Exercise.csproj" src/Exercise/Exercise.csproj || exit 70
cp "$SANDBOX_LIBS/Exercise.packages.lock.json" src/Exercise/packages.lock.json || exit 70
project=tests/hidden/HiddenTests.csproj

phase() {
    local name=$1 timeout_code=$2 start remaining rc
    shift 2
    remaining=$((deadline - SECONDS))
    (( remaining > 0 )) || exit "$timeout_code"
    start=$(date +%s%3N)
    timeout --kill-after=1s "${remaining}s" "$@" > "$SANDBOX_TMP/$name.log" 2>&1
    rc=$?
    printf 'dotnet phase=%s elapsed_ms=%s exit_code=%s\n' "$name" "$(( $(date +%s%3N) - start ))" "$rc"
    cat "$SANDBOX_TMP/$name.log"
    case "$rc" in
        124) exit "$timeout_code" ;;
        137)
            if (( SECONDS >= deadline )); then exit "$timeout_code"; fi
            exit 43 ;;
        152) exit 44 ;;
    esac
    return "$rc"
}

project_failure() {
    # Ordinary build rejection is a compilation failure; tool crashes fail closed.
    if (( $1 == 1 )); then
        printf '81\n' > "$SANDBOX_STATUS/tool-exit-code"
        exit 0
    fi
    exit 70
}

# Memory pressure in the container kills a child of the build (csc), not dotnet itself: MSBuild then reports MSB6006
# "exited with code 137" and `dotnet build` returns 1, which is not a student compile error. The cgroup oom_kill counter
# rising during the build and the MSB6006 line in the build log are two signals of the same event; either one is enough,
# because the counter can stay flat while csc is killed.
oom_events_file=/sys/fs/cgroup/memory.events
oom_kills() {
    local count
    count=$(sed -n 's/^oom_kill //p' "$oom_events_file" 2> /dev/null)
    [[ "$count" =~ ^[0-9]+$ ]] && printf '%s' "$count"
    return 0
}
# $1 = phase name, $2 = oom_kill count before the phase (empty when the counter is unreadable).
build_ran_out_of_memory() {
    local after
    after=$(oom_kills)
    if [[ -n "$2" && -n "$after" ]] && (( after > $2 )); then
        return 0
    fi
    grep -Eq 'MSB6006.*exited with code 137' "$SANDBOX_TMP/$1.log" 2> /dev/null
}

phase restore 42 dotnet restore "$project" --locked-mode --configfile "$SANDBOX_LIBS/NuGet.Config" \
    -p:NuGetAudit=false -p:UseSharedCompilation=false
restore_rc=$?
# Restore uses only image-owned project/lock and instructor tests; failure is not a student build error.
(( restore_rc == 0 )) || exit 70
oom_before=$(oom_kills)
phase build 42 dotnet build "$project" --no-restore --disable-build-servers \
    -maxcpucount:1 -p:BuildInParallel=false -p:UseSharedCompilation=false \
    -p:RunAnalyzers=false -p:EnableNETAnalyzers=false
build_rc=$?
if (( build_rc == 1 )) && build_ran_out_of_memory build "$oom_before"; then exit 43; fi
(( build_rc == 0 )) || project_failure "$build_rc"
phase test 45 dotnet test "$project" --no-build --no-restore --disable-build-servers \
    --logger 'trx;LogFileName=results.trx' --results-directory "$SANDBOX_REPORTS"
test_rc=$?
printf '%s\n' "$test_rc" > "$SANDBOX_STATUS/tool-exit-code"
# The agent requires a complete TRX with tests; exit 0 alone cannot approve a submission.
[ -s "$SANDBOX_REPORTS/results.trx" ] || exit 70
exit 0
