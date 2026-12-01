#!/usr/bin/env bash
# Skeleton of the trusted runner script of a supervised image. The agent sends it on stdin; supervisor.sh runs it with
# bash (/work is noexec), from $SANDBOX_IN, with stdin on /dev/null and a 55 s wall backstop.
# Contract (images/common/supervisor.sh):
#   $SANDBOX_IN       bundle (current directory)      $SANDBOX_REPORTS  report folder sent back to the agent
#   $SANDBOX_TMP      scratch                         $SANDBOX_STATUS   tool-exit-code goes here
#   $SANDBOX_LIBS     what the image installed        $SANDBOX_MEM_MB   container memory, to size the heap
# Exit codes: 0 FINISHED, 42 COMPILE_TIMEOUT, 43 OUT_OF_MEMORY, 44 CPU_LIMIT, 45 WALL_LIMIT; anything else is a failure
# of the platform (LAYER2_ERROR, or KILLED for 137). A mistake of the student exits 0 with a tool-exit-code.
# The phase clocks below, with their kill margins, must add up to less than 55 s.
# To honor the timeout of the profile, declare a budget variable in run/SupervisedJob.RuntimeKind: the agent exports it
# (seconds) and every phase shares one deadline, as images/dotnet10-mstest does with $SANDBOX_DOTNET_SECONDS.
# timeout exits 124 when its clock fires, or 137 when it had to escalate to SIGKILL: a 137 is the clock only if the
# phase lasted that long, otherwise it is the memory of the student (cgroup OOM killer).
set -uo pipefail
cd "$SANDBOX_IN" || exit 70
export HOME="$SANDBOX_TMP" TMPDIR="$SANDBOX_TMP"

# Fill in for the tool: the commands as arrays, the report the test command writes and what the tool prints when the
# code of the student does not compile, with the tool-exit-code that marks it for the agent.
PREPARE_COMMAND=(false)
TEST_COMMAND=(false)
REPORT_NAME=report.xml
STUDENT_ERROR_PATTERN='^STUDENT ERROR PATTERN$'
STUDENT_ERROR_TOOL_EXIT_CODE=81
PREPARE_SECONDS=10
TEST_SECONDS=20

# Phase 1: prepare (syntax check, restore, build). Its own wall clock; never runs the student's tests.
started=$SECONDS
timeout --kill-after=2s "${PREPARE_SECONDS}s" "${PREPARE_COMMAND[@]}" > "$SANDBOX_TMP/prepare.log" 2>&1
prepare_rc=$?
cat "$SANDBOX_TMP/prepare.log"
[ "$prepare_rc" -eq 124 ] && exit 42
[ "$prepare_rc" -eq 137 ] && [ $(( SECONDS - started )) -ge "$PREPARE_SECONDS" ] && exit 42
[ "$prepare_rc" -eq 137 ] && exit 43
[ "$prepare_rc" -eq 152 ] && exit 44
if [ "$prepare_rc" -ne 0 ]; then
    # Tell a mistake of the student (it does not compile, its project does not restore) from a failure of ours by
    # what the tool printed; only the second one may end as a platform error.
    if grep -Eq "$STUDENT_ERROR_PATTERN" "$SANDBOX_TMP/prepare.log"; then
        printf '%s\n' "$STUDENT_ERROR_TOOL_EXIT_CODE" > "$SANDBOX_STATUS/tool-exit-code"
        exit 0
    fi
    exit 70
fi

# Phase 2: tests, with the CPU budget of the student (SIGXCPU is 152) and a wall clock. The report goes to
# $SANDBOX_REPORTS/$REPORT_NAME, the name the agent declares in run/SupervisedJob.RuntimeKind.
started=$SECONDS
(
    ulimit -c 0
    ulimit -S -t 10
    exec timeout --kill-after=2s "${TEST_SECONDS}s" "${TEST_COMMAND[@]}"
)
test_rc=$?
[ "$test_rc" -eq 124 ] && exit 45
[ "$test_rc" -eq 137 ] && [ $(( SECONDS - started )) -ge "$TEST_SECONDS" ] && exit 45
[ "$test_rc" -eq 137 ] && exit 43
[ "$test_rc" -eq 152 ] && exit 44
printf '%s\n' "$test_rc" > "$SANDBOX_STATUS/tool-exit-code"
# An exit code alone proves nothing ran. Exit 70 is LAYER2_ERROR, which the agent answers as runner_failed;
# results_missing is only for a script that exits 0 without leaving a report.
[ -s "$SANDBOX_REPORTS/$REPORT_NAME" ] || exit 70
exit 0
