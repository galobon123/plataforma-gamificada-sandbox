#!/usr/bin/env bash
# Executable checks for the grading Jenkinsfile (HU-5.6-T2, Taiga checks 1-5).
#   PIPELINE_REPO_DIR=<checkout of tpi-grading-pipeline> .compose/jenkins/scripts/verify-jenkinsfile.sh
# Takes $PIPELINE_REPO_DIR/Jenkinsfile and runs it in a THROWAWAY pipeline job (jfverify-<pid>)
# that it creates through the REST API as admin and deletes on exit, with the same two
# parameters as grade.groovy (GRADER_JOB_ID string, GRADER_JOB_TOKEN password). The real `grade`
# job is never touched (it cannot clone the private repo without the real deploy key).
#
# Prerequisite: a Jenkins stack already running (compose project `sandbox-jenkins`, see
# .compose/jenkins/README.md) whose controller was configured from PIPELINE_REPO_DIR, with the
# agent image built. The script does not start nor stop the stack.
#
# Inputs (env): PIPELINE_REPO_DIR (required), JENKINS_HTTP_PORT (default 8081), SECRETS_DIR
# (default ../secrets, only admin-password is read), AGENT_IMAGE (default
# sandbox-jenkins-agent:local), AGENT_NET (default sandbox-jenkins-net).
# Secret values are never printed; curl reads credentials and the tokens from a stdin config.
#
# Check 2 needs a RUNNER_IMAGE without digest. It runs in its own throwaway job whose copy of the
# Jenkinsfile (the original file is untouched) gets a pipeline-level `environment { RUNNER_IMAGE }`
# line after the `agent` line. Nothing shared is modified: the controller's global environment keeps
# the real value, and a control build of the stock Jenkinsfile runs at the same time to prove it.
# (A job-level RUNNER_IMAGE build parameter does NOT work: the global node property wins.)
# The script changes no controller configuration at all; it only creates and deletes its own jobs.
# Check 3 asserts exit code 3 only when an https API answers; otherwise it records the exit code
# actually observed and prints a NOTE (PENDING for T7). It never passes by faking the API.
# Check 4 reuses verify-token-not-leaked.sh (HU-5.6-T11) with a short-lived admin API token.
# shellcheck disable=SC2317,SC2015,SC2016  # cleanup runs from the trap; patterns are literal on purpose
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
SECRETS_DIR="${SECRETS_DIR:-$here/../secrets}"
AGENT_IMAGE="${AGENT_IMAGE:-sandbox-jenkins-agent:local}"
AGENT_NET="${AGENT_NET:-sandbox-jenkins-net}"
JOB="jfverify-$$"
CTL="jfcontrol-$$"
NEG="jfnegative-$$"
URL="http://127.0.0.1:${JENKINS_HTTP_PORT:-8081}"
JF="${PIPELINE_REPO_DIR:-}/Jenkinsfile"

failures=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1${2:+: $2}"; failures=$((failures + 1)); }
finish() {
  if ((failures > 0)); then echo "$failures check(s) failed"; else echo "all checks passed"; fi
  exit $((failures > 0))
}

if [[ -z "${PIPELINE_REPO_DIR:-}" || ! -f "$JF" ]]; then
  fail "0 setup" "Jenkinsfile not found at '$JF' (set PIPELINE_REPO_DIR to the private repo checkout)"
  finish
fi

tmp="$(mktemp -d)"
jar="$tmp/cookies"
crumb_header=""
created_jobs=()
api_token_uuid=""
preexisting="$tmp/preexisting"
docker ps -aq --filter "ancestor=$AGENT_IMAGE" >"$preexisting" 2>/dev/null || : >"$preexisting"
# Agent containers created by THIS run: from the agent image, on the agent network, not in the
# snapshot above. Foreign agents are never touched.
own_agents() {
  docker ps -aq --filter "ancestor=$AGENT_IMAGE" --filter "network=$AGENT_NET" | { grep -vxFf "$preexisting" || true; }
}

# curl as admin: credentials (and CURL_EXTRA, config lines such as data-urlencode with token
# values) go through a stdin config, never argv. The cookie jar carries the crumb session.
admin_curl() {
  local cred
  cred="admin:$(cat "$SECRETS_DIR/admin-password" 2>/dev/null || true)"
  cred="${cred//\\/\\\\}"; cred="${cred//\"/\\\"}"
  { printf 'user = "%s"\n' "$cred"; printf '%s' "${CURL_EXTRA:-}"; } | curl -sSg -K - -b "$jar" -c "$jar" "$@"
}
jget() { admin_curl -m 20 "$URL$1"; }
jpost() { local path="$1"; shift; admin_curl -m 30 -X POST -H "$crumb_header" "$@" "$URL$path"; }

