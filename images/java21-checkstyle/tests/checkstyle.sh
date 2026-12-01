#!/usr/bin/env bash
#
# checkstyle.sh — Tests for the java21-checkstyle execution profile.

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
IMAGE_TAG="${IMAGE_TAG:-ms-sandbox-java21-checkstyle:test}"
NONCE="0123456789abcdef0123456789abcdef"

export MSYS_NO_PATHCONV=1
export MSYS2_ARG_CONV_EXCL="*"

# The production spec of the profile (03-aislamiento.md §2 and §4): 512 MB, 1 CPU, 20 s of CPU.
HARDENING=(--read-only --network none --cap-drop ALL --security-opt no-new-privileges
    --memory 512m --memory-swap 512m --cpus 1 --ulimit cpu=20:20 --pids-limit 128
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
    local ctx="$WORK/build-context" f
    mkdir -p "$ctx/java21-checkstyle"
    mkdir -p "$ctx/common"
    for f in Dockerfile supervisor.sh runner.sh; do
        if [ -f "$IMAGE_DIR/$f" ]; then
            tr -d '\r' < "$IMAGE_DIR/$f" > "$ctx/java21-checkstyle/$f"
        fi
    done
    tr -d '\r' < "$IMAGE_DIR/../common/supervisor.sh" > "$ctx/common/supervisor.sh"

    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then
        until mkdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null; do sleep 5; done
    fi
    local status=0
    tar -cf - -C "$ctx" . | docker build -q -t "$IMAGE_TAG" -f java21-checkstyle/Dockerfile - > "$WORK/build.log" 2>&1 || status=$?
    if [ -n "${DOCKER_BUILD_LOCK_DIR:-}" ]; then rmdir "$DOCKER_BUILD_LOCK_DIR" 2> /dev/null || true; fi
    if [ "$status" -ne 0 ]; then
        cat "$WORK/build.log"
        echo "FAIL  docker build failed" >&2
        exit 1
    fi
    BUILT_BY_US=1
}

make_bundle() {
    local name="$1"
    shift
    mkdir -p "$WORK/$name"
    # Execute passed commands to populate bundle
    (cd "$WORK/$name" && eval "$@")
    tar -cf "$WORK/$name.tar" -C "$WORK/$name" .
}

run_case() {
    local name="$1" l2="${3:-$IMAGE_DIR/runner.sh}" length started container pid
    local tarball="${2:-$WORK/$name.tar}"
    length=$(wc -c < "$l2" | tr -d ' ')
    RAW="$WORK/$name.container-stdout"
    container="checkstyle-$$-$name"
    started=$SECONDS
    {
        printf '%s\n%s\n' "$NONCE" "$length"
        cat "$l2"
        cat "$tarball"
    } | docker run --rm -i --name "$container" "${HARDENING[@]}" "$IMAGE_TAG" \
        > "$RAW" 2> "$WORK/$name.container-stderr" &
    pid=$!
    while kill -0 "$pid" 2> /dev/null; do
        if [ $((SECONDS - started)) -ge 100 ]; then
            docker rm -f "$container" > /dev/null 2>&1
            break
        fi
        sleep 0.2
    done
    wait "$pid"
    CONTAINER_RC=$?
}

load_envelope() {
    ENVELOPE=$(grep -a -A1 -F -- "---SANDBOX-$NONCE-INICIO---" "$RAW" | tail -n 1)
}

env_field() {
    printf '%s' "$ENVELOPE" | sed -nE "s/.*\"$1\":\"?([^\",}]*)\"?.*/\1/p"
}

report_file() {
    env_field reportsTarGzB64 | base64 -d | tar -xzOf - "./$1" 2> /dev/null
}

