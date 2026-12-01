#!/usr/bin/env bash
# Checks that the per-job token never leaks (HU-5.6-T11).
#
# Launches one build of a Jenkins job with a canary GRADER_JOB_TOKEN and fails
# if the canary shows up in:
#   - the console of the build (consoleText),
#   - the docker logs of the ephemeral agent container,
#   - docker inspect of the runner container while it runs
#     (Config.Env, HostConfig, Config.Labels).
#
# Usage: verify-token-not-leaked.sh <build-url>
#   <build-url>  URL of the job whose build is launched, absolute or relative to
#                JENKINS_URL (e.g. job/grading).
#
# Environment:
#   JENKINS_URL        base URL of Jenkins; required when <build-url> is relative
#   JENKINS_USER       user for the Jenkins API (required)
#   JENKINS_API_TOKEN  API token of that user (required; an API token skips the CSRF crumb)
#   AGENT_FILTER       docker ps --filter value matching the ephemeral agent
#                      containers (required, e.g. label=jenkins.agent=grading)
#   RUNNER_FILTER      docker ps --filter value matching the runner containers
#                      (default: label=sandbox.component=grader-agent, set by RunnerSpec)
#   EXTRA_PARAMS       more build parameters, as name=value pairs separated by '&'
#   REQUIRE_RUNNER     1 to fail when no runner container was observed (default 0).
#                      It cannot pass with the canary: the api answers 401 to the
#                      canary before the runner starts. It needs a valid test token,
#                      which is out of scope here (T7).
#   TIMEOUT_SECONDS    how long to wait for the build (default 900)
#   POLL_SECONDS       how often to look at the containers (default 1)
#
# Assumptions (to confirm in T7, with the Jenkinsfile of T2 and the agents of HU-5.7-T3):
#   - The job takes GRADER_JOB_TOKEN as a (password) build parameter.
#   - The docker CLI here reaches the daemon that runs the agent and runner
#     containers (honour DOCKER_HOST/DOCKER_CONTEXT if needed).
#   - The canary has the JWT shape, so the agent accepts it, but the API rejects
#     it (401); the runner only starts if the job gets past the manifest some
#     other way. Without REQUIRE_RUNNER=1 a run with no runner is reported in the
#     final message ("runner not observed"), not failed.
#   - Agent containers may be removed when the build ends, so their logs are
#     copied on every poll.
#
# Exit codes: 0 no leak, 1 leak found (or no runner with REQUIRE_RUNNER=1),
# 2 usage, environment or any unexpected error. On a non-zero exit the evidence
# directory is kept and its path printed.
set -Eeuo pipefail

die() {
    echo "verify-token-not-leaked: $*" >&2
    exit 2
}
# Any command that fails outside die (e.g. curl -f) exits 2, not its own code;
# -E makes functions and subshells inherit this trap.
trap 'echo "verify-token-not-leaked: unexpected failure (exit $?) near line $LINENO" >&2; exit 2' ERR