cleanup() {
  if [[ -s "$jar" ]]; then
    for j in "${created_jobs[@]}"; do jpost "/job/$j/doDelete" >/dev/null 2>&1 || true; done
    [[ -n "$api_token_uuid" ]] && CURL_EXTRA="data-urlencode = \"tokenUuid=$api_token_uuid\"" \
      jpost /user/admin/descriptorByName/jenkins.security.ApiTokenProperty/revoke >/dev/null 2>&1 || true
  fi
  own_agents 2>/dev/null | xargs -r docker rm -f >/dev/null 2>&1 || true
  rm -rf "$tmp"
  return 0
}
trap cleanup EXIT

wait_build() { # job number -> SUCCESS/FAILURE/... or TIMEOUT
  local j
  for _ in $(seq 1 150); do
    j="$(jget "/job/$1/$2/api/json?tree=building,result" 2>/dev/null || true)"
    if [[ -n "$j" && "$(jq -r '.building' <<<"$j" 2>/dev/null)" == false ]]; then jq -r '.result' <<<"$j"; return 0; fi
    sleep 2
  done
  echo TIMEOUT
}
# trigger JOBNAME JOB_ID TOKEN -> sets $n (build number)
trigger() {
  n="$(jget "/job/$1/api/json?tree=nextBuildNumber" | jq -r '.nextBuildNumber')"
  CURL_EXTRA="data-urlencode = \"GRADER_JOB_ID=$2\"
data-urlencode = \"GRADER_JOB_TOKEN=$3\"
" jpost "/job/$1/buildWithParameters" -o /dev/null
}
# collect JOBNAME N -> sets $result, $log
collect() {
  result="$(wait_build "$1" "$2")"
  log="$(jget "/job/$1/$2/consoleText" 2>/dev/null || true)"
}
# run_build JOB_ID TOKEN -> sets $n, $result, $log (on the main throwaway job)
run_build() { trigger "$JOB" "$1" "$2"; collect "$JOB" "$n"; }
rnd() { od -An -N8 -tx1 /dev/urandom | tr -d ' \n'; }

# ---------------------------------------------------------------- check 5: static text checks
# Groovy outside the ''' blocks and outside // comments.
groovy_only="$(awk '/\x27\x27\x27/ {n = gsub(/\x27\x27\x27/, "&"); if (n % 2) inblock = !inblock; next} !inblock && !/^[[:space:]]*\/\// {print}' "$JF")"
shell_blocks="$(awk '/\x27\x27\x27/ {n = gsub(/\x27\x27\x27/, "&"); if (n % 2) inblock = !inblock; next} inblock {print}' "$JF")"
first_lines="$(awk '/\x27\x27\x27/ {n = gsub(/\x27\x27\x27/, "&"); if (n % 2) {inblock = !inblock; want = inblock; next}} want && NF {print; want = 0}' "$JF" | sed 's/^[[:space:]]*//' | sort -u)"
static_ok=1
sfail() { static_ok=0; fail "5 static" "$1"; }
grep -qE 'set -[a-zA-Z]*x' "$JF" && sfail "set -x found"
[[ "$first_lines" == "set +x" ]] || sfail "every sh block must start with 'set +x' (got: ${first_lines//$'\n'/ | })"
grep -qE '\bsh[[:space:]]*\(?[[:space:]]*"' "$JF" && sfail "sh step with a double-quoted Groovy string"
grep -q 'GRADER_JOB_TOKEN' <<<"$groovy_only" && sfail "GRADER_JOB_TOKEN referenced in Groovy (read it from the environment inside the sh)"
grep -qE '(echo|printf|println|print)[^|]*GRADER_JOB_TOKEN[^|]*$' <<<"$shell_blocks$groovy_only" && sfail "token printed"
grep -qE "ExitOnOutOfMemoryError" <<<"$shell_blocks" && grep -qE "^[[:space:]]*exec java -XX:\+ExitOnOutOfMemoryError -cp '/opt/agent/lib/\*' ar\.edu\.utn\.frc\.tup\.p4\.agent\.AgentMain$" <<<"$shell_blocks" \
  || sfail "missing the 'exec java ... AgentMain' entrypoint line"
