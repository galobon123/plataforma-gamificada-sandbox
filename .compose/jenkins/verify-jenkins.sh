#!/usr/bin/env bash
# Executable checks for the Jenkins controller (HU-5.6-T12, Taiga tests 1-5).
#   .compose/jenkins/verify-jenkins.sh [--reset]
# GRADER_API_BASE_URL must be set (env or JENKINS_ENV_FILE) or compose refuses to render; a
# placeholder is enough here, e.g. https://sandbox.example.invalid/api/sandbox/public.
# Inputs (env): JENKINS_URL (default http://127.0.0.1:8081), JENKINS_COMPOSE_FILE,
# JENKINS_ENV_FILE (optional --env-file), SECRETS_DIR (admin-password, dispatcher-password),
# DISPATCHER_API_TOKEN (optional; otherwise sandbox-dispatcher generates its own token with the
# generateNewToken REST call, equivalent to the /user/sandbox-dispatcher/security UI step; admin
# cannot do it for another user unless -Djenkins.security.ApiTokenProperty.adminCanGenerateNewTokens).
# A token generated here is revoked before the script exits.
# --reset also runs check 5: down, remove jenkins_home, up, and `grade` must be back.
# Secret values are never printed; curl reads credentials from stdin, not argv.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
JENKINS_URL="${JENKINS_URL:-http://127.0.0.1:8081}"
JENKINS_COMPOSE_FILE="${JENKINS_COMPOSE_FILE:-$here/../docker-compose.jenkins.yml}"
SECRETS_DIR="${SECRETS_DIR:-$here/secrets}"
compose=(docker compose -f "$JENKINS_COMPOSE_FILE")
[[ -n "${JENKINS_ENV_FILE:-}" ]] && compose+=(--env-file "$JENKINS_ENV_FILE")

failures=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1${2:+: $2}"; failures=$((failures + 1)); }
secret() { cat "$SECRETS_DIR/$1" 2>/dev/null || true; }

# curl as <user> with <password>; credentials go through a stdin config file, where
# \ and " inside the quoted value must be escaped.
curl_as() {
  local cred="$1:$2"; shift 2
  cred="${cred//\\/\\\\}"; cred="${cred//\"/\\\"}"
  printf 'user = "%s"\n' "$cred" | curl -sS -K - "$@"
}
code_as() { curl_as "$1" "$2" -o /dev/null -w '%{http_code}' "${@:3}" || true; }

# Polls health while the container is created or running; a missing, exited, dead,
# restarting or unhealthy container fails at once. Prints the reason on failure.
wait_healthy() {
  local id state health
  for _ in $(seq 1 60); do
    id="$("${compose[@]}" ps -aq jenkins 2>/dev/null || true)"
    [[ -z "$id" ]] && { echo "jenkins container not created (run up -d first)"; return 1; }
    state="$(docker inspect -f '{{.State.Status}}' "$id" 2>/dev/null || true)"
    [[ "$state" =~ ^(exited|dead|restarting)$ || -z "$state" ]] && { echo "jenkins container is ${state:-unknown}"; return 1; }
    health="$(docker inspect -f '{{.State.Health.Status}}' "$id" 2>/dev/null || true)"
    [[ "$health" == healthy ]] && return 0
    [[ "$health" == unhealthy ]] && { echo "jenkins container is unhealthy"; return 1; }
    sleep 5
  done
  echo "jenkins not healthy after 300s"
  return 1
}

admin_pw="$(secret admin-password)"
dispatcher_pw="$(secret dispatcher-password)"

# 1. compose config is valid and the service is healthy.
if ! "${compose[@]}" config -q 2>/dev/null; then
  fail "1 compose config" "docker compose config failed"
elif ! reason="$(wait_healthy)"; then
  fail "1 healthy" "$reason"
else
  pass "1 config valid and jenkins healthy"
fi

# 2. Anonymous access to the job is forbidden.
anon="$(curl -s -o /dev/null -w '%{http_code}' "$JENKINS_URL/job/grade/api/json" || true)"
[[ "$anon" == 403 ]] && pass "2 anonymous /job/grade/api/json -> 403" || fail "2 anonymous" "got $anon, want 403"