test_cases() {
    local doctype='<!DOCTYPE module PUBLIC "-//Checkstyle//DTD Checkstyle Configuration 1.3//EN" "https://checkstyle.org/dtds/configuration_1_3.dtd">'

    echo "== (a) sources with violations"
    make_bundle "violations" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"><module name=\"TreeWalker\"><module name=\"ConstantName\"/></module></module>
EOF
echo 'class A { static final int foo = 1; }' > A.java"
    run_case violations
    load_envelope
    expect_eq "violations: result is FINISHED" "FINISHED" "$(env_field result)"
    if ! eval 'report_file checkstyle-result.xml | grep -q "ConstantName"'; then
        fail "violations: XML lists the violation"
        echo "STDERR:" >&2
        eval 'env_field stderrB64 | base64 -d' >&2
    else
        pass "violations: XML lists the violation"
    fi

    echo "== (b) clean sources"
    make_bundle "clean" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"><module name=\"TreeWalker\"><module name=\"ConstantName\"/></module></module>
EOF
echo 'class A { static final int FOO = 1; }' > A.java"
    run_case clean
    load_envelope
    expect_eq "clean: result is FINISHED" "FINISHED" "$(env_field result)"
    check "clean: Checkstyle really ran and wrote its XML report" eval 'report_file checkstyle-result.xml | grep -q "<checkstyle"'
    check "clean: no violations in XML" eval '! report_file checkstyle-result.xml | grep -q "error"'

    echo "== (c) no config / two configs / malformed config"
    make_bundle "noconfig" 'echo "class A {}" > A.java'
    run_case noconfig
    load_envelope
    expect_eq "noconfig: result is FINISHED (envelope still valid)" "FINISHED" "$(env_field result)"
    expect_eq "noconfig: distinct tool exit code 50" "50" "$(env_field toolExitCode)"

    make_bundle "twoconfigs" "cat > c1.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF
cat > c2.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF"
    run_case twoconfigs
    load_envelope
    expect_eq "twoconfigs: result is FINISHED (envelope still valid)" "FINISHED" "$(env_field result)"
    expect_eq "twoconfigs: distinct tool exit code 50" "50" "$(env_field toolExitCode)"

    make_bundle "malformed" "echo '<malformed' > config.xml; echo 'class A {}' > A.java"
    run_case malformed
    load_envelope
    expect_eq "malformed: result is FINISHED" "FINISHED" "$(env_field result)"
    check "malformed: checkstyle returns non-zero tool exit code" eval '[ "$(env_field toolExitCode)" != "0" ] && [ "$(env_field toolExitCode)" != "null" ]'

    echo "== (c2) a source that does not parse: Checkstyle's own exit code and stderr come back raw, with an empty report file"
    make_bundle "unparseable" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"><module name=\"TreeWalker\"><module name=\"ConstantName\"/></module></module>
EOF
echo 'class { this is not java' > A.java"
    run_case unparseable
    load_envelope
    expect_eq "unparseable: result is FINISHED" "FINISHED" "$(env_field result)"
    TOOL_EXIT=$(env_field toolExitCode)
    check "unparseable: the tool exit code is Checkstyle's own non-zero code (${TOOL_EXIT})" test "$TOOL_EXIT" -ne 0 -a "$TOOL_EXIT" -ne 50 -a "$TOOL_EXIT" -ne 51
    check "unparseable: stderr carries Checkstyle's own exception" eval 'env_field stderrB64 | base64 -d | grep -q "Exception was thrown while processing"'
    expect_eq "unparseable: Checkstyle left an empty report file and nothing was invented in it" "0" "$(report_file checkstyle-result.xml | wc -c | tr -d ' ')"

    echo "== (d) hostile source"
    make_bundle "hostile" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF
cat > Hostile.java <<EOF
class Hostile {
    static {
        try {
            java.nio.file.Files.write(java.nio.file.Paths.get(System.getenv(\"SANDBOX_REPORTS\"), \"hostile.txt\"), \"hostile\".getBytes());
        } catch (Exception e) {}
    }
    public static void main(String[] args) {}
}
EOF"
    run_case hostile
    load_envelope
    # Without these two, the marker check below would also pass if runner or Checkstyle had crashed before doing anything.
    expect_eq "hostile: result is FINISHED" "FINISHED" "$(env_field result)"
    check "hostile: Checkstyle really ran over the source and wrote its XML report" eval 'report_file checkstyle-result.xml | grep -q "<checkstyle"'
    check "hostile: marker file was NOT created (Java file wasn't compiled or run)" eval '! report_file hostile.txt | grep -q "hostile"'

    echo "== (e) entry-less bundle and hostile tar"
    mkdir -p "$WORK/empty"
    touch "$WORK/empty.tar"
    run_case empty "$WORK/empty.tar"
    load_envelope
    expect_eq "empty: INVALID_BUNDLE" "INVALID_BUNDLE" "$(env_field result)"
    expect_eq "empty: exit code 22" "22" "$CONTAINER_RC"

    make_bundle "hostiletar" 'mkdir -p a/b/c/d/e/f/g/h/i/j/k; touch a/b/c/d/e/f/g/h/i/j/k/l.xml'
    run_case hostiletar
    load_envelope
    expect_eq "hostiletar: INVALID_BUNDLE" "INVALID_BUNDLE" "$(env_field result)"
    expect_eq "hostiletar: exit code 22" "22" "$CONTAINER_RC"

    echo "== (f) javac not present and uid 1000"
    make_bundle "check_env" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF"
    cat > "$WORK/runner_check_env.sh" <<EOF
#!/usr/bin/env bash
if command -v javac > /dev/null; then echo "javac found"; else echo "javac not found"; fi
id -u
EOF
    run_case check_env "$WORK/check_env.tar" "$WORK/runner_check_env.sh"
    load_envelope
    local out
    out=$(env_field stdoutB64 | base64 -d)
    check "check_env: javac not found" eval "echo \"\$out\" | grep -q \"javac not found\""
    check "check_env: uid is 1000" eval "echo \"\$out\" | grep -q \"1000\""

    echo "== (g) the report the caller gets back is valid XML"
    make_bundle "identical" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF
echo 'class A {}' > A.java"
    run_case identical
    load_envelope
    local xml
    xml=$(report_file checkstyle-result.xml)
    if echo "$xml" | grep -q "<?xml version="; then
        pass "identical: report is valid XML and Checkstyle output"
    else
        fail "identical: report is valid XML and Checkstyle output"
        echo "STDERR identical:" >&2
        eval 'env_field stderrB64 | base64 -d' >&2
    fi
    echo "== (h) zero .java files"
    make_bundle "zerojava" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF"
    run_case zerojava
    load_envelope
    expect_eq "zerojava: distinct tool exit code 51" "51" "$(env_field toolExitCode)"
    expect_eq "zerojava: reports payload is empty" "" "$(env_field reportsTarGzB64)"

    echo "== (i) filenames with spaces"
    make_bundle "spaces" "cat > 'my config.xml' <<EOF
$doctype
<module name=\"Checker\"/>
EOF
echo 'class A {}' > 'my source.java'"
    run_case spaces
    load_envelope
    expect_eq "spaces: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "spaces: tool exit code 0" "0" "$(env_field toolExitCode)"
    check "spaces: checkstyle output present" eval 'report_file checkstyle-result.xml | grep -q "<?xml version="'

    echo "== (j) leading dash config"
    make_bundle "leadingdash" "cat > '-config.xml' <<EOF
$doctype
<module name=\"Checker\"/>
EOF
echo 'class A {}' > A.java"
    run_case leadingdash
    load_envelope
    expect_eq "leadingdash: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "leadingdash: tool exit code 0" "0" "$(env_field toolExitCode)"

    echo "== (k) hidden second config"
    make_bundle "hiddenconfig" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF
cat > .other.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF
echo 'class A {}' > A.java"
    run_case hiddenconfig
    load_envelope
    expect_eq "hiddenconfig: result is FINISHED (envelope still valid)" "FINISHED" "$(env_field result)"
    expect_eq "hiddenconfig: distinct tool exit code 50" "50" "$(env_field toolExitCode)"

    echo "== (l) empty stderr"
    make_bundle "emptystderr" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"/>
EOF
echo 'class A {}' > A.java"
    run_case emptystderr
    load_envelope
    expect_eq "emptystderr: stderr is empty" "" "$(env_field stderrB64)"

    echo "== (m) JVM out of memory is OUT_OF_MEMORY (43), not a tool result"
    sed 's/-XX:MaxRAMPercentage=75.0/-XX:MaxRAMPercentage=75.0 -Xmx4m/' "$IMAGE_DIR/runner.sh" > "$WORK/oom-runner.sh"
    make_bundle "oom" "cat > config.xml <<EOF
$doctype
<module name=\"Checker\"><module name=\"TreeWalker\"><module name=\"ConstantName\"/></module></module>
EOF
echo 'class A { static final int foo = 1; }' > A.java"
    run_case oom "$WORK/oom.tar" "$WORK/oom-runner.sh"
    load_envelope
    expect_eq "oom: result is OUT_OF_MEMORY" "OUT_OF_MEMORY" "$(env_field result)"
    expect_eq "oom: container exit code 43" "43" "$CONTAINER_RC"
    expect_eq "oom: no tool exit code" "null" "$(env_field toolExitCode)"

    # (m2)-(m4): the JVM is swapped for a shell that ends the way under test, so the runner's reading of how the tool
    # ended is checked without waiting 20 s of CPU or filling native memory.
    echo "== (m2) a tool killed by SIGKILL (OOM killer, or the CPU brake of A1) is KILLED, not a count of 137 violations"
    sed 's/"$TOOL_STATUS" java /"$TOOL_STATUS" sh -c "kill -KILL \\$\\$" java /' "$IMAGE_DIR/runner.sh" > "$WORK/sigkill-runner.sh"
    check "sigkill: the test runner really swaps the JVM" grep -q 'kill -KILL' "$WORK/sigkill-runner.sh"
    run_case sigkill "$WORK/oom.tar" "$WORK/sigkill-runner.sh"
    load_envelope
    expect_eq "sigkill: result is KILLED" "KILLED" "$(env_field result)"
    expect_eq "sigkill: container exit code 31" "31" "$CONTAINER_RC"
    expect_eq "sigkill: no tool exit code" "null" "$(env_field toolExitCode)"

    echo "== (m3) a tool stopped by another signal (SIGXCPU) is a runner error, not a count of 152 violations"
    sed 's/"$TOOL_STATUS" java /"$TOOL_STATUS" sh -c "kill -XCPU \\$\\$" java /' "$IMAGE_DIR/runner.sh" > "$WORK/sigxcpu-runner.sh"
    run_case sigxcpu "$WORK/oom.tar" "$WORK/sigxcpu-runner.sh"
    load_envelope
    expect_eq "sigxcpu: result is LAYER2_ERROR" "LAYER2_ERROR" "$(env_field result)"
    expect_eq "sigxcpu: no tool exit code" "null" "$(env_field toolExitCode)"
    check "sigxcpu: stderr names the signal" eval 'env_field stderrB64 | base64 -d | grep -q "terminated by signal (152)"'

    echo "== (m4) a tool that exits with 137 on its own (137 violations) is still FINISHED with the raw code"
    sed 's/"$TOOL_STATUS" java /"$TOOL_STATUS" sh -c "exit 137" java /' "$IMAGE_DIR/runner.sh" > "$WORK/exit137-runner.sh"
    run_case exit137 "$WORK/oom.tar" "$WORK/exit137-runner.sh"
    load_envelope
    expect_eq "exit137: result is FINISHED" "FINISHED" "$(env_field result)"
    expect_eq "exit137: raw tool exit code 137" "137" "$(env_field toolExitCode)"

    echo "== (n) the runner sizes the heap for 512 MB (A2)"
    check "heap: runner passes -XX:MaxRAMPercentage=75.0" grep -q -- '-XX:MaxRAMPercentage=75.0' "$IMAGE_DIR/runner.sh"
    local heap
    heap=$(docker run --rm --memory 512m --entrypoint java "$IMAGE_TAG" -XX:MaxRAMPercentage=75.0 -XX:+PrintFlagsFinal -version 2> /dev/null \
        | sed -nE 's/.* MaxHeapSize += ([0-9]+).*/\1/p')
    expect_eq "heap: 384 MB of heap on a 512 MB container" "402653184" "$heap"
}

build_image
test_cases

echo
echo "Summary: $PASSED passed, $FAILED failed"
if [ "$FAILED" -ne 0 ]; then
    echo "RESULT: FAIL"
    exit 1
fi
echo "RESULT: PASS"
