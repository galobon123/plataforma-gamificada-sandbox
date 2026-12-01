#!/usr/bin/env bash
#
# pmd.sh — Tests for the java21-pmd analysis image, run the way the agent runs it: directly, with arguments, mounting the
# student project read-only on /input and a writable /output, with the isolation of RunnerSpec (no network, read-only
# rootfs, UID 1000, tmpfs /work, 512 MB, 1 CPU, 20 s of CPU, 128 pids).
#
# Usage: images/java21-pmd/tests/pmd.sh
#   IMAGE_TAG   image to test (default: it is built from images/java21-pmd and removed at the end)
#   SKIP_BUILD=1  do not build; test the image named by IMAGE_TAG as it is
#   KEEP_IMAGE=1  keep the image this script built
#   KEEP_REPORTS=<dir>  copy the PMD report of every case into <dir> (used to refresh the parser's real fixtures)
#   DOCKER_BUILD_LOCK_DIR optional mutex directory (mkdir/rmdir) around `docker build` for shared machines

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
BUNDLES_DIR="$(cd "$IMAGE_DIR/../../bundles/java21-pmd" && pwd)"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-java21-pmd:test}"

export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

# The production spec of the profile (RunnerSpec): same flags the agent sets on the container.
HARDENING=(--read-only --network none --cap-drop ALL --security-opt no-new-privileges --init --user 1000:1000
    --memory 512m --memory-swap 512m --cpus 1 --ulimit cpu=20:20 --pids-limit 128
    --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000)

EXTRA_ENV=()  # extra `docker run` flags for one case (the agent controls the container env; the student cannot)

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

pass() { PASSED=$((PASSED + 1)); printf 'PASS  %s\n' "$1"; }
fail() { FAILED=$((FAILED + 1)); printf 'FAIL  %s\n' "$1"; }

check() {
    local description="$1"
    shift
    if "$@"; then pass "$description"; else fail "$description"; fi
}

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
    local ctx="$WORK/build-context"
    mkdir -p "$ctx/java21-pmd"
    tr -d '\r' < "$IMAGE_DIR/Dockerfile" > "$ctx/java21-pmd/Dockerfile"
    tr -d '\r' < "$IMAGE_DIR/analyze.sh" > "$ctx/java21-pmd/analyze.sh"

    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then
        until mkdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null; do sleep 5; done
    fi
    local status=0
    tar -cf - -C "$ctx" . | docker build -q -t "$IMAGE_TAG" -f java21-pmd/Dockerfile - > "$WORK/build.log" 2>&1 || status=$?
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then rmdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null || true; fi
    if [ "$status" -ne 0 ]; then
        cat "$WORK/build.log"
        echo "FAIL  docker build failed" >&2
        exit 1
    fi
    BUILT_BY_US=1
}

# run_case NAME BUNDLE_DIR [ARGS...]: runs the image over BUNDLE_DIR (mounted read-only on /input) with ARGS.
# Leaves RC (container exit code), OUT (the output dir), SUMMARY (path) and REPORT (path) for the assertions.
run_case() {
    local name="$1" bundle="$2"
    shift 2
    OUT="$WORK/$name.out"
    mkdir -p "$OUT"
    chmod 0777 "$OUT"
    docker run --rm --name "pmd-$$-$name" "${HARDENING[@]}" "${EXTRA_ENV[@]}" -v "$bundle:/input:ro" -v "$OUT:/output" \
        "$IMAGE_TAG" "$@" > "$WORK/$name.stdout" 2> "$WORK/$name.stderr"
    RC=$?
    SUMMARY="$OUT/analysis-summary.json"
    REPORT="$OUT/pmd-report.xml"
    if [ -n "${KEEP_REPORTS:-}" ] && [ -f "$REPORT" ]; then
        mkdir -p "$KEEP_REPORTS" && cp "$REPORT" "$KEEP_REPORTS/$name.xml"
    fi
}