[[ $# -eq 1 ]] || die "usage: $0 <build-url>"
for name in JENKINS_USER JENKINS_API_TOKEN AGENT_FILTER; do
    [[ -n "${!name:-}" ]] || die "$name is required"
done
RUNNER_FILTER="${RUNNER_FILTER:-label=sandbox.component=grader-agent}"
REQUIRE_RUNNER="${REQUIRE_RUNNER:-0}"
TIMEOUT_SECONDS="${TIMEOUT_SECONDS:-900}"
POLL_SECONDS="${POLL_SECONDS:-1}"
for tool in curl jq docker od; do
    command -v "$tool" >/dev/null || die "$tool is required"
done

job_url="$1"
if [[ "$job_url" != http://* && "$job_url" != https://* ]]; then
    [[ -n "${JENKINS_URL:-}" ]] || die "JENKINS_URL is required for a relative <build-url>"
    job_url="${JENKINS_URL%/}/${job_url#/}"
fi
job_url="${job_url%/}"

canary="CANARY-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n').aaa.bbb"
evidence=""
keep_evidence() {
    local rc=$?
    [[ -n "$evidence" ]] || return 0
    if ((rc == 0)); then
        rm -rf "$evidence"
    else
        echo "verify-token-not-leaked: evidence kept in $evidence" >&2
    fi
}
trap keep_evidence EXIT
evidence="$(mktemp -d)"

# The credentials go through a config on stdin, so they never appear in ps;
# \ and " inside the quoted value must be escaped.
jenkins() {
    local cred="$JENKINS_USER:$JENKINS_API_TOKEN"
    cred="${cred//\\/\\\\}"; cred="${cred//\"/\\\"}"
    printf 'user = "%s"\n' "$cred" | curl -fsS -K - "$@"
}

# Reads <jq filter> from <url>; a failed query or an empty/null answer is retried
# a few times and then aborts (exit 2), so it is never mistaken for a value.
query() {
    local value
    for _ in 1 2 3 4 5; do
        if value="$(jenkins "$2" | jq -c "$1")" && [[ -n "$value" && "$value" != null ]]; then
            printf '%s\n' "$value"
            return 0
        fi
        sleep "$POLL_SECONDS"
    done
    die "could not read $1 from $2 after 5 attempts"
}

params=(--data-urlencode "GRADER_JOB_TOKEN=$canary")
if [[ -n "${EXTRA_PARAMS:-}" ]]; then
    IFS='&' read -r -a extra <<<"$EXTRA_PARAMS"
    for pair in "${extra[@]}"; do
        params+=(--data-urlencode "$pair")
    done
fi

echo "Launching $job_url with a canary token"
queue_url="$(jenkins -X POST -D - -o /dev/null "${params[@]}" "$job_url/buildWithParameters" \
    | tr -d '\r' | awk 'tolower($1) == "location:" {print $2}')"
[[ -n "$queue_url" ]] || die "Jenkins did not return a queue item"

deadline=$((SECONDS + TIMEOUT_SECONDS))
build_url=""
while [[ -z "$build_url" ]]; do
    ((SECONDS < deadline)) || die "the build did not leave the queue in ${TIMEOUT_SECONDS}s"
    item="$(query . "${queue_url%/}/api/json")" || exit 2
    [[ "$(jq -r '.cancelled // false' <<<"$item")" != true ]] || die "the queue item was cancelled: $queue_url"
    build_url="$(jq -r '.executable.url // empty' <<<"$item")"
    [[ -n "$build_url" ]] || sleep "$POLL_SECONDS"
done
build_url="${build_url%/}"
echo "Build: $build_url"

# Copies what each container exposes while it still exists. The ids are read
# into variables first: a for over $(docker ps) ignores a failing daemon.
snapshot() {
    local id agents runners
    agents="$(docker ps -aq --filter "$AGENT_FILTER")"
    runners="$(docker ps -q --filter "$RUNNER_FILTER")"
    for id in $agents; do
        docker logs "$id" >"$evidence/agent-$id.log" 2>&1 || true
    done
    for id in $runners; do
        docker inspect --format '{{json .Config.Env}} {{json .HostConfig}} {{json .Config.Labels}}' "$id" \
            >"$evidence/runner-$id.json" 2>/dev/null || true
    done
}

while :; do
    ((SECONDS < deadline)) || die "the build did not end in ${TIMEOUT_SECONDS}s"
    snapshot
    building="$(query .building "$build_url/api/json")" || exit 2
    [[ "$building" == false ]] && break
    [[ "$building" == true ]] || die "unexpected building value: $building"
    sleep "$POLL_SECONDS"
done
snapshot
result="$(query .result "$build_url/api/json")" || exit 2
echo "Build result: ${result//\"/}"
jenkins "$build_url/consoleText" >"$evidence/console.txt"

leaks=0
check() {
    local what="$1" file="$2"
    if grep -qF -- "$canary" "$file"; then
        echo "LEAK: the canary appears in $what" >&2
        leaks=1
    else
        echo "ok: $what"
    fi
}

check "the build console" "$evidence/console.txt"
shopt -s nullglob
agent_logs=("$evidence"/agent-*.log)
runner_inspects=("$evidence"/runner-*.json)
((${#agent_logs[@]} > 0)) || die "no agent container matched AGENT_FILTER=$AGENT_FILTER"
echo "Observed ${#agent_logs[@]} agent container(s) and ${#runner_inspects[@]} runner container(s)"
for file in "${agent_logs[@]}"; do
    check "the logs of agent ${file##*/agent-}" "$file"
done
for file in "${runner_inspects[@]}"; do
    check "docker inspect of runner ${file##*/runner-}" "$file"
done
scope="console, agent logs and runner inspect were checked"
if ((${#runner_inspects[@]} == 0)); then
    scope="runner not observed: only console and agent logs were checked (RUNNER_FILTER=$RUNNER_FILTER)"
fi

if ((leaks)); then
    echo "FAIL: the per-job token leaked ($scope)" >&2
    exit 1
fi
if ((${#runner_inspects[@]} == 0)) && [[ "$REQUIRE_RUNNER" == 1 ]]; then
    echo "FAIL: REQUIRE_RUNNER=1 and the $scope. With the canary the api answers 401" \
        "before the runner starts, so this needs a valid test token (T7)." >&2
    exit 1
fi
echo "PASS: the canary did not leak ($scope)"
