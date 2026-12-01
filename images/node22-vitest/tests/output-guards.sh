#!/usr/bin/env bash
#
# output-guards.sh — Tests for the layer-1 output guards of the node22-vitest image (HU-08 CA2: T-08-02, T-08-03).
#
# It builds the image and runs hardened containers, feeding the stdin protocol (nonce, script length, runner
# script, bundle tar) exactly as the executor does. Requirements: Docker and Bash (plus tar, base64, sed, grep,
# od, seq, head from the host).
#
# Environment variables (all optional):
#   IMAGE_TAG             Tag of the image to build and test (default: ms-sandbox-node22-vitest:output-guards-test)
#   SKIP_BUILD=1          Do not build; test the image named by IMAGE_TAG as it is (e.g. to compare against an old image)
#   KEEP_IMAGE=1          Do not remove the image at the end (only relevant when this script built it)
#   DOCKER_BUILD_LOCK_DIR Directory used as a mutex (mkdir/rmdir) around `docker build`, for shared machines
#
# Exit code: 0 when every check passes, 1 otherwise.

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-node22-vitest:output-guards-test}"
NONCE="0123456789abcdef0123456789abcdef"
MAX_STREAM_BYTES=65536
EXECUTOR_MAX_OUTPUT_BYTES=1048576 # 04-ejecutor.md R6.7: the executor keeps the first 1 MiB of each stream

# Git Bash on Windows rewrites arguments that start with "/" (e.g. --entrypoint /opt/...). Turn that off.
export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

# Same isolation as production (03-aislamiento.md §2). No bind mounts: stdin only (case (j) is the exception: it
# has to get a log out of the container).
HARDENING=(--read-only --network none --cap-drop ALL --security-opt no-new-privileges
    --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000)

WORK="$(mktemp -d)"
BUILT_BY_US=0
FAILED=0
PASSED=0

