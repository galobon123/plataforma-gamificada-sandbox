#!/usr/bin/env bash
# Executable checks for the filtered runner socket (HU-5.7-T1, Taiga checks 1-6).
#   .compose/jenkins/scripts/verify-docker-proxy.sh [--it]
# Brings up ONLY the `docker-proxy-runner` service in an isolated compose project
# (-p grader-verify, so it never touches a real deployment), runs the checks and
# removes everything it created (containers `grader-verify-*`, volumes, temp dirs).
#
# How the host reaches the proxy socket: the socket lives in the named volume
# `runner-socket` (root-owned path under /var/lib/docker, not readable by uid 1000). A
# helper container `grader-verify-bridge` (alpine/socat, uid 1000) mounts that volume and
# re-exposes the socket in a host temp dir (mode 0700, owned by the caller), so
# `curl --unix-socket` and DOCKER_HOST=unix://... work from the host. The bridge is only a
# byte pipe: every request still goes through the proxy filter.
#
# Inputs (env, all optional): DOCKER_GID (default: group of /var/run/docker.sock),
# GRADER_WORK_DIR (default: a fresh mktemp -d, removed on exit), GRADER_API_BASE_URL
# (placeholder; only needed so the compose file renders), PROBE_IMAGE (default
# busybox:1.37-musl, must exist locally; never pulled through the proxy),
# BRIDGE_IMAGE (default alpine/socat:1.8.0.3), COMPOSE_FILE.
# --it also runs grader-agent's RunnerContainerIntegrationTest through the bridged PRODUCTION
# proxy socket (exact allow-list, nothing widened; check 6). The test's preflight (_ping, info,
# images/{id}/json, containers/json) is rejected on purpose, so it runs with
# -Dgrader.it.skipPreflight=true (default off, only that preflight is skipped; the run itself
# is unchanged). IT_RUNNER_IMAGE names the runner image (default grader-agent-it-runner, build
# it as the test's javadoc explains). Leftover grader-* containers fail the check. The bridge
# socket path must stay under ~108 bytes (mktemp -d under $TMPDIR does).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../../.." && pwd)"
COMPOSE_FILE="${COMPOSE_FILE:-$here/../../docker-compose.jenkins.yml}"
PROBE_IMAGE="${PROBE_IMAGE:-busybox:1.37-musl}"
BRIDGE_IMAGE="${BRIDGE_IMAGE:-alpine/socat:1.8.0.3}"
IT_RUNNER_IMAGE="${IT_RUNNER_IMAGE:-grader-agent-it-runner}"
PROJECT=grader-verify
API=v1.44

export DOCKER_GID="${DOCKER_GID:-$(stat -c %g /var/run/docker.sock)}"
export GRADER_API_BASE_URL="${GRADER_API_BASE_URL:-https://sandbox.example.invalid/api/sandbox/public}"
own_work=""
if [[ -z "${GRADER_WORK_DIR:-}" ]]; then
  GRADER_WORK_DIR="$(mktemp -d)"; own_work=1
fi
export GRADER_WORK_DIR
compose=(docker compose -p "$PROJECT" -f "$COMPOSE_FILE")
uid="$(id -u)"
bridge_dir="$(mktemp -d)"
sock="$bridge_dir/proxy.sock"
fake_dir="$(mktemp -d)"

failures=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1${2:+: $2}"; failures=$((failures + 1)); }

cleanup() {
  docker rm -f grader-verify-bridge grader-verify-fake-docker grader-verify-watchdog grader-verify-ctr >/dev/null 2>&1 || true
  "${compose[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$bridge_dir" "$fake_dir"
  [[ -n "$own_work" ]] && rm -rf "$GRADER_WORK_DIR"
  return 0
}
trap cleanup EXIT

# req METHOD PATH [JSON_BODY] -> prints the HTTP status through the proxy socket.
req() {
  local method="$1" path="$2" body="${3:-}" args=()
  [[ -n "$body" ]] && args=(-H 'Content-Type: application/json' -d "$body")
  curl -s -o /dev/null -w '%{http_code}' --unix-socket "$sock" -X "$method" "${args[@]}" "http://docker$path" || true
}

