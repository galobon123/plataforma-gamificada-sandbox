#!/usr/bin/env bash
# Grading of a Spring Boot exercise (runner kind java_web). The hidden tests boot the application inside this JVM and
# exercise it over loopback, so the container never runs a second long-lived process and there is nothing to cancel.
#
# Contract with the supervisor:
#   - the project and the hidden tests arrive unpacked in $SANDBOX_IN
#   - the compiled classes go to $SANDBOX_TMP/classes
#   - the reports go to $SANDBOX_REPORTS
#   - the tool exit code goes to $SANDBOX_STATUS/tool-exit-code
#
# The jar set, including the JUnit Platform launcher, is in /opt/spring/lib.
set -u

cd "$SANDBOX_IN" || exit 1
mkdir -p "$SANDBOX_TMP/classes" "$SANDBOX_REPORTS" "$SANDBOX_STATUS" || exit 1

libs=/opt/spring/lib
classes="$SANDBOX_TMP/classes"

# One monotonic budget shared by every phase. The agent supplies it; it never exceeds the supervisor backstop.
budget=${SANDBOX_JAVA_SECONDS:-40}
case "$budget" in
    ''|*[!0-9]*) exit 70 ;;
esac
if [ "$budget" -lt 1 ] || [ "$budget" -gt 50 ]; then exit 70; fi
deadline=$(( SECONDS + budget ))

# Locate the sources (NUL-safe: filenames with spaces or newlines).
mapfile -d '' JAVA_FILES < <(find . -name '*.java' -print0 2> /dev/null)
if [ "${#JAVA_FILES[@]}" -eq 0 ]; then
    echo "No java source files found in bundle" >&2
    exit 1
fi

remaining() {
    local left=$(( deadline - SECONDS ))
    if [ "$left" -lt 1 ]; then
        echo "The grading budget of ${budget}s was exhausted" >&2
        exit 45
    fi
    printf '%s' "$left"
}

# -----------------------------------------------------------------------------
# PHASE 1: compilation
# -----------------------------------------------------------------------------
compile_budget=$(remaining)
if [ "$compile_budget" -gt 20 ]; then compile_budget=20; fi
# -parameters reproduces what the Spring Boot parent pom does with javac. Without it Spring cannot resolve the name of
# a method argument, so a controller written as the student writes it (@RequestParam implicit) answers 500 here while it
# answers 200 in their IDE: the same code must behave the same in both places.
timeout "${compile_budget}s" javac -nowarn -proc:none -parameters -cp "$libs/*" -d "$classes" "${JAVA_FILES[@]}"
JAVAC_RC=$?

if [ "$JAVAC_RC" -eq 124 ]; then
    echo "Compilation wall clock timeout exceeded (${compile_budget}s)" >&2
    exit 42
elif [ "$JAVAC_RC" -ge 128 ]; then
    echo "Compilation process killed by signal ($JAVAC_RC)" >&2
    exit 42
elif [ "$JAVAC_RC" -ne 0 ]; then
    # The student code does not compile. The trusted marker is 81, the one the .NET runner uses for the same case, so
    # a test failure (exit code 1 of the launcher) is never confused with a compilation failure.
    echo "The project does not compile"
    echo 81 > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
fi

# -----------------------------------------------------------------------------
# PHASE 2: the project resources go onto the classpath
# The plain Java runner only copies .java files, so `application.properties`, `schema.sql` and `data.sql` would stay on
# disk and Spring would never see them. Every `src/main/resources` and `src/test/resources` of the bundle is staged at
# the root of the classes directory, which is where the JVM looks them up. Main resources are copied first and test
# resources second, in two fixed passes (not a single `find` whose traversal order isn't guaranteed), so that a test
# resource with the same name as a main one deterministically wins, matching how Maven/Gradle build the classpath.
# -----------------------------------------------------------------------------
while IFS= read -r -d '' resources; do
    cp -R "$resources/." "$classes/" 2> /dev/null || exit 70
done < <(find . -type d -path '*/src/main/resources' -print0 2> /dev/null)
while IFS= read -r -d '' resources; do
    cp -R "$resources/." "$classes/" 2> /dev/null || exit 70
done < <(find . -type d -path '*/src/test/resources' -print0 2> /dev/null)

# -----------------------------------------------------------------------------
# PHASE 3: hidden tests
# Spring boots inside this JVM, so the CPU budget is much larger than the one of a plain JUnit suite: measured 25 s of
# CPU for a small exercise. The wall clock stays bounded by the same shared deadline.
# -----------------------------------------------------------------------------
test_budget=$(remaining)
(
    ulimit -S -t 45
    ulimit -H -t 50
    exec timeout -k 5s "${test_budget}s" java \
        -XX:MaxRAMPercentage=75.0 \
        -XX:+ExitOnOutOfMemoryError \
        -Djava.awt.headless=true \
        -Djava.io.tmpdir="$SANDBOX_TMP" \
        -cp "$libs/*:$classes" \
        org.junit.platform.console.ConsoleLauncher execute \
        --disable-banner \
        --scan-classpath="$classes" \
        --reports-dir="$SANDBOX_REPORTS"
)
TEST_RC=$?

# The agent reads one report under a fixed name, the same way it reads the Vitest one. Only Jupiter runs here: the
# launcher is the standalone artifact and no other engine is on the classpath.
JUPITER="$SANDBOX_REPORTS/TEST-junit-jupiter.xml"
if [ -f "$JUPITER" ]; then
    cp "$JUPITER" "$SANDBOX_REPORTS/junit.xml" || exit 70
fi

if [ "$TEST_RC" -eq 124 ]; then
    echo "Tests wall clock timeout exceeded (${test_budget}s)" >&2
    exit 45
elif [ "$TEST_RC" -eq 152 ]; then
    echo "Student CPU budget exhausted (45s CPU)" >&2
    exit 44
elif [ "$TEST_RC" -eq 3 ]; then
    echo "JVM out of memory error" >&2
    exit 43
elif [ "$TEST_RC" -eq 137 ]; then
    echo "Test process killed by SIGKILL ($TEST_RC)" >&2
    exit 137
elif [ "$TEST_RC" -ge 128 ]; then
    echo "JVM process terminated by fatal signal ($TEST_RC)" >&2
    exit "$TEST_RC"
elif [ "$TEST_RC" -eq 0 ] || [ "$TEST_RC" -eq 1 ]; then
    echo "$TEST_RC" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
else
    echo "Unexpected launcher exit code ($TEST_RC)" >&2
    exit "$TEST_RC"
fi
