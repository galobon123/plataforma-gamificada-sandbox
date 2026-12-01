#!/usr/bin/env bash
# Entrypoint of the java21-pmd analysis image: "overloaded classes" over the student's *.java files.
# Contract and limits: images/java21-pmd/README.md. The image only reports; it never decides a grade.
#
# Usage: analyze.sh [--student DIR] [--output DIR] [--max-methods N] [--max-class-lines N]
# Writes OUTPUT/pmd-report.xml (PMD's own report) and OUTPUT/analysis-summary.json.
# Exit code: 0 = tool_status ok (PMD ran and reported), 1 = tool_status error (reason in the summary).

set -uo pipefail

PMD_HOME="${PMD_HOME:-/libs/pmd}"
PMD_VERSION="${PMD_VERSION:-unknown}"
WORK_DIR=/work
DEFAULT_WALL_SECONDS=20
MAX_WALL_SECONDS=600
DEFAULT_MAX_METHODS=20
DEFAULT_MAX_CLASS_LINES=300
MAX_METHODS_CEILING=1000
MAX_CLASS_LINES_CEILING=100000

# Wall-clock budget of PMD. Only the container environment (set by the agent) can change it, never the student's files or
# the CLI; an invalid value falls back to the default, it is not an error. It backs up the CPU brake: a PMD that hangs
# without using CPU would otherwise leave no summary at all.
wall_seconds=$DEFAULT_WALL_SECONDS
student=/input
output=/output
max_methods=$DEFAULT_MAX_METHODS
max_class_lines=$DEFAULT_MAX_CLASS_LINES
files_analysed=0
pmd_rc=null

# Writes the summary and exits. $1 = error code ("" for ok), $2 = detail (sanitised: never raw student or caller text).
finish() {
    local code="$1" detail="${2:-}" status=ok exit_code=0 error=null error_detail=null limits
    if [ -n "$code" ]; then
        status=error
        exit_code=1
        error="\"$code\""
        detail=$(printf '%s' "$detail" | tr -cd 'A-Za-z0-9 ._:=,/-' | cut -c1-120)
        error_detail="\"$detail\""
        rm -f "$output/pmd-report.xml" 2> /dev/null
    fi
    limits="\"max_methods\":$max_methods,\"max_class_lines\":$max_class_lines"
    printf '{"tool_status":"%s","error":%s,"error_detail":%s,"files_analysed":%s,"pmd_exit_code":%s,"pmd_version":"%s",%s}\n' \
        "$status" "$error" "$error_detail" "$files_analysed" "$pmd_rc" "$PMD_VERSION" "$limits" \
        > "$output/analysis-summary.json" || { echo "analyze: cannot write $output/analysis-summary.json" >&2; exit 3; }
    exit "$exit_code"
}

# Strict positive integer in 1..$2 (no sign, no leading zero, no decimals).
valid_int() { [[ "$1" =~ ^[1-9][0-9]{0,8}$ ]] && [ "$1" -le "$2" ]; }

bad_args=""
seen=" "
if valid_int "${PMD_WALL_TIMEOUT_SECONDS:-}" "$MAX_WALL_SECONDS"; then wall_seconds="$PMD_WALL_TIMEOUT_SECONDS"; fi
while [ $# -gt 0 ]; do
    opt="$1"
    case "$opt" in
        --student | --output | --max-methods | --max-class-lines) ;;
        *) bad_args="unknown argument"; break ;;
    esac
    if [ $# -lt 2 ]; then bad_args="missing value for $opt"; break; fi
    case "$seen" in *" $opt "*) bad_args="repeated argument $opt"; break ;; esac
    seen="$seen$opt "
    case "$opt" in
        --student) student="$2" ;;
        --output) output="$2" ;;
        --max-methods) max_methods="$2" ;;
        --max-class-lines) max_class_lines="$2" ;;
    esac
    shift 2
done

if [ ! -d "$output" ] || [ ! -w "$output" ]; then
    echo "analyze: output directory is missing or not writable" >&2
    exit 3
fi
rm -f "$output/pmd-report.xml" "$output/analysis-summary.json"

if [ -z "$bad_args" ]; then
    if ! valid_int "$max_methods" "$MAX_METHODS_CEILING"; then bad_args="--max-methods must be an integer in 1..$MAX_METHODS_CEILING"; fi
    if ! valid_int "$max_class_lines" "$MAX_CLASS_LINES_CEILING"; then bad_args="--max-class-lines must be an integer in 1..$MAX_CLASS_LINES_CEILING"; fi
    if [ ! -d "$student" ]; then bad_args="--student is not a directory"; fi