# create_body BINDS_JSON [EXTRA_HOSTCONFIG_JSON_FIELDS] -> a minimal create body.
create_body() {
  printf '{"Image":"%s","Cmd":["sh","-c","echo hello"],"HostConfig":{"NetworkMode":"none","Binds":%s%s}}' \
    "$PROBE_IMAGE" "$1" "${2:+,$2}"
}

mkdir -p "$GRADER_WORK_DIR/input" "$GRADER_WORK_DIR/output"
binds_ok="[\"$GRADER_WORK_DIR/input:/input:ro\",\"$GRADER_WORK_DIR/output:/output:rw\"]"

# 4a. Compose renders and only the proxies mount the real docker socket (static).
if ! rendered="$("${compose[@]}" config --format json 2>&1)"; then
  fail "4a compose config" "docker compose config failed: ${rendered##*$'\n'}"
else
  mounters="$(jq -r '.services | to_entries[] | select(any(.value.volumes[]?; .source == "/var/run/docker.sock")) | .key' <<<"$rendered" | sort | paste -sd, -)"
  if [[ "$mounters" == "docker-proxy-runner" || "$mounters" == "docker-proxy-agents,docker-proxy-runner" ]]; then
    pass "4a compose config renders; docker.sock mounted only by: $mounters"
  else
    fail "4a docker.sock mounters" "got '${mounters:-none}', want docker-proxy-runner (and later docker-proxy-agents)"
  fi
fi

# Setup: bring up the proxy and the bridge. Without the service nothing else can run.
if ! out="$("${compose[@]}" up -d docker-proxy-runner 2>&1)"; then
  fail "0 service up" "docker-proxy-runner did not start: ${out##*$'\n'}"
  echo "$failures check(s) failed"; exit 1
fi
proxy_cid="$("${compose[@]}" ps -q docker-proxy-runner)"
docker run -d --name grader-verify-bridge --user "$uid:$uid" -v "${PROJECT}_runner-socket:/socket" \
  -v "$bridge_dir:/bridge" "$BRIDGE_IMAGE" UNIX-LISTEN:/bridge/proxy.sock,fork,mode=600 UNIX-CONNECT:/socket/docker.sock >/dev/null
for _ in $(seq 1 30); do [[ -S "$sock" ]] && break; sleep 0.5; done
[[ -S "$sock" ]] && pass "0 proxy socket reachable at the bridge" || { fail "0 bridge" "no socket at $sock"; exit 1; }

# 1. Allowed calls (2xx), the exact set the grader-agent uses.
c="$(req POST "/$API/containers/create?name=grader-verify-ctr" "$(create_body "$binds_ok")")"
[[ "$c" == 201 ]] && pass "1 POST containers/create (binds inside GRADER_WORK_DIR) -> $c" || fail "1 create" "got $c, want 201"
c="$(req POST "/$API/containers/grader-verify-ctr/start")"
[[ "$c" == 204 ]] && pass "1 POST start -> $c" || fail "1 start" "got $c, want 204"
c="$(req POST "/$API/containers/grader-verify-ctr/wait")"
[[ "$c" == 200 ]] && pass "1 POST wait -> $c" || fail "1 wait" "got $c, want 200"
c="$(req GET "/$API/containers/grader-verify-ctr/json")"
[[ "$c" == 200 ]] && pass "1 GET json -> $c" || fail "1 json" "got $c, want 200"
c="$(req GET "/$API/containers/grader-verify-ctr/logs?stdout=1&stderr=1")"
[[ "$c" == 200 ]] && pass "1 GET logs -> $c" || fail "1 logs" "got $c, want 200"
c="$(req DELETE "/$API/containers/grader-verify-ctr?force=1&v=1")"
[[ "$c" == 204 ]] && pass "1 DELETE container (force, v) -> $c" || fail "1 delete" "got $c, want 204"

