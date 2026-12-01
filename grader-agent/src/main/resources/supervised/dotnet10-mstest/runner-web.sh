#!/usr/bin/env bash
# Web service grading (runner kind dotnet_web). One container, no network: the service is started here, probed over
# loopback and tested by the hidden HTTP tests. See docs/app_doc/web-service-grading.md.
set -uo pipefail
cd "$SANDBOX_IN" || exit 70
mkdir -p "$SANDBOX_TMP/dotnet" || exit 70
export HOME="$SANDBOX_TMP" DOTNET_CLI_HOME="$SANDBOX_TMP" TMPDIR="$SANDBOX_TMP"
export DOTNET_CLI_UI_LANGUAGE=en-US DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
export MSBUILDDISABLENODEREUSE=1 NUGET_PACKAGES="$SANDBOX_LIBS/nuget"
export NUGET_HTTP_CACHE_PATH="$SANDBOX_TMP/http-cache"
# Only the agent supplies the total budget; every phase, the startup wait and the tests share its monotonic deadline.
budget=${SANDBOX_DOTNET_SECONDS:-}
[[ "$budget" =~ ^[0-9]+$ ]] && (( budget >= 1 && budget <= 50 )) || exit 70
deadline=$((SECONDS + budget))

host=127.0.0.1
port=${SANDBOX_WEB_PORT:-8080}
health_path=${SANDBOX_WEB_HEALTH_PATH:-/health}
ready_max=30       # longest startup wait, seconds
tests_reserve=8    # seconds always left for the tests once the service is ready
log_tail_bytes=4096
log_max_bytes=1048576   # the service log keeps its first 1 MiB; the rest is read and dropped
service_dir="$SANDBOX_TMP/service"
service_log="$SANDBOX_TMP/service.log"
service_pid=""
project=tests/hidden/HiddenTests.csproj
service_project=src/Exercise/Exercise.csproj