cleanup() {
    rm -rf "$WORK"
    if [ "$BUILT_BY_US" -eq 1 ] && [ "${KEEP_IMAGE:-0}" != "1" ]; then
        docker rmi -f "$IMAGE_TAG" > /dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

# ---------------------------------------------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------------------------------------------

pass() { PASSED=$((PASSED + 1)); printf 'PASS  %s\n' "$1"; }
fail() { FAILED=$((FAILED + 1)); printf 'FAIL  %s\n' "$1"; }

# check "description" <command...>: PASS when the command succeeds.
check() {
    local description="$1"
    shift
    if "$@"; then pass "$description"; else fail "$description"; fi
}

# expect_eq "description" expected actual
expect_eq() {
    if [ "$2" = "$3" ]; then
        pass "$1"
    else
        fail "$1 (expected '$2', got '$3')"
    fi
}

info() { printf '      %s\n' "$*"; }

build_image() {
    if [ "${SKIP_BUILD:-0}" = "1" ]; then
        info "SKIP_BUILD=1: using existing image $IMAGE_TAG"
        return 0
    fi
    # Build from a staged copy of images/ with LF line endings: a Windows checkout with core.autocrlf=true turns
    # supervisor.sh into CRLF and the image then fails with "env: 'bash\r': No such file or directory".
    # The build context is images/ (parent of node22-vitest/); the Dockerfile references common/supervisor.sh.
    local images_root ctx f
    images_root="$(cd "$IMAGE_DIR/.." && pwd)"
    ctx="$WORK/build-context"
    mkdir -p "$ctx/common" "$ctx/node22-vitest"
    # Stage common/supervisor.sh with LF endings
    tr -d '\r' < "$images_root/common/supervisor.sh" > "$ctx/common/supervisor.sh"
    # Stage node22-vitest/Dockerfile with LF endings
    tr -d '\r' < "$IMAGE_DIR/Dockerfile" > "$ctx/node22-vitest/Dockerfile"
    # The pre-baked Vitest dependencies (/libs of the image): package.json, package-lock.json and the Vitest config
    mkdir -p "$ctx/node22-vitest/libs"
    for f in package.json package-lock.json vitest.config.mjs oom-reporter.mjs oom-guard.mjs; do
        tr -d '\r' < "$IMAGE_DIR/libs/$f" > "$ctx/node22-vitest/libs/$f"
    done
    # .dockerignore at the images/ level
    tr -d '\r' < "$images_root/.dockerignore" > "$ctx/.dockerignore"
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then
        until mkdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null; do sleep 5; done
    fi
    local status=0
    tar -cf - -C "$ctx" . | docker build -q -t "$IMAGE_TAG" -f node22-vitest/Dockerfile - > "$WORK/build.log" 2>&1 || status=$?
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then rmdir "$DOCKER_BUILD_LOCK_DIR" 2>/dev/null || true; fi
    if [ "$status" -ne 0 ]; then
        cat "$WORK/build.log"
        echo "FAIL  docker build failed" >&2
        exit 1
    fi
    BUILT_BY_US=1
}

make_bundle() {
    mkdir -p "$WORK/bundle-src"
    printf 'hello\n' > "$WORK/bundle-src/hello.txt"
    tar -cf "$WORK/bundle.tar" -C "$WORK/bundle-src" .
}

# write_l2 NAME: read a runner script from stdin and store it as $WORK/NAME.sh
write_l2() {
    cat > "$WORK/$1.sh"
}

# run_case NAME: run the hardened container with runner script $WORK/NAME.sh.
#   Optional globals (reset after each run): DOCKER_PRE (options before the image), DOCKER_POST (args after it).
#   Sets: RAW (file with the container's real stdout), CONTAINER_RC, RUN_SECONDS
DOCKER_PRE=()
DOCKER_POST=()
run_case() {
    local name="$1" l2="$WORK/$1.sh" length started container pid
    length=$(wc -c < "$l2" | tr -d ' ')
    RAW="$WORK/$name.container-stdout"
    container="output-guards-$$-$name"
    started=$SECONDS
    {
        printf '%s\n%s\n' "$NONCE" "$length"
        cat "$l2"
        cat "$WORK/bundle.tar"
    } | docker run --rm -i --name "$container" "${HARDENING[@]}" "${DOCKER_PRE[@]}" "$IMAGE_TAG" "${DOCKER_POST[@]}" \
        > "$RAW" 2> "$WORK/$name.container-stderr" &
    pid=$!
    # Watchdog: an image that hangs must fail the case, not the whole run (the executor gives up after 70 s).
    while kill -0 "$pid" 2> /dev/null; do
        if [ $((SECONDS - started)) -ge "${CASE_TIMEOUT_SECONDS:-100}" ]; then
            info "case $name exceeded ${CASE_TIMEOUT_SECONDS:-100}s: removing container $container"
            docker rm -f "$container" > /dev/null 2>&1
            break
        fi
        sleep 0.2
    done
    wait "$pid"
    CONTAINER_RC=$?
    RUN_SECONDS=$((SECONDS - started))
    DOCKER_PRE=()
    DOCKER_POST=()
}

# Extract the envelope (the line after the last start marker) from the container's real stdout into $ENVELOPE.
load_envelope() {
    ENVELOPE=$(grep -a -A1 -F -- "---SANDBOX-$NONCE-INICIO---" "$RAW" | tail -n 1)
}

# env_field NAME: value of a top-level scalar field of the envelope.
env_field() {
    printf '%s' "$ENVELOPE" | sed -nE "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/p"
}

# decode_stream FIELD FILE: base64-decode stdoutB64 / stderrB64 into FILE.
decode_stream() {
    env_field "$1" | base64 -d > "$2"
}

file_size() { wc -c < "$1" | tr -d ' '; }

# report_file NAME: print a file from the reports tarball of the envelope.
report_file() {
    env_field reportsTarGzB64 | base64 -d | tar -xzOf - "./$1" 2> /dev/null
}

envelope_present() {
    grep -a -c -F -- "---SANDBOX-$NONCE-FIN---" "$RAW" > /dev/null
}

# ---------------------------------------------------------------------------------------------------------------
# Cases
# ---------------------------------------------------------------------------------------------------------------

case_flood() {
    echo "== (a) 10 MiB to stdout and to stderr"
    write_l2 flood <<'EOF'
printf 'BEGIN-OUT\n'
head -c 10485760 /dev/zero
rc_out=$?
printf 'BEGIN-ERR\n' >&2
head -c 10485760 /dev/zero >&2
rc_err=$?
{
    stat -c '%s' "$SANDBOX_STATUS/stdout.raw" "$SANDBOX_STATUS/stderr.raw"
    df -k /work | tail -n 1
} > "$SANDBOX_REPORTS/sizes.txt"
# The writers must not have been killed by SIGPIPE (status 141) nor failed: the surplus is drained and discarded.
printf '%s' "$((rc_out + rc_err))" > "$SANDBOX_STATUS/tool-exit-code"
EOF
    run_case flood
    load_envelope
    expect_eq "flood: container exit code is 0" "0" "$CONTAINER_RC"
    check "flood: the envelope is emitted between the nonce markers" envelope_present
    expect_eq "flood: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "flood: truncated is true" "true" "$(env_field truncated)"
    expect_eq "flood: the runner writers were not killed and saw no error (toolExitCode 0)" "0" "$(env_field toolExitCode)"
    expect_eq "flood: survivingProcesses is 0 (the accumulators are not counted)" "0" "$(env_field survivingProcesses)"
    decode_stream stdoutB64 "$WORK/flood.out"
    decode_stream stderrB64 "$WORK/flood.err"
    expect_eq "flood: decoded stdout is exactly $MAX_STREAM_BYTES bytes" "$MAX_STREAM_BYTES" "$(file_size "$WORK/flood.out")"
    expect_eq "flood: decoded stderr is exactly $MAX_STREAM_BYTES bytes" "$MAX_STREAM_BYTES" "$(file_size "$WORK/flood.err")"
    expect_eq "flood: the BEGINNING of stdout is kept" "BEGIN-OUT" "$(head -c 9 "$WORK/flood.out")"
    expect_eq "flood: the BEGINNING of stderr is kept" "BEGIN-ERR" "$(head -c 9 "$WORK/flood.err")"
    local raw_out raw_err used_kib
    raw_out=$(report_file sizes.txt | sed -n 1p)
    raw_err=$(report_file sizes.txt | sed -n 2p)
    used_kib=$(report_file sizes.txt | sed -n 3p | tr -s ' ' | cut -d ' ' -f 3)
    info "raw files on the tmpfs: stdout.raw=$raw_out B, stderr.raw=$raw_err B; /work used: $used_kib KiB (limit 65536 KiB)"
    check "flood: stdout.raw never exceeded the cap + 1 byte" test "${raw_out:-999999999}" -le $((MAX_STREAM_BYTES + 1))
    check "flood: stderr.raw never exceeded the cap + 1 byte" test "${raw_err:-999999999}" -le $((MAX_STREAM_BYTES + 1))
    check "flood: the tmpfs did not fill (/work used < 1 MiB after 20 MiB of output)" test "${used_kib:-999999999}" -lt 1024
}

case_fd_listing() {
    echo "== (b) descriptors seen by runner"
    write_l2 fds <<'EOF'
ls -l /proc/self/fd
EOF
    run_case fds
    load_envelope
    decode_stream stdoutB64 "$WORK/fds.out"
    local numbers
    numbers=$(grep -E '^l' "$WORK/fds.out" | sed -E 's/.* ([0-9]+) -> .*/\1/' | sort -n | tr '\n' ' ')
    info "descriptors listed: $numbers"
    check "fd listing: only 0, 1, 2 and the descriptor of the listing tool (3)" \
        bash -c '[ "$1" = "0 1 2 3 " ]' _ "$numbers"
    check "fd listing: descriptor 3 is the directory handle of ls itself" \
        grep -E -q ' 3 -> /proc/[0-9]+/fd$' "$WORK/fds.out"
    check "fd listing: stdin of runner is /dev/null, not the container's stdin" \
        grep -E -q ' 0 -> /dev/null$' "$WORK/fds.out"

    echo "== (b2) descriptors inherited by supervisor from its parent are closed for runner"
    write_l2 fds-inherited <<'EOF'
ls -l /proc/self/fd
EOF
    # Emulates a parent that leaks descriptors into supervisor: 7 (a file), 8 (read-only file), 9 (the real stdout)
    # and 200 (a high number, above bash's own range).
    DOCKER_PRE=(--entrypoint bash)
    DOCKER_POST=(-c 'exec 7>/work/leak7 8</etc/passwd 9>&1 200>/work/leak200
exec /opt/sandbox/supervisor.sh')
    run_case fds-inherited
    load_envelope
    decode_stream stdoutB64 "$WORK/fds-inherited.out"
    numbers=$(grep -E '^l' "$WORK/fds-inherited.out" | sed -E 's/.* ([0-9]+) -> .*/\1/' | sort -n | tr '\n' ' ')
    info "descriptors listed: $numbers"
    check "inherited fds: 7, 8, 9 and 200 are not visible to runner" \
        bash -c '[ "$1" = "0 1 2 3 " ]' _ "$numbers"

    echo "== (b3) writing 10 MiB to an inherited descriptor (the real stdout) cannot evade the cap"
    write_l2 fd-evasion <<'EOF'
head -c 10485760 /dev/zero >&9
echo "write-to-fd9-rc=$?"
head -c 10485760 /dev/zero > /proc/self/fd/9
echo "write-to-proc-self-fd9-rc=$?"
EOF
    DOCKER_PRE=(--entrypoint bash)
    DOCKER_POST=(-c 'exec 9>&1
exec /opt/sandbox/supervisor.sh')
    run_case fd-evasion
    load_envelope
    local real_bytes
    real_bytes=$(file_size "$RAW")
    info "bytes on the container's real stdout: $real_bytes"
    check "inherited fd 9: the container's real stdout only carries the envelope (< 300000 B, not 10 MiB)" \
        test "$real_bytes" -lt 300000
    check "inherited fd 9: the envelope is emitted and parseable" test -n "$ENVELOPE"
    decode_stream stdoutB64 "$WORK/fd-evasion.out"
    check "inherited fd 9: the write to descriptor 9 failed inside runner" \
        grep -a -q 'write-to-fd9-rc=[1-9]' "$WORK/fd-evasion.out"
}

case_small_output() {
    echo "== (c) small output passes untouched"
    write_l2 small <<'EOF'
printf 'hello out\n'
printf 'hello err\n' >&2
EOF
    run_case small
    load_envelope
    decode_stream stdoutB64 "$WORK/small.out"
    decode_stream stderrB64 "$WORK/small.err"
    expect_eq "small: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "small: truncated is false" "false" "$(env_field truncated)"
    expect_eq "small: stdout is untouched" "hello out" "$(cat "$WORK/small.out")"
    expect_eq "small: stderr is untouched" "hello err" "$(cat "$WORK/small.err")"
    expect_eq "small: survivingProcesses is 0" "0" "$(env_field survivingProcesses)"

    echo "== (c2) exactly at the cap is not truncated; one byte over is"
    write_l2 exact <<'EOF'
head -c 65536 /dev/zero | tr '\0' 'a'
EOF
    run_case exact
    load_envelope
    decode_stream stdoutB64 "$WORK/exact.out"
    expect_eq "exact cap: truncated is false at exactly 65536 bytes" "false" "$(env_field truncated)"
    expect_eq "exact cap: all 65536 bytes are returned" "65536" "$(file_size "$WORK/exact.out")"

    write_l2 over <<'EOF'
head -c 65537 /dev/zero | tr '\0' 'a'
EOF
    run_case over
    load_envelope
    decode_stream stdoutB64 "$WORK/over.out"
    expect_eq "one byte over: truncated is true at 65537 bytes" "true" "$(env_field truncated)"
    expect_eq "one byte over: 65536 bytes are returned" "65536" "$(file_size "$WORK/over.out")"

    echo "== (c3) truncation is byte-exact and binary safe (NUL bytes, no re-ordering)"
    write_l2 sequence <<'EOF'
seq 1 30000
EOF
    run_case sequence
    load_envelope
    decode_stream stdoutB64 "$WORK/sequence.out"
    seq 1 30000 | head -c "$MAX_STREAM_BYTES" > "$WORK/sequence.expected"
    check "sequence: the returned stdout is byte-identical to the first 65536 bytes of the output" \
        cmp -s "$WORK/sequence.out" "$WORK/sequence.expected"
    write_l2 nul <<'EOF'
head -c 1000 /dev/zero
EOF
    run_case nul
    load_envelope
    decode_stream stdoutB64 "$WORK/nul.out"
    head -c 1000 /dev/zero > "$WORK/nul.expected"
    check "NUL bytes survive the accumulator" cmp -s "$WORK/nul.out" "$WORK/nul.expected"
}

case_proc_1_fd_1() {
    echo "== (d) can runner reach the real stdout through /proc/1/fd/1?"
    write_l2 proc1 <<'EOF'
echo "uid=$(id -u)"
ls /proc/1/fd > /dev/null 2>&1; echo "list-proc-1-fd-rc=$?"
head -c 3145728 /dev/zero | tr '\0' 'P' > /proc/1/fd/1
echo "write-proc-1-fd-1-rc=$?"
head -c 16 /proc/1/environ > /dev/null 2>&1; echo "read-proc-1-environ-rc=$?"
head -c 16 /proc/1/mem > /dev/null 2>&1; echo "read-proc-1-mem-rc=$?"
EOF
    DOCKER_PRE=(--entrypoint /opt/sandbox/supervisor.sh)
    run_case proc1
    load_envelope
    local real_bytes marker_offset
    real_bytes=$(file_size "$RAW")
    marker_offset=$(grep -a -b -o -F -- "---SANDBOX-$NONCE-INICIO---" "$RAW" | tail -n 1 | cut -d ':' -f 1)
    decode_stream stdoutB64 "$WORK/proc1.out"
    decode_stream stderrB64 "$WORK/proc1.err"
    info "OBSERVED runner output:"
    sed 's/^/        /' "$WORK/proc1.out"
    info "OBSERVED runner stderr: $(head -c 300 "$WORK/proc1.err" | tr '\n' '|')"
    info "OBSERVED real stdout: $real_bytes bytes in total; start marker at byte offset ${marker_offset:-none}"
    info "executor cap (R6.7) keeps the first $EXECUTOR_MAX_OUTPUT_BYTES bytes, so the envelope survives only if the offset is below that"
    check "/proc/1/fd/1: the write from runner failed" \
        grep -a -q 'write-proc-1-fd-1-rc=[1-9]' "$WORK/proc1.out"
    check "/proc/1/fd/1: nothing but the envelope reached the real stdout (< 300000 B)" test "$real_bytes" -lt 300000
    check "/proc/1/fd/1: the start marker is inside the first 1 MiB the executor keeps" \
        test "${marker_offset:-99999999}" -lt "$EXECUTOR_MAX_OUTPUT_BYTES"
    check "/proc/1: /proc/1/fd, environ and mem are not accessible to runner" \
        bash -c 'grep -a -q "list-proc-1-fd-rc=[1-9]" "$1" && grep -a -q "read-proc-1-environ-rc=[1-9]" "$1" && grep -a -q "read-proc-1-mem-rc=[1-9]" "$1"' _ "$WORK/proc1.out"
}

case_survivor_holding_pipe() {
    echo "== (e) a survivor that keeps stdout open does not block the envelope"
    write_l2 survivor <<'EOF'
echo "output before the survivor"
sleep 300 &
disown
exit 0
EOF
    run_case survivor
    load_envelope
    decode_stream stdoutB64 "$WORK/survivor.out"
    expect_eq "survivor: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "survivor: exactly one surviving process is counted (the accumulators are not)" "1" "$(env_field survivingProcesses)"
    expect_eq "survivor: the output written before is kept" "output before the survivor" "$(cat "$WORK/survivor.out")"
    check "survivor: the container finished in under 20 s (took ${RUN_SECONDS}s)" test "$RUN_SECONDS" -lt 20
}

case_contract() {
    echo "== (f) result codes and exit codes keep the contract"
    local code result expected_exit
    for code in 42:COMPILE_TIMEOUT 43:OUT_OF_MEMORY 44:CPU_LIMIT 45:WALL_LIMIT 7:LAYER2_ERROR; do
        expected_exit=${code%%:*}
        result=${code##*:}
        [ "$expected_exit" = "7" ] && expected_exit=23
        write_l2 "exit-${code%%:*}" <<EOF
echo "some output"
exit ${code%%:*}
EOF
        run_case "exit-${code%%:*}"
        load_envelope
        expect_eq "runner exit ${code%%:*} -> result $result" "$result" "$(env_field result)"
        expect_eq "runner exit ${code%%:*} -> container exit code $expected_exit" "$expected_exit" "$CONTAINER_RC"
    done
}

case_respawning_survivors() {
    echo "== (h) survivors that escape the sweep cannot hold the envelope back for more than the drain bound"
    write_l2 respawner <<'EOF'
echo "output before the respawner"
( while :; do sleep 300 & done ) &
sleep 0.3
exit 0
EOF
    run_case respawner
    load_envelope
    decode_stream stdoutB64 "$WORK/respawner.out"
    expect_eq "respawner: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "respawner: the output written before is kept" "output before the respawner" "$(cat "$WORK/respawner.out")"
    check "respawner: the envelope is emitted in under 30 s (took ${RUN_SECONDS}s)" test "$RUN_SECONDS" -lt 30
}

case_helpers_do_not_hold_the_real_streams() {
    echo "== (j) the helper processes supervisor runs after runner do not inherit the container's real stdout/stderr"
    # supervisor runs sleep, pkill, date, tar, base64... after runner, while a process that escaped the sweep may still be
    # alive. Each helper is a child of PID 1 with the same uid as runner and, being a readable binary, it is
    # dumpable: a survivor can open /proc/<pid>/fd/1 and /proc/<pid>/fd/2 of it. If those were the container's real
    # streams, that is the channel bash-nd closes for PID 1. So no helper may inherit the real stderr, and sleep and
    # pkill (the ones whose stdout is not captured by a command substitution) not the real stdout either.
    # A race between a spy and a helper that lives a tenth of a second proves nothing, so this case looks instead:
    # a probe placed first in PATH records where descriptors 1 and 2 point and then runs the real command. It is the
    # only case with a bind mount (the log has to leave the container); the isolation flags are the same.
    local probe="$WORK/probe" probe_src name real_path log
    mkdir -p "$probe"
    cat > "$probe/probe" <<'EOF'
#!/bin/bash
name=${0##*/}
IFS=' ' read -ra stat_fields < /proc/$$/stat
printf '%s pgrp=%s fd1=%s fd2=%s\n' "$name" "${stat_fields[4]}" "$(readlink /proc/$$/fd/1)" "$(readlink /proc/$$/fd/2)" >> /probe/log
exec "$(PATH=${PATH#/probe:} command -v "$name")" "$@"
EOF
    for name in sleep pkill date tar base64 tr head find stat; do
        cp "$probe/probe" "$probe/$name"
    done
    chmod 777 "$probe"
    chmod 755 "$probe"/*
    probe_src=$(cygpath -m "$probe" 2> /dev/null || printf '%s' "$probe")
    real_path=$(docker image inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$IMAGE_TAG" | sed -n 's/^PATH=//p')
    # The respawner keeps the accumulators open so that supervisor really waits for them (that is where sleep and pkill run).
    write_l2 helpers_probe <<'EOF'
echo L2START >> /probe/log
echo "output before the survivors"
( while :; do /usr/bin/sleep 300 & done ) &
/usr/bin/sleep 0.3
exit 0
EOF
    DOCKER_PRE=(-v "$probe_src:/probe" -e "PATH=/probe:$real_path")
    run_case helpers_probe
    load_envelope
    log="$probe/log"
    expect_eq "helpers probe: result is FINISHED" "FINISHED" "$(env_field result)"
    # Only what supervisor itself ran after runner started: its process group is the one of PID 1 (runner has its own).
    sed -n '/^L2START$/,$p' "$log" | grep -a ' pgrp=1 ' > "$WORK/helpers_after_l2.txt" || true
    check "helpers probe: supervisor ran helpers after runner ($(wc -l < "$WORK/helpers_after_l2.txt" | tr -d ' ') recorded)" \
        test -s "$WORK/helpers_after_l2.txt"
    check "helpers probe: supervisor waited for the accumulators with sleep (the wait loop ran)" \
        grep -q '^sleep ' "$WORK/helpers_after_l2.txt"
    check "helpers probe: no helper has the real stderr (all of them have /dev/null)" \
        bash -c '! grep -v " fd2=/dev/null$" "$1"' _ "$WORK/helpers_after_l2.txt"
    check "helpers probe: sleep and pkill have /dev/null as stdout" \
        bash -c '! grep -E "^(sleep|pkill) " "$1" | grep -v " fd1=/dev/null "' _ "$WORK/helpers_after_l2.txt"
}

case_worst_case_deadline() {
    echo "== (i) worst case: runner hits its 55 s timeout while a respawner holds the pipes; the envelope beats the executor's 70 s clock"
    write_l2 worstcase <<'EOF'
echo "output before the worst case"
( while :; do sleep 300 & done ) &
sleep 300
EOF
    CASE_TIMEOUT_SECONDS=90 run_case worstcase
    load_envelope
    decode_stream stdoutB64 "$WORK/worstcase.out"
    expect_eq "worst case: the output written before is kept" "output before the worst case" "$(cat "$WORK/worstcase.out")"
    check "worst case: the envelope is emitted in under 68 s (took ${RUN_SECONDS}s)" test "$RUN_SECONDS" -lt 68
    expect_eq "worst case: layer 1 reports its own 55 s backstop" "LAYER1_TIMEOUT" "$(env_field result)"
    check "worst case: the container exited by itself with the documented code 27 (rc ${CONTAINER_RC})" test "$CONTAINER_RC" -eq 27
}

case_raw_file_swapped_for_fifo() {
    echo "== (g) a raw file swapped for a FIFO does not hang the envelope"
    write_l2 fifo <<'EOF'
printf 'output before the swap\n'
sleep 1
rm -f "$SANDBOX_STATUS/stdout.raw"
mkfifo "$SANDBOX_STATUS/stdout.raw"
exit 0
EOF
    run_case fifo
    load_envelope
    expect_eq "fifo swap: result is FINISHED" "FINISHED" "$(env_field result)"
    check "fifo swap: the envelope is emitted in under 20 s (took ${RUN_SECONDS}s)" test "$RUN_SECONDS" -lt 20
}

# ---------------------------------------------------------------------------------------------------------------

command -v docker > /dev/null 2>&1 || { echo "docker not found" >&2; exit 1; }
make_bundle
build_image
info "image under test: $IMAGE_TAG"

case_flood
case_fd_listing
case_small_output
case_proc_1_fd_1
case_survivor_holding_pipe
case_contract
case_respawning_survivors
case_helpers_do_not_hold_the_real_streams
case_worst_case_deadline
case_raw_file_swapped_for_fifo

echo
echo "Summary: $PASSED passed, $FAILED failed"
if [ "$FAILED" -ne 0 ]; then
    echo "RESULT: FAIL"
    exit 1
fi
echo "RESULT: PASS"