field() { jq -r ".$1" "$SUMMARY" 2> /dev/null; }
rules_in_report() { grep -o 'rule="[A-Za-z]*"' "$REPORT" | sort -u | tr '\n' ' ' | sed 's/rule=//g; s/"//g; s/ $//'; }
count_in_report() { grep -c "$@" "$REPORT"; }

test_cases() {
    echo "== (a) clean: PMD ran, nothing found"
    run_case clean "$BUNDLES_DIR/clean"
    expect_eq "clean: container exit code 0" "0" "$RC"
    expect_eq "clean: tool_status ok" "ok" "$(field tool_status)"
    expect_eq "clean: files_analysed 1" "1" "$(field files_analysed)"
    expect_eq "clean: PMD exit code 0" "0" "$(field pmd_exit_code)"
    expect_eq "clean: PMD version pinned" "7.10.0" "$(field pmd_version)"
    check "clean: the report is XML written by PMD" grep -q "<pmd " "$REPORT"
    expect_eq "clean: no violation of any kind" "0" "$(count_in_report -E '<(suppressed)?violation')"

    echo "== (b) god-class with explicit limits: the three rules fire"
    run_case god "$BUNDLES_DIR/god-class" --max-methods 10 --max-class-lines 100
    expect_eq "god: container exit code 0 (the image only reports)" "0" "$RC"
    expect_eq "god: tool_status ok" "ok" "$(field tool_status)"
    expect_eq "god: PMD exit code 4 (violations)" "4" "$(field pmd_exit_code)"
    expect_eq "god: files_analysed 1" "1" "$(field files_analysed)"
    expect_eq "god: the limits are echoed" "10/100" "$(field max_methods)/$(field max_class_lines)"
    expect_eq "god: GodClass, TooManyMethods and ExcessiveClassLength" "ExcessiveClassLength GodClass TooManyMethods" "$(rules_in_report)"
    check "god: the violation names the class" grep -q 'class="Report"' "$REPORT"

    echo "== (c) the limits come from the arguments"
    run_case god_methods_edge "$BUNDLES_DIR/god-class" --max-methods 14 --max-class-lines 100
    expect_eq "limit 14 methods: 14 methods are not too many" "ExcessiveClassLength GodClass" "$(rules_in_report)"
    run_case god_methods_edge2 "$BUNDLES_DIR/god-class" --max-methods 13 --max-class-lines 500
    expect_eq "limit 13 methods flags the class; 500 lines does not" "GodClass TooManyMethods" "$(rules_in_report)"
    run_case god_lines_edge "$BUNDLES_DIR/god-class" --max-methods 50 --max-class-lines 146
    expect_eq "limit 146 lines flags the 147-line body" "ExcessiveClassLength GodClass" "$(rules_in_report)"
    run_case god_lines_edge2 "$BUNDLES_DIR/god-class" --max-methods 50 --max-class-lines 147
    expect_eq "limit 147 lines does not flag it" "GodClass" "$(rules_in_report)"
    run_case god_defaults "$BUNDLES_DIR/god-class"
    expect_eq "defaults (20 methods, 300 lines): only GodClass" "GodClass" "$(rules_in_report)"
    expect_eq "defaults are echoed" "20/300" "$(field max_methods)/$(field max_class_lines)"

    echo "== (d) hostile bundle: suppressions and student config do not hide a god class"
    run_case hostile "$BUNDLES_DIR/god-class-suppressed" --max-methods 10 --max-class-lines 100
    expect_eq "hostile: tool_status ok" "ok" "$(field tool_status)"
    expect_eq "hostile: files_analysed 2 (only the .java files)" "2" "$(field files_analysed)"
    expect_eq "hostile: no plain violation (all suppressed)" "0" "$(count_in_report '<violation')"
    expect_eq "hostile: 3 rules x 2 classes come back as suppressedviolation" "6" "$(count_in_report '<suppressedviolation')"
    check "hostile: @SuppressWarnings is reported" grep -q 'suppressiontype="@suppresswarnings"' "$REPORT"
    check "hostile: // NOPMD is reported" grep -q 'suppressiontype="//nopmd"' "$REPORT"
    check "hostile: the god class is named in the message" grep -q 'Possible God Class' "$REPORT"
    expect_eq "hostile: no error from the student's config files" "0" "$(count_in_report -E '^<(config)?error')"

    echo "== (e) invalid arguments: technical error, no report"
    local bad
    for bad in "--max-methods abc" "--max-methods 0" "--max-methods -5" "--max-methods 99999999999" "--max-methods 1001" \
        "--max-class-lines 0" "--max-class-lines 100001" "--max-class-lines 3.5" "--max-methods" "--bogus 1" "--max-methods 5 --max-methods 6"; do
        # shellcheck disable=SC2086
        run_case invalid "$BUNDLES_DIR/clean" $bad
        expect_eq "invalid [$bad]: tool_status error" "error" "$(field tool_status)"
        expect_eq "invalid [$bad]: error invalid_arguments" "invalid_arguments" "$(field error)"
        expect_eq "invalid [$bad]: non-zero exit" "1" "$RC"
        check "invalid [$bad]: no report left behind" test ! -e "$REPORT"
    done
    run_case invalid_student "$WORK/does-not-exist-so-docker-makes-it" --student /nowhere
    expect_eq "invalid --student: error invalid_arguments" "invalid_arguments" "$(field error)"

    echo "== (f) no Java sources"
    mkdir -p "$WORK/nojava" && echo "hello" > "$WORK/nojava/README.txt" && cp "$BUNDLES_DIR/god-class-suppressed/ruleset.xml" "$WORK/nojava/"
    run_case nojava "$WORK/nojava"
    expect_eq "nojava: tool_status error" "error" "$(field tool_status)"
    expect_eq "nojava: distinct reason no_java_sources" "no_java_sources" "$(field error)"
    expect_eq "nojava: files_analysed 0" "0" "$(field files_analysed)"
    expect_eq "nojava: PMD never ran" "null" "$(field pmd_exit_code)"

    echo "== (g) a source PMD cannot parse is a tool error, not a clean delivery"
    mkdir -p "$WORK/unparseable" && echo 'class { this is not java' > "$WORK/unparseable/A.java"
    run_case unparseable "$WORK/unparseable"
    expect_eq "unparseable: tool_status error" "error" "$(field tool_status)"
    expect_eq "unparseable: error pmd_processing_errors" "pmd_processing_errors" "$(field error)"
    expect_eq "unparseable: PMD exit code 5" "5" "$(field pmd_exit_code)"
    expect_eq "unparseable: files_analysed 1" "1" "$(field files_analysed)"

    echo "== (g2) an indented <error> in the report is a tool error even when PMD exits 0"
    mkdir -p "$WORK/stub" && cat > "$WORK/stub/java" <<'STUB'
#!/bin/sh
# Stands in for the JVM: writes the report the way PMD 7 indents it, and exits 0 as if the error were not fatal.
while [ $# -gt 0 ]; do if [ "$1" = "-r" ]; then out="$2"; fi; shift; done
printf '<?xml version="1.0" encoding="UTF-8"?>\n<pmd version="7.10.0">\n  <error filename="A.java" msg="ParseException">boom</error>\n</pmd>\n' > "$out"
STUB
    chmod 0755 "$WORK/stub" "$WORK/stub/java"
    EXTRA_ENV=(-v "$WORK/stub:/stub:ro" -e "PATH=/stub:/opt/java/openjdk/bin:/usr/local/bin:/usr/bin:/bin")
    run_case indented_error "$BUNDLES_DIR/clean"
    EXTRA_ENV=()
    expect_eq "indented error: PMD exit code 0" "0" "$(field pmd_exit_code)"
    expect_eq "indented error: tool_status error" "error" "$(field tool_status)"
    expect_eq "indented error: error pmd_processing_errors" "pmd_processing_errors" "$(field error)"

    echo "== (h) CPU brake: PMD killed by the kernel is a tool error"
    HARDENING_SAVED=("${HARDENING[@]}")
    HARDENING=("${HARDENING[@]/cpu=20:20/cpu=1:1}")
    run_case killed "$BUNDLES_DIR/god-class" --max-methods 10
    HARDENING=("${HARDENING_SAVED[@]}")
    expect_eq "killed: tool_status error" "error" "$(field tool_status)"
    expect_eq "killed: error pmd_killed" "pmd_killed" "$(field error)"
    check "killed: no report left behind" test ! -e "$REPORT"

    echo "== (h2) wall-clock brake: a PMD that outlives its budget is a tool error with a summary"
    EXTRA_ENV=(-e PMD_WALL_TIMEOUT_SECONDS=1)
    run_case timeout "$BUNDLES_DIR/god-class" --max-methods 10
    EXTRA_ENV=()
    expect_eq "timeout: container exit code 1" "1" "$RC"
    expect_eq "timeout: tool_status error" "error" "$(field tool_status)"
    expect_eq "timeout: error pmd_timeout" "pmd_timeout" "$(field error)"
    check "timeout: no report left behind" test ! -e "$REPORT"
    EXTRA_ENV=(-e PMD_WALL_TIMEOUT_SECONDS=abc)
    run_case timeout_bad "$BUNDLES_DIR/god-class"
    EXTRA_ENV=()
    expect_eq "timeout: a malformed budget falls back to the default and PMD runs" "ok" "$(field tool_status)"

    echo "== (i) the sources are analysed, never executed; filenames with spaces and a dash"
    mkdir -p "$WORK/names/src/a b"
    cp "$BUNDLES_DIR/god-class/Report.java" "$WORK/names/src/a b/My Report.java"
    printf 'class H { static { System.exit(7); } }\n' > "$WORK/names/-H.java"
    run_case names "$WORK/names" --max-methods 10
    expect_eq "names: tool_status ok" "ok" "$(field tool_status)"
    expect_eq "names: both files analysed" "2" "$(field files_analysed)"
    check "names: the file with spaces is in the report" grep -q 'src/a b/My Report.java' "$REPORT"

    echo "== (j) isolation facts, same flags as the agent"
    local out
    out=$(docker run --rm "${HARDENING[@]}" -v "$BUNDLES_DIR/clean:/input:ro" --entrypoint bash "$IMAGE_TAG" -c '
        echo "uid=$(id -u)"
        touch /opt/x 2> /dev/null && echo "rootfs=writable" || echo "rootfs=readonly"
        touch /input/x 2> /dev/null && echo "input=writable" || echo "input=readonly"
        touch /work/x 2> /dev/null && echo "work=writable" || echo "work=readonly"
        (exec 3<> /dev/tcp/1.1.1.1/53) 2> /dev/null && echo "net=reachable" || echo "net=unreachable"')
    expect_eq "isolation: runs as UID 1000" "uid=1000" "$(grep '^uid=' <<< "$out")"
    expect_eq "isolation: rootfs is read-only" "rootfs=readonly" "$(grep '^rootfs=' <<< "$out")"
    expect_eq "isolation: /input is read-only" "input=readonly" "$(grep '^input=' <<< "$out")"
    expect_eq "isolation: /work (tmpfs) is writable" "work=writable" "$(grep '^work=' <<< "$out")"
    expect_eq "isolation: no network" "net=unreachable" "$(grep '^net=' <<< "$out")"
}

build_image
test_cases

echo
echo "Passed: $PASSED  Failed: $FAILED"
[ "$FAILED" -eq 0 ]