for pat in "agent { label 'grader' }" "timeout(time: 10, unit: 'MINUTES')" 'timestamps()' 'skipDefaultCheckout(true)' \
           'disableResume()' "logRotator(numToKeepStr: '500', daysToKeepStr: '30')" "timeout(time: 1, unit: 'MINUTES')" \
           "timeout(time: 5, unit: 'MINUTES')" 'cleanWs()' 'post {' 'always {' 'run-*' 'currentBuild.displayName = "job-${GRADER_JOB_ID}"'; do
  grep -qF -- "$pat" <<<"$groovy_only$shell_blocks" || sfail "missing: $pat"
done
# Regression guard: the script must never mutate shared controller configuration.
grep -qE 'script''Text|global''NodeProperties|EnvironmentVariables''NodeProperty' "${BASH_SOURCE[0]}" \
  && sfail "this script must not change shared controller configuration (no script console, no global node properties)"
if git -C "$here" ls-files | grep -qi '^\(.*/\)\?Jenkinsfile$'; then sfail "a Jenkinsfile is tracked in tpi-sandbox"; fi
((static_ok)) && pass "5 static: no set -x, 'set +x' first in each sh, single-quoted sh, no Groovy token, options and timeouts as in the spec"

# ---------------------------------------------------------------- runtime: Jenkins must be up
for tool in curl jq docker; do command -v "$tool" >/dev/null || { fail "0 setup" "$tool is required"; finish; }; done
if ! jget /login >/dev/null 2>&1 || ! crumb="$(jget /crumbIssuer/api/json 2>/dev/null)" \
   || ! crumb_header="$(jq -er '"\(.crumbRequestField): \(.crumb)"' <<<"$crumb" 2>/dev/null)"; then
  fail "0 setup" "no Jenkins at $URL or admin login rejected (start the stack, see the README)"
  finish
fi

# ---------------------------------------------------------------- check 1: lint
lint="$(jpost /pipeline-model-converter/validate -F "jenkinsfile=<$JF" 2>&1 || true)"
if grep -q 'successfully validated' <<<"$lint"; then pass "1 lint: ${lint//$'\n'/ }"; else fail "1 lint" "${lint//$'\n'/ }"; fi