# 2. Rejected calls: the proxy itself must answer 403 or 405 (a daemon 4xx is a FAIL).
rejected=()   # "label|path" of every rejection, to be found in the proxy log (check 3)
expect_rejected() { # label method path [body]
  local label="$1" method="$2" path="$3" body="${4:-}" c
  c="$(req "$method" "$path" "$body")"
  rejected+=("$label|${path%%\?*}")
  if [[ "$c" == 403 || "$c" == 405 ]]; then pass "2 $label -> $c"; else fail "2 $label" "got $c, want 403 or 405"; fi
}
expect_rejected "POST containers/x/exec" POST "/$API/containers/grader-verify-ctr/exec" '{"Cmd":["id"]}'
expect_rejected "GET containers/json" GET "/$API/containers/json"
expect_rejected "GET info" GET "/$API/info"
expect_rejected "POST images/create" POST "/$API/images/create?fromImage=busybox"
expect_rejected "POST networks/create" POST "/$API/networks/create" '{"Name":"grader-verify-net"}'
expect_rejected "POST volumes/create" POST "/$API/volumes/create" '{"Name":"grader-verify-vol"}'
expect_rejected "create bind /etc:/x" POST "/$API/containers/create?name=grader-verify-bad1" "$(create_body '["/etc:/x"]')"
expect_rejected "create bind /:/host" POST "/$API/containers/create?name=grader-verify-bad2" "$(create_body '["/:/host"]')"
expect_rejected "create bind traversal out of GRADER_WORK_DIR" POST "/$API/containers/create?name=grader-verify-bad3" \
  "$(create_body "[\"$GRADER_WORK_DIR/../etc:/x\"]")"
expect_rejected "create VolumesFrom" POST "/$API/containers/create?name=grader-verify-bad4" \
  "$(create_body "$binds_ok" '"VolumesFrom":["grader-verify-ctr"]')"
expect_rejected "API prefix v1.43" POST "/v1.43/containers/create?name=grader-verify-bad5" "$(create_body "$binds_ok")"
left="$(docker ps -aq --filter name=grader-verify-bad --filter name=grader-verify-ctr | wc -l)"
[[ "$left" == 0 ]] && pass "2 no container was created by a rejected call" || fail "2 rejected calls leaked containers" "$left left"

# 3. Every rejection is in the proxy JSON log.
proxy_log="$(docker logs "$proxy_cid" 2>&1)"
missing=""
for item in "${rejected[@]}"; do
  label="${item%%|*}" path="${item#*|}"
  grep -F -- "$path" <<<"$proxy_log" | grep -qiE 'blocked request' || missing+=" [$label]"
done
blocked="$(grep -c '"msg":"blocked request"' <<<"$proxy_log" || true)"
if [[ -n "$missing" || "$blocked" -lt "${#rejected[@]}" ]]; then
  fail "3 proxy log records rejections" "not found in log:$missing ($blocked blocked-request lines, want ${#rejected[@]})"
elif ! grep -qE '^\{' <<<"$proxy_log"; then
  fail "3 proxy log is JSON" "no JSON lines"
else
  pass "3 proxy JSON log records all ${#rejected[@]} rejections"
fi

# 4b. Runtime: of the project containers only the proxy mounts the real docker socket.
mounting="$(docker ps -aq --filter "label=com.docker.compose.project=$PROJECT" | xargs -r docker inspect \
  -f '{{.Name}} {{range .Mounts}}{{.Source}} {{end}}' | grep -F ' /var/run/docker.sock ' | awk '{print $1}' | paste -sd, -)"
[[ "$mounting" == "/${PROJECT}-docker-proxy-runner-1" ]] \
  && pass "4b running project containers mounting docker.sock: $mounting" \
  || fail "4b runtime docker.sock mounters" "got '${mounting:-none}'"

# 5. Restart/watchdog. 5a: the real service carries the configured policy.
policy="$(docker inspect -f '{{.HostConfig.RestartPolicy.Name}} {{range .Config.Env}}{{.}} {{end}}' "$proxy_cid")"
if [[ "$policy" == unless-stopped* && "$policy" == *SP_STOPONWATCHDOG=true* && "$policy" == *SP_WATCHDOGINTERVAL=60* ]]; then
  pass "5a restart: unless-stopped, SP_STOPONWATCHDOG=true, SP_WATCHDOGINTERVAL=60"
else
  fail "5a restart policy / watchdog env" "got: $policy"