# 3. Dispatcher can queue a build and nothing else.
token="${DISPATCHER_API_TOKEN:-}" token_uuid=""
revoke_token() {
  [[ -n "$token_uuid" ]] || return 0
  local c
  c="$(code_as sandbox-dispatcher "$dispatcher_pw" -b "$jar" -X POST -H "Jenkins-Crumb: $crumb" \
    --data-urlencode "tokenUuid=$token_uuid" \
    "$JENKINS_URL/user/sandbox-dispatcher/descriptorByName/jenkins.security.ApiTokenProperty/revoke")"
  token_uuid=""
  [[ "$c" == 200 ]] && pass "3c generated API token revoked" || fail "3c revoke generated API token" "got $c"
}
if [[ -z "$token" && -n "$dispatcher_pw" ]]; then
  jar="$(mktemp)"; trap 'revoke_token; rm -f "$jar"' EXIT
  crumb="$(curl_as sandbox-dispatcher "$dispatcher_pw" -c "$jar" "$JENKINS_URL/crumbIssuer/api/json" 2>/dev/null \
    | sed -n 's/.*"crumb":"\([^"]*\)".*/\1/p' || true)"
  generated="$(curl_as sandbox-dispatcher "$dispatcher_pw" -b "$jar" -X POST -H "Jenkins-Crumb: $crumb" \
    --data-urlencode "newTokenName=verify-$(date +%s)" \
    "$JENKINS_URL/user/sandbox-dispatcher/descriptorByName/jenkins.security.ApiTokenProperty/generateNewToken" 2>/dev/null \
    || true)"
  token="$(sed -n 's/.*"tokenValue":"\([^"]*\)".*/\1/p' <<<"$generated")"
  token_uuid="$(sed -n 's/.*"tokenUuid":"\([^"]*\)".*/\1/p' <<<"$generated")"
fi
if [[ -z "$token" ]]; then
  fail "3 dispatcher" "no API token (set DISPATCHER_API_TOKEN or provide the dispatcher-password secret)"
else
  headers="$(curl_as sandbox-dispatcher "$token" -o /dev/null -D - -X POST \
    --data-urlencode GRADER_JOB_ID=1 --data-urlencode GRADER_JOB_TOKEN=x.y.z \
    "$JENKINS_URL/job/grade/buildWithParameters" 2>/dev/null | tr -d '\r' || true)"
  status="$(sed -n '1s/^HTTP\/[0-9.]* \([0-9]*\).*/\1/p' <<<"$headers")"
  location="$(sed -n 's/^[Ll]ocation: //p' <<<"$headers")"
  if [[ "$status" == 201 && "$location" =~ /queue/item/[0-9]+/$ ]]; then
    pass "3a dispatcher buildWithParameters -> 201 $location"
  else
    fail "3a dispatcher buildWithParameters" "got ${status:-none} location=${location:-none}"
  fi
  for path in /job/grade/configure /script /manage/; do
    c="$(code_as sandbox-dispatcher "$token" "$JENKINS_URL$path")"
    [[ "$c" == 403 ]] && pass "3b dispatcher $path -> 403" || fail "3b dispatcher $path" "got $c, want 403"
  done
  # Job/Cancel: a delayed build stays in the queue, so cancelling it is deterministic.
  qid="$(curl_as sandbox-dispatcher "$token" -o /dev/null -D - -X POST \
    --data-urlencode GRADER_JOB_ID=2 --data-urlencode GRADER_JOB_TOKEN=x.y.z \
    "$JENKINS_URL/job/grade/buildWithParameters?delay=300sec" 2>/dev/null | tr -d '\r' \
    | sed -n 's|^[Ll]ocation: .*/queue/item/\([0-9]*\)/$|\1|p' || true)"
  c="$(code_as sandbox-dispatcher "$token" -X POST "$JENKINS_URL/queue/cancelItem?id=${qid:-0}")"
  cancelled="$(curl_as sandbox-dispatcher "$token" "$JENKINS_URL/queue/item/${qid:-0}/api/json" 2>/dev/null \
    | sed -n 's/.*"cancelled":\(true\|false\).*/\1/p' || true)"
  if [[ -n "$qid" && "$c" =~ ^(200|204|302)$ && "$cancelled" == true ]]; then
    pass "3b dispatcher POST /queue/cancelItem?id=$qid -> $c, item cancelled"
  else
    fail "3b dispatcher cancelItem" "item=${qid:-none} got $c cancelled=${cancelled:-unknown}"
  fi
  # No Job/Delete: the request is refused and the job is still there.
  c="$(code_as sandbox-dispatcher "$token" -X POST "$JENKINS_URL/job/grade/doDelete")"
  still="$(code_as sandbox-dispatcher "$token" "$JENKINS_URL/job/grade/api/json")"
  if [[ "$c" == 403 && "$still" == 200 ]]; then
    pass "3b dispatcher POST /job/grade/doDelete -> 403, job still exists"
  else
    fail "3b dispatcher doDelete" "got $c, want 403; job api -> $still"
  fi
fi
revoke_token

# 4. No secret values in the rendered compose config or the container env.
cid="$("${compose[@]}" ps -q jenkins 2>/dev/null || true)"
rendered="$("${compose[@]}" config 2>/dev/null || true)"
env_dump="$([[ -n "$cid" ]] && docker inspect -f '{{json .Config.Env}}' "$cid" 2>/dev/null || true)"
leak=""
for name in admin-password dispatcher-password; do
  value="$(secret "$name")"
  [[ -z "$value" ]] && { leak+=" $name(missing)"; continue; }
  grep -qF -- "$value" <<<"$rendered$env_dump" && leak+=" $name"
done
grep -q "PRIVATE KEY" <<<"$rendered$env_dump" && leak+=" platform-repo-deploy-key"
if [[ -z "$cid" ]]; then
  fail "4 no secrets" "jenkins container not running"
elif [[ -n "$leak" ]]; then
  fail "4 no secrets" "found:$leak"
else
  pass "4 no secrets in compose config or Config.Env"
fi

# 5. Reproducibility from an empty jenkins_home.
if [[ "${1:-}" == --reset ]]; then
  "${compose[@]}" down -v >/dev/null 2>&1
  "${compose[@]}" up -d >/dev/null 2>&1
  if reason="$(wait_healthy)" && [[ "$(code_as admin "$admin_pw" "$JENKINS_URL/job/grade/api/json")" == 200 ]]; then
    pass "5 grade recreated after removing jenkins_home"
  else
    fail "5 reset" "grade not available after down -v / up${reason:+ ($reason)}"
  fi
fi

exit $((failures > 0))