# Throwaway jobs.
if grep -qF ']]>' "$JF"; then fail "0 setup" "the Jenkinsfile contains ']]>'"; finish; fi
# create_job NAME FILE: pipeline job running FILE, with the same two parameters as grade.groovy.
create_job() {
  {
    cat <<'XML1'
<flow-definition><keepDependencies>false</keepDependencies>
<properties><hudson.model.ParametersDefinitionProperty><parameterDefinitions>
<hudson.model.StringParameterDefinition><name>GRADER_JOB_ID</name><defaultValue></defaultValue></hudson.model.StringParameterDefinition>
<hudson.model.PasswordParameterDefinition><name>GRADER_JOB_TOKEN</name><defaultValue></defaultValue></hudson.model.PasswordParameterDefinition>
</parameterDefinitions></hudson.model.ParametersDefinitionProperty></properties>
<definition class="org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition"><sandbox>true</sandbox><script><![CDATA[
XML1
    cat "$2"
    printf ']]></script></definition></flow-definition>\n'
  } >"$tmp/job.xml"
  code="$(jpost "/createItem?name=$1" -H 'Content-Type: application/xml' --data-binary "@$tmp/job.xml" -o /dev/null -w '%{http_code}' || true)"
  [[ "$code" == 200 ]] || { fail "0 setup: create throwaway job $1" "HTTP $code"; finish; }
}
created_jobs=("$JOB" "$CTL" "$NEG")
create_job "$JOB" "$JF"
create_job "$CTL" "$JF"
# Copy for check 2: RUNNER_IMAGE overridden for this job only.
bad_image="registry.invalid/runner:latest"
awk -v img="$bad_image" '{print} /^[[:space:]]*agent \{ label \x27grader\x27 \}$/ {print "    environment { RUNNER_IMAGE = \x27" img "\x27 }"}' "$JF" >"$tmp/Jenkinsfile.neg"
grep -qF "RUNNER_IMAGE = '$bad_image'" "$tmp/Jenkinsfile.neg" || { fail "0 setup" "could not inject the job-scoped RUNNER_IMAGE after the agent line"; finish; }
create_job "$NEG" "$tmp/Jenkinsfile.neg"

# ---------------------------------------------------------------- check 2: RUNNER_IMAGE without digest
# Read-only export of the controller configuration, only to learn the API URL for check 3.
api_base="$(jpost /configuration-as-code/export 2>/dev/null | awk '/key: "GRADER_API_BASE_URL"/ {getline; gsub(/.*value: "|"$/, ""); print; exit}' || true)"
canary2="CANARY2-$(rnd).aaa.bbb"
# Isolation proof: a control build of the stock Jenkinsfile (real RUNNER_IMAGE) runs at the same time.
trigger "$CTL" 123 "CANARY0-$(rnd).aaa.bbb"; ctl_n="$n"
trigger "$NEG" 123 "$canary2"; n_neg="$n"
collect "$CTL" "$ctl_n"; ctl_result="$result"; ctl_log="$log"
collect "$NEG" "$n_neg"; n="$n_neg"
if [[ "$result" == FAILURE ]] && grep -q 'RUNNER_IMAGE' <<<"$log" && ! grep -qF "$bad_image" <<<"$log" \
   && ! grep -qF "$canary2" <<<"$log" && grep -q 'Stage "Run agent" skipped due to earlier failure' <<<"$log"; then
  pass "2 RUNNER_IMAGE without digest: build #$n fails in stage 1, names the variable, no value, no token, agent stage not run"
else
  fail "2 RUNNER_IMAGE without digest" "result=$result named_variable=$(grep -c 'RUNNER_IMAGE' <<<"$log") value_leaked=$(grep -cF "$bad_image" <<<"$log") token_leaked=$(grep -cF "$canary2" <<<"$log") agent_stage_skipped=$(grep -c 'Stage "Run agent" skipped' <<<"$log")"
fi

if grep -q 'Inputs validated\.' <<<"$ctl_log"; then
  pass "2b isolation: the control build #$ctl_n (real RUNNER_IMAGE, same time) passed stage 1"
else
  fail "2b isolation" "the control build #$ctl_n did not pass stage 1 (result $ctl_result): the negative case leaked into another build"
fi

# ---------------------------------------------------------------- check 3: unknown job id
reach="$(curl -sS -m 8 -o /dev/null -w '%{http_code}' "$api_base" 2>/dev/null || true)"
run_build 999999999999999999 "aaa$(rnd).bbb.ccc"
rc="$(grep -o 'script returned exit code [0-9]*' <<<"$log" | tail -1 | grep -o '[0-9]*$' || true)"
agent_line="$(grep -m1 'grader-agent:' <<<"$log" | sed 's/^[^g]*//' || true)"
if [[ "$api_base" == https://* && "$reach" != 000 && -n "$reach" ]]; then
  if [[ "$rc" == 3 && "$result" == FAILURE ]]; then
    pass "3 unknown GRADER_JOB_ID against a reachable https API: exit 3 (EXIT_MANIFEST_ERROR), build red"
  else
    fail "3 unknown GRADER_JOB_ID" "exit code '${rc:-none}', result $result, want 3 and FAILURE"
  fi
else
  if [[ "$result" == FAILURE ]]; then
    echo "NOTE 3 no https Sandbox API reachable from here (HTTP '$reach'); against that unreachable API the agent exited with code '${rc:-none}' and the build is $result. ${agent_line:+Agent said: $agent_line. }Exit 3 for an UNKNOWN job on a reachable API is PENDING for T7"
  else
    fail "3 build against an unreachable API" "result $result (want a red build), exit code '${rc:-none}'"
  fi
fi

# ---------------------------------------------------------------- check 4: canary token (HU-5.6-T11)
tok="$(jpost /user/admin/descriptorByName/jenkins.security.ApiTokenProperty/generateNewToken \
  -d "newTokenName=jfverify-$$" 2>/dev/null || true)"
api_token_uuid="$(jq -r '.data.tokenUuid // empty' <<<"$tok" 2>/dev/null || true)"
api_token="$(jq -r '.data.tokenValue // empty' <<<"$tok" 2>/dev/null || true)"
if [[ -z "$api_token" ]]; then
  fail "4 canary token" "could not create the admin API token the T11 script needs"
else
  if out="$(JENKINS_USER=admin JENKINS_API_TOKEN="$api_token" AGENT_FILTER="ancestor=$AGENT_IMAGE" \
      EXTRA_PARAMS="GRADER_JOB_ID=123" TIMEOUT_SECONDS=300 "$here/verify-token-not-leaked.sh" "$URL/job/$JOB" 2>&1)"; then
    pass "4 canary token not in consoleText, agent logs nor runner inspect: $(tail -1 <<<"$out")"
  else
    fail "4 canary token" "$(tail -3 <<<"$out" | paste -sd' ' -)"
  fi
fi

finish