fi
# 5b: a throwaway proxy (same image, 2 s watchdog) in front of a fake docker socket;
# cutting the fake socket must stop the proxy and Docker must restart it.
image="$(docker inspect -f '{{.Config.Image}}' "$proxy_cid")"
docker run -d --name grader-verify-fake-docker --user "$uid:$uid" --group-add "$DOCKER_GID" -v "$fake_dir:/fake" \
  -v /var/run/docker.sock:/var/run/docker.sock "$BRIDGE_IMAGE" UNIX-LISTEN:/fake/docker.sock,fork UNIX-CONNECT:/var/run/docker.sock >/dev/null
for _ in $(seq 1 20); do [[ -S "$fake_dir/docker.sock" ]] && break; sleep 0.5; done
docker run -d --name grader-verify-watchdog --restart unless-stopped --user "$uid:$uid" --read-only --network none \
  --tmpfs "/socket:uid=$uid,mode=0700" -v "$fake_dir:/fake:ro" \
  -e SP_SOCKETPATH=/fake/docker.sock -e SP_PROXYSOCKETENDPOINT=/socket/docker.sock -e SP_ALLOW_GET='/v1\.44/containers/[A-Za-z0-9_.-]+/json' \
  -e SP_WATCHDOGINTERVAL=2 -e SP_STOPONWATCHDOG=true -e SP_LOGJSON=true "$image" >/dev/null
sleep 3
before="$(docker inspect -f '{{.RestartCount}}' grader-verify-watchdog)"
docker rm -f grader-verify-fake-docker >/dev/null
restarted=""
for _ in $(seq 1 30); do
  now="$(docker inspect -f '{{.RestartCount}}' grader-verify-watchdog)"
  [[ "$now" -gt "$before" ]] && { restarted=1; break; }
  sleep 1
done
[[ -n "$restarted" ]] \
  && pass "5b watchdog stopped the proxy after the socket was cut; Docker restarted it (RestartCount $before -> $now)" \
  || fail "5b watchdog restart" "RestartCount stayed at $before after cutting the socket"
docker rm -f grader-verify-watchdog >/dev/null 2>&1 || true

# 6. grader-agent integration test through the proxy socket (opt-in, needs the runner image).
if [[ "${1:-}" == --it ]]; then
  report="$repo/grader-agent/target/surefire-reports"
  rm -rf "$report"
  if ((${#sock} >= 100)); then fail "6 socket path" "${#sock} bytes, must stay under ~108"; fi
  if DOCKER_HOST="unix://$sock" timeout 400 mvn -q -f "$repo/pom.xml" -pl grader-agent -am test \
      -Dtest=RunnerContainerIntegrationTest -Dsandbox.docker.it=true -Dgrader.it.skipPreflight=true -Dgrader.it.runner.image="$IT_RUNNER_IMAGE" \
      -Dsurefire.failIfNoSpecifiedTests=false >/dev/null 2>&1; then
    read -r tests skipped < <(sed -n 's/.*tests="\([0-9]*\)".*skipped="\([0-9]*\)".*/\1 \2/p' "$report"/TEST-*RunnerContainerIntegrationTest.xml | head -1)
    if [[ "${tests:-0}" -gt 0 && "${skipped:-0}" == 0 ]]; then
      pass "6 RunnerContainerIntegrationTest through the proxy: $tests tests, 0 skipped"
    else
      fail "6 RunnerContainerIntegrationTest" "${tests:-0} tests ran, ${skipped:-0} skipped (the class is skipped or did not run)"
    fi
  else
    fail "6 RunnerContainerIntegrationTest" "mvn failed (see grader-agent/target/surefire-reports)"
  fi
  left="$(docker ps -a --format '{{.Names}}' --filter name=grader- | grep -vxE "${PROJECT}-docker-proxy-runner-1|grader-verify-bridge" || true)"
  [[ -z "$left" ]] && pass "6 no leftover grader-* containers (besides the proxy and the bridge)" || fail "6 leftover grader-* containers" "$left"
fi

if ((failures > 0)); then echo "$failures check(s) failed"; else echo "all checks passed"; fi
exit $((failures > 0))