# The work folder is mounted noexec, so a native library copied next to the service cannot be mapped. The one from the
# read-only offline cache (SQLite for EF Core) can, and the dynamic loader finds it through this directory.
native_dir=$(printf '%s\n' "$SANDBOX_LIBS"/nuget/sqlitepclraw.lib.e_sqlite3/*/runtimes/linux-x64/native | head -n 1)

# Stops the service and its children; it is the EXIT trap, so it runs on every path out of this script.
stop_service() {
    local pid=$service_pid tries=0
    service_pid=""
    [[ -n "$pid" ]] || return 0
    kill -TERM -- "-$pid" 2> /dev/null || kill -TERM "$pid" 2> /dev/null
    while kill -0 "$pid" 2> /dev/null && (( tries < 30 )); do
        sleep 0.1
        tries=$((tries + 1))
    done
    kill -KILL -- "-$pid" 2> /dev/null || kill -KILL "$pid" 2> /dev/null
    wait "$pid" 2> /dev/null
    return 0
}

# Copies stdin to the service log up to the cap, then keeps draining so the service never blocks or dies on a full pipe.
bounded_log() {
    head -c "$log_max_bytes" > "$service_log"
    cat > /dev/null
}

# Bounded tail of what the service printed, for the professor's evidence.
show_service_log() {
    [[ -s "$service_log" ]] || return 0
    printf 'service log bytes=%s (last %s shown)\n' "$(stat -c %s "$service_log")" "$log_tail_bytes"
    tail -c "$log_tail_bytes" "$service_log"
    printf '\n'
}

finish() {
    stop_service
    show_service_log
}
trap finish EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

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

# Records a trusted verdict for the agent and ends the script normally.
verdict() {
    printf '%s\n' "$1" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
}

# The service project file and its lock come from the image, never from the student: no custom MSBuild, and the only
# package is the pinned EF Core SQLite set that the offline cache already holds.
write_service_project() {
    mkdir -p src/Exercise || exit 70
    cp "$SANDBOX_LIBS/WebExercise.csproj" "$service_project" || exit 70
    cp "$SANDBOX_LIBS/WebExercise.packages.lock.json" src/Exercise/packages.lock.json || exit 70
}

# True when the service answers 200 on the health path. Plain bash TCP: the image has no HTTP client tool.
probe() {
    (
        exec 3<> "/dev/tcp/$host/$port" || exit 1
        printf 'GET %s HTTP/1.0\r\nHost: %s\r\nConnection: close\r\n\r\n' "$health_path" "$host" >&3
        IFS= read -r -t 2 status_line <&3 || exit 1
        [[ "$status_line" == "HTTP/"*" 200"* ]]
    ) 2> /dev/null
}

start_service() {
    local lifetime=$((deadline - SECONDS + 2))
    mkdir -p "$service_dir" || exit 70
    : > "$service_log"
    # Job control gives the service its own process group; the trap kills the whole group. timeout also bounds its
    # life by the job deadline, so it ends even if this script is killed.
    set -m
    (
        cd "$service_dir" || exit 70
        exec env -u SANDBOX_STATUS -u SANDBOX_REPORTS -u SANDBOX_IN ASPNETCORE_ENVIRONMENT=Production \
            DOTNET_ENVIRONMENT=Production ASPNETCORE_URLS="http://$host:$port" \
            LD_LIBRARY_PATH="$native_dir" \
            timeout --kill-after=2s "${lifetime}s" dotnet Exercise.dll --urls "http://$host:$port"
    ) > >(bounded_log) 2>&1 &
    service_pid=$!
    set +m
}

# Waits for readiness inside the shared deadline. Ends the script with the trusted verdict when it never comes.
wait_until_ready() {
    local window=$((deadline - SECONDS - tests_reserve)) limit
    (( window > ready_max )) && window=$ready_max
    (( window > 0 )) || exit 42
    limit=$((SECONDS + window))
    while :; do
        if ! kill -0 "$service_pid" 2> /dev/null; then
            wait "$service_pid" 2> /dev/null
            printf 'service exited before it was ready (exit_code=%s)\n' "$?"
            service_pid=""
            verdict 83
        fi
        probe && return 0
        if (( SECONDS >= limit )); then
            printf 'service not ready after %s seconds\n' "$window"
            verdict 82
        fi
        sleep 0.2
    done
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
# Restore uses only the instructor project and its lock; failure is not a student build error.
(( $? == 0 )) || exit 70
cp "$SANDBOX_LIBS/global.json" global.json || exit 70
write_service_project
phase restore-service 42 dotnet restore "$service_project" --locked-mode --configfile "$SANDBOX_LIBS/NuGet.Config" \
    -p:NuGetAudit=false -p:UseSharedCompilation=false
(( $? == 0 )) || exit 70
oom_before=$(oom_kills)
phase build-service 42 dotnet build "$service_project" --no-restore --disable-build-servers \
    -maxcpucount:1 -p:BuildInParallel=false -p:UseSharedCompilation=false \
    -p:RunAnalyzers=false -p:EnableNETAnalyzers=false -o "$service_dir"
build_rc=$?
if (( build_rc == 1 )); then
    if build_ran_out_of_memory build-service "$oom_before"; then exit 43; fi
    verdict 81
fi
(( build_rc == 0 )) || exit 70
phase build 42 dotnet build "$project" --no-restore --disable-build-servers \
    -maxcpucount:1 -p:BuildInParallel=false -p:UseSharedCompilation=false \
    -p:RunAnalyzers=false -p:EnableNETAnalyzers=false
# The hidden project is instructor material: a failure to build it is never the student's.
(( $? == 0 )) || exit 70

start_service
wait_until_ready
export TPI_BASE_URL="http://$host:$port"
phase test 45 dotnet test "$project" --no-build --no-restore --disable-build-servers \
    --logger 'trx;LogFileName=results.trx' --results-directory "$SANDBOX_REPORTS"
test_rc=$?
# The service goes before the verdict and the reports are final, so it cannot touch them afterwards.
stop_service
printf '%s\n' "$test_rc" > "$SANDBOX_STATUS/tool-exit-code"
# The agent requires a complete TRX with tests; exit 0 alone cannot approve a submission.
[ -s "$SANDBOX_REPORTS/results.trx" ] || exit 70
exit 0