fi
if [ -n "$bad_args" ]; then
    # The limits may be garbage: never echo them back.
    max_methods=null
    max_class_lines=null
    finish invalid_arguments "$bad_args"
fi

student=$(realpath -e "$student")

# Only *.java regular files (symlinks are skipped); everything else in the student's tree is ignored, never read as config.
list="$WORK_DIR/files.txt"
: > "$list"
while IFS= read -r -d '' f; do
    case "$f" in *$'\n'*) finish unsupported_file_name "a .java path contains a newline" ;; esac
    printf '%s\n' "$f" >> "$list"
    files_analysed=$((files_analysed + 1))
done < <(find "$student" -type f -name '*.java' -print0 | sort -z)
if [ "$files_analysed" -eq 0 ]; then finish no_java_sources "no .java files under the student directory"; fi

# The ruleset is owned by the image. Only the two validated integers are interpolated.
ruleset="$WORK_DIR/ruleset.xml"
cat > "$ruleset" <<RULES
<?xml version="1.0" encoding="UTF-8"?>
<ruleset name="OverloadedClasses" xmlns="http://pmd.sourceforge.net/ruleset/2.0.0">
    <description>Overloaded classes: GodClass, TooManyMethods and ExcessiveClassLength</description>
    <rule ref="category/java/design.xml/GodClass"/>
    <rule ref="category/java/design.xml/TooManyMethods">
        <properties>
            <property name="maxmethods" value="$max_methods"/>
        </properties>
    </rule>
    <rule name="ExcessiveClassLength" language="java" class="net.sourceforge.pmd.lang.rule.xpath.XPathRule"
          message="The class body has more than $max_class_lines lines">
        <description>Lines of the class body, braces, comments and blank lines included, above the limit.</description>
        <priority>3</priority>
        <properties>
            <property name="xpath">
                <value>//ClassDeclaration[ClassBody[@EndLine - @BeginLine + 1 &gt; $max_class_lines]]</value>
            </property>
        </properties>
    </rule>
</ruleset>
RULES

# JVM: heap is 75% of the container memory; an OutOfMemoryError leaves a marker and ends the process.
# --show-suppressed: // NOPMD and @SuppressWarnings still come back, as suppressedviolation.
oom_marker="$WORK_DIR/jvm-oom"
timeout --kill-after=2 "$wall_seconds" java -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError "-XX:OnOutOfMemoryError=touch $oom_marker" \
    -Djava.io.tmpdir="$WORK_DIR" -Dfile.encoding=UTF-8 \
    -cp "$PMD_HOME/conf:$PMD_HOME/lib/*" net.sourceforge.pmd.cli.PmdCli check \
    --no-cache --no-progress --show-suppressed --use-version java-21 --encoding UTF-8 \
    -R "$ruleset" -f xml -r "$output/pmd-report.xml" --file-list "$list" 2> "$WORK_DIR/pmd.stderr"
rc=$?
pmd_rc=$rc

if [ -e "$oom_marker" ]; then finish pmd_out_of_memory "the JVM ran out of memory"; fi
# timeout(1) exits 124 when the wall-clock budget ran out (SIGTERM first, SIGKILL 2 s later).
if [ "$rc" -eq 124 ]; then finish pmd_timeout "PMD exceeded the ${wall_seconds}s wall-clock budget"; fi
# --ulimit cpu=N:N and the cgroup OOM killer both end the JVM with SIGKILL (137); other signals are >128 too.
if [ "$rc" -ge 128 ]; then finish pmd_killed "PMD was ended by a signal"; fi
if [ "$rc" -ne 0 ] && [ "$rc" -ne 4 ] && [ "$rc" -ne 5 ]; then finish pmd_failed "PMD exit code $rc"; fi
if [ ! -s "$output/pmd-report.xml" ]; then finish pmd_failed "PMD wrote no report"; fi
if [ "$rc" -eq 5 ] || grep -qE '^[[:space:]]*<(config)?error[ >]' "$output/pmd-report.xml" \
    || grep -q 'Exception while initializing rule' "$WORK_DIR/pmd.stderr"; then
    finish pmd_processing_errors "PMD reported errors or could not apply a rule"
fi
finish ""
