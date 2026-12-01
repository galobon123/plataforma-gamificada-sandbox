#!/usr/bin/env bash
set -uo pipefail

cd "$SANDBOX_IN"

# Find the single config file (*.xml) robustly
mapfile -d '' configs < <(find . -maxdepth 1 -type f -name '*.xml' -print0)
if [ ${#configs[@]} -eq 0 ]; then
    echo "runner: No config file (*.xml) found." >&2
    echo 50 > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
elif [ ${#configs[@]} -gt 1 ]; then
    echo "runner: Multiple config files found, expected exactly one (*.xml)." >&2
    echo 50 > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
fi

# Prepend ./ to ensure names starting with '-' are treated as paths, not flags
# (find already returns ./ prefixes so we just use the result directly)
CONFIG="${configs[0]}"

# Find all java sources. We only pass .java files to Checkstyle.
mapfile -d '' java_files < <(find . -type f -name '*.java' -print0)

if [ ${#java_files[@]} -eq 0 ]; then
    # No java files to check.
    echo "runner: No .java files found to check." >&2
    echo 51 > "$SANDBOX_STATUS/tool-exit-code"
    # Write NOTHING into $SANDBOX_REPORTS as per HU-08
    exit 0
fi

# Run Checkstyle over the sources
# Note: We do NOT wrap this with `timeout`. Layer 1 already imposes the 55 s backstop, and the 20 s CPU brake is
# the container's ulimit (A1).
# Memory (03-aislamiento.md §4, A2): -XX:MaxRAMPercentage=75.0 gives a 384 MB heap on 512 MB, the minimum measured
# for the worst case; with the default 25% (128 MB) Checkstyle runs out. A JVM out of memory leaves a marker and ends
# the process, and the runner turns it into 43 (OUT_OF_MEMORY -> MEMORY_LIMIT), as java21-junit does.
# The marker is needed because Checkstyle's exit code is its violation count: no code, not 3 nor 128 + a signal,
# can be told apart from a count.
# Signals (03-aislamiento.md §5, A1): for the same reason, 137 or 152 from bash could be 137 or 152 violations as
# well as a SIGKILL or a SIGXCPU. A small perl
# wrapper (perl-base is part of the image) waits for the JVM and writes how it ended into TOOL_STATUS: "exit N" or
# "signal N". A signal is then reported as java21-pmd does: SIGKILL -> 137 (KILLED), any other -> the runner fails
# with 128 + N (INTERNAL_ERROR). SIGKILL covers both the cgroup OOM killer on native memory and the container's 20 s
# CPU brake (A1): with --ulimit cpu=20:20 (soft = hard) the kernel sends SIGKILL, not SIGXCPU. Only an "exit N" is Checkstyle's own code, returned raw.
# Disable slf4j-simple info logs to stderr so the user gets clean output
OOM_MARKER="$SANDBOX_STATUS/jvm-oom"
TOOL_STATUS="$SANDBOX_TMP/checkstyle-status"
perl -e '
    my $status_file = shift @ARGV;
    system { $ARGV[0] } @ARGV;
    my $w = $?;
    my $line = $w == -1 ? "exit 127" : ($w & 127) ? "signal " . ($w & 127) : "exit " . ($w >> 8);
    open(my $f, ">", $status_file) or exit 1;
    print $f "$line\n";
    close($f);
' "$TOOL_STATUS" java -XX:MaxRAMPercentage=75.0 \
    -XX:+ExitOnOutOfMemoryError \
    "-XX:OnOutOfMemoryError=touch $OOM_MARKER" \
    -Dorg.slf4j.simpleLogger.defaultLogLevel=error \
    -cp "$SANDBOX_LIBS/*" com.puppycrawl.tools.checkstyle.Main \
    -c "$CONFIG" -f xml -o "$SANDBOX_REPORTS/checkstyle-result.xml" \
    "${java_files[@]}"
WRAPPER_RC=$?

if [ -e "$OOM_MARKER" ]; then
    echo "runner: JVM out of memory error" >&2
    exit 43
fi

HOW="" CODE=""
if [ -f "$TOOL_STATUS" ]; then
    read -r HOW CODE < "$TOOL_STATUS"
fi

if [ "$HOW" = "exit" ]; then
    # Write Checkstyle's exit code to tool-exit-code
    echo "$CODE" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
elif [ "$HOW" = "signal" ] && [ "$CODE" = "9" ]; then
    # SIGKILL (OOM killer or CPU brake): supervisor emits KILLED and the worker tells MEMORY_LIMIT from INTERNAL_ERROR by oomKilled
    echo "runner: Checkstyle killed by SIGKILL" >&2
    exit 137
elif [ "$HOW" = "signal" ]; then
    # Another signal (SIGSEGV, SIGABRT, SIGXCPU if the soft CPU limit were below the hard one): runner error -> INTERNAL_ERROR
    echo "runner: Checkstyle terminated by signal ($((128 + CODE)))" >&2
    exit $((128 + CODE))
fi

# The wrapper itself did not finish (killed as well, or it could not write its status): runner error
echo "runner: Checkstyle ended without reporting how ($WRAPPER_RC)" >&2
if [ "$WRAPPER_RC" -ge 128 ]; then
    exit "$WRAPPER_RC"
fi
exit 1
