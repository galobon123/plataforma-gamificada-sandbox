#!/usr/bin/env bash
# Executable checks for the ephemeral Jenkins agents (HU-5.7-T3, Taiga checks 1-4).
#   .compose/jenkins/scripts/verify-ephemeral-agents.sh
# Brings up an isolated compose project (-p grader-ephverify: jenkins, docker-proxy-runner and
# docker-proxy-agents), creates its OWN throwaway freestyle job `ephverify-<pid>` through the
# REST API as admin (the real `grade` job is never touched), runs real builds on the `grader`
# label and removes everything it created (job, containers, volumes, network, temp dirs).
#
# Prerequisites (the script does not create them):
#  - the agent image, built before: GRADER_AGENT_IMAGE=<grader-agent image pinned by digest>
#    docker compose -f .compose/docker-compose.jenkins.yml --profile build build agent-image
#  - the controller image (sandbox-jenkins-controller:local; `compose build jenkins`);
#  - secret files in SECRETS_DIR (dummy values are enough: admin-password, dispatcher-password,
#    platform-repo-deploy-key). The `grade` job cannot clone the private repo without the real
#    deploy key; that is expected and irrelevant here;
#  - PIPELINE_REPO_DIR: checkout of the private platform repo with jenkins/casc (JCasC holds the
#    docker cloud and the `grader` template).
#
# Inputs (env, all optional but PIPELINE_REPO_DIR): DOCKER_GID (default: group of
# /var/run/docker.sock), GRADER_WORK_DIR (default: a fresh mktemp -d, removed on exit),
# GRADER_API_BASE_URL (placeholder), JENKINS_HTTP_PORT (default 18081), SECRETS_DIR,
# AGENT_IMAGE (default sandbox-jenkins-agent:local), EXPECTED_CAP (default 2, = instanceCap),
# COMPOSE_FILE.
# Port 8080 of the controller is published on 127.0.0.1 only. Secret values are never printed;
# curl reads credentials from a stdin config, not from argv.
# Needs the real names `sandbox-jenkins-net`/`sandbox-jenkins-ctl`: it refuses to run while
# another stack already owns them.
#
# Isolation of the container cleanup/listing (review of PR #358): the docker-plugin creates the
# agents itself, so they carry the plugin's labels and not the compose project label. A container
# counts as OURS only if ALL hold: it is from AGENT_IMAGE, it is attached to AGENT_NET
# (sandbox-jenkins-net, created by this project and refused to exist beforehand) and it was not
# in the snapshot of AGENT_IMAGE containers taken before `compose up`. Other agents of the same
# image (another stack, a manual run) are never listed nor removed. The two probe containers the
# job creates by fixed name (network none) are removed by name.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
COMPOSE_FILE="${COMPOSE_FILE:-$here/../../docker-compose.jenkins.yml}"
SECRETS_DIR="${SECRETS_DIR:-$here/../secrets}"
AGENT_IMAGE="${AGENT_IMAGE:-sandbox-jenkins-agent:local}"
EXPECTED_CAP="${EXPECTED_CAP:-2}"
AGENT_NET="${AGENT_NET:-sandbox-jenkins-net}" # overridable only so the cleanup can be tested in isolation
PROJECT=grader-ephverify
JOB="ephverify-$$"
PORT="${JENKINS_HTTP_PORT:-18081}"
URL="http://127.0.0.1:$PORT"

export DOCKER_GID="${DOCKER_GID:-$(stat -c %g /var/run/docker.sock)}"
export GRADER_API_BASE_URL="${GRADER_API_BASE_URL:-https://sandbox.example.invalid/api/sandbox/public}"
export JENKINS_HTTP_PORT="$PORT"
# The template mounts the compose-prefixed name of the runner-socket volume.
export RUNNER_SOCKET_VOLUME="${PROJECT}_runner-socket"
own_work=""
if [[ -z "${GRADER_WORK_DIR:-}" ]]; then
  GRADER_WORK_DIR="$(mktemp -d)"; own_work=1
fi
export GRADER_WORK_DIR
compose=(docker compose -p "$PROJECT" -f "$COMPOSE_FILE")
tmp="$(mktemp -d)"
jar="$tmp/cookies"
events="$tmp/events"
: > "$events"
# Containers of the agent image that exist before this run starts: never ours.
preexisting="$tmp/preexisting"
docker ps -aq --filter "ancestor=$AGENT_IMAGE" >"$preexisting" 2>/dev/null || : > "$preexisting"
events_pid=""

# Containers created by THIS run (see the isolation note in the header).
own_agents() {
  docker ps -aq --filter "ancestor=$AGENT_IMAGE" --filter "network=$AGENT_NET" | { grep -vxFf "$preexisting" || true; }
}

failures=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1${2:+: $2}"; failures=$((failures + 1)); }

cleanup() {
  [[ -n "$events_pid" ]] && kill "$events_pid" >/dev/null 2>&1 || true
  if [[ -s "$jar" ]]; then jpost "/job/$JOB/doDelete" >/dev/null 2>&1 || true; fi
  own_agents 2>/dev/null | xargs -r docker rm -f >/dev/null 2>&1 || true
  docker rm -f ephverify-must-not-exist ephverify-allowed-probe >/dev/null 2>&1 || true
  "${compose[@]}" down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$tmp"
  [[ -n "$own_work" ]] && rm -rf "$GRADER_WORK_DIR"
  return 0
}
trap cleanup EXIT

# curl as admin; the credentials go through a stdin config (\ and " escaped), the session
# cookie jar carries the crumb session.
admin_curl() {
  local cred
  cred="admin:$(cat "$SECRETS_DIR/admin-password" 2>/dev/null || true)"
  cred="${cred//\\/\\\\}"; cred="${cred//\"/\\\"}"
  printf 'user = "%s"\n' "$cred" | curl -sSg -K - -b "$jar" -c "$jar" "$@"
}
jget() { admin_curl -m 20 "$URL$1"; }
jpost() { # path [curl args...]; adds the crumb header
  local path="$1"; shift
  admin_curl -m 30 -X POST -H "$crumb_header" "$@" "$URL$path"
}
crumb_header=""
refresh_crumb() {
  local j
  j="$(admin_curl -m 20 "$URL/crumbIssuer/api/json")" || return 1
  crumb_header="$(jq -r '"\(.crumbRequestField): \(.crumb)"' <<<"$j")"
}

# Prints the final result of build $1 once finished (SUCCESS/FAILURE/...), or TIMEOUT.
wait_build() {
  local n="$1" j
  for _ in $(seq 1 120); do
    j="$(jget "/job/$JOB/$n/api/json?tree=building,result" 2>/dev/null || true)"
    if [[ -n "$j" && "$(jq -r '.building' <<<"$j" 2>/dev/null)" == false ]]; then
      jq -r '.result' <<<"$j"; return 0
    fi
    sleep 2
  done
  echo TIMEOUT
}
next_number() { jget "/job/$JOB/api/json?tree=nextBuildNumber" | jq -r '.nextBuildNumber'; }
# SEQ makes every request unique: Jenkins merges queued builds with identical parameters.
trigger() { jpost "/job/$JOB/buildWithParameters" --data-urlencode "MODE=$1" --data-urlencode "SEQ=${2:-0}" --data-urlencode "PROBE_IMAGE=$AGENT_IMAGE" -o /dev/null; }
console() { jget "/job/$JOB/$1/consoleText"; }
# field LOG KEY -> value of the line "KEY=value" in the console log.
field() { sed -n "s/^$2=//p" <<<"$1" | head -1; }
# Agent containers that exist now (running or not).
agent_containers() { own_agents | wc -l; }
wait_no_agents() {
  for _ in $(seq 1 60); do
    [[ "$(agent_containers)" == 0 ]] && return 0
    sleep 1
  done
  return 1
}

# ---------------------------------------------------------------- static checks
if ! rendered="$("${compose[@]}" --profile build config --format json 2>&1)"; then
  fail "0 compose config" "docker compose config failed: ${rendered##*$'\n'}"
  echo "$failures check(s) failed"; exit 1
fi
svc() { jq -r "$1" <<<"$rendered"; }

if [[ "$(svc '.services["docker-proxy-agents"] != null and .services["agent-image"] != null')" == true ]]; then
  pass "S1 compose defines docker-proxy-agents and agent-image"
else
  fail "S1 compose services" "docker-proxy-agents and/or agent-image missing"
fi
if [[ "$(svc '.services["docker-proxy-agents"].networks // {} | keys | join(",")')" == sandbox-jenkins-ctl \
   && "$(svc '.services["docker-proxy-agents"].ports // [] | length')" == 0 ]]; then
  pass "S2 docker-proxy-agents is only on sandbox-jenkins-ctl and publishes no port"
else
  fail "S2 docker-proxy-agents networks/ports" "$(svc '.services["docker-proxy-agents"].networks // {} | keys | join(",")')"
fi
if [[ "$(svc '.services["docker-proxy-agents"] | (.read_only == true) and (.cap_drop == ["ALL"]) and (.security_opt == ["no-new-privileges:true"]) and (.environment.SP_ALLOWFROM == "jenkins")')" == true ]]; then
  pass "S3 docker-proxy-agents hardening (read_only, cap_drop ALL, no-new-privileges, SP_ALLOWFROM=jenkins)"
else
  fail "S3 docker-proxy-agents hardening"
fi
allow="$(svc '.services["docker-proxy-agents"].environment // {} | to_entries[] | select(.key|startswith("SP_ALLOW_")) | .value')"
if [[ -n "$allow" ]] && ! grep -qE 'images/create|exec|networks|volumes|info|_ping|events|build|/\.\*' <<<"$allow"; then
  pass "S4 docker-proxy-agents allow-list has no images/create, exec, networks, volumes, info, _ping, events or wildcard"
else
  fail "S4 docker-proxy-agents allow-list" "empty or too wide"
fi
mounters="$(svc '.services | to_entries[] | select(any(.value.volumes[]?; .source == "/var/run/docker.sock")) | .key' | sort | paste -sd, -)"
[[ "$mounters" == "docker-proxy-agents,docker-proxy-runner" ]] \
  && pass "S5 docker.sock mounted only by: $mounters" || fail "S5 docker.sock mounters" "got '${mounters:-none}'"
if grep -qE '^FROM .*@sha256:[0-9a-f]{64}' "$here/../agent/Dockerfile" 2>/dev/null \
   && ! grep -E '^FROM ' "$here/../agent/Dockerfile" | grep -vqE '@sha256:|\$\{GRADER_AGENT_IMAGE\}'; then
  pass "S6 agent Dockerfile bases are pinned by digest"
else
  fail "S6 agent Dockerfile digest pins" "missing .compose/jenkins/agent/Dockerfile or an unpinned FROM"
fi
if docker image inspect "$AGENT_IMAGE" >/dev/null 2>&1; then
  user="$(docker image inspect -f '{{.Config.User}}' "$AGENT_IMAGE")"
  has_cli="$(docker run --rm --entrypoint bash "$AGENT_IMAGE" -c 'command -v docker >/dev/null && echo yes || echo no')"
  has_lib="$(docker run --rm --entrypoint bash "$AGENT_IMAGE" -c 'ls /opt/agent/lib/grader-agent*.jar >/dev/null 2>&1 && echo yes || echo no')"
  [[ ("$user" == jenkins || "$user" == 1000) && "$has_cli" == no && "$has_lib" == yes ]] \
    && pass "S7 agent image: user $user, no docker CLI, grader-agent libs in /opt/agent/lib" \
    || fail "S7 agent image" "user=$user docker_cli=$has_cli libs=$has_lib"
else
  fail "S7 agent image" "$AGENT_IMAGE not built (see the prerequisites in the header)"
fi

# ---------------------------------------------------------------- runtime setup
if [[ -z "${PIPELINE_REPO_DIR:-}" ]]; then
  fail "0 setup" "PIPELINE_REPO_DIR is not set (checkout of the private repo with jenkins/casc)"
  echo "$failures check(s) failed"; exit 1
fi
export PIPELINE_REPO_DIR
if docker network inspect "$AGENT_NET" >/dev/null 2>&1; then
  fail "0 setup" "network $AGENT_NET already exists (another Jenkins stack is up); stop it first"
  echo "$failures check(s) failed"; exit 1
fi
chmod 0700 "$GRADER_WORK_DIR"
if ! out="$("${compose[@]}" up -d jenkins docker-proxy-runner docker-proxy-agents 2>&1)"; then
  fail "0 setup: compose up" "${out##*$'\n'}"
  echo "$failures check(s) failed"; exit 1
fi
docker events --since "$(date +%s)" --filter type=container --filter "image=$AGENT_IMAGE" \
  --format '{{.Action}} {{.Actor.Attributes.name}}' >"$events" 2>/dev/null &
events_pid=$!

jid=""
for _ in $(seq 1 60); do
  jid="$("${compose[@]}" ps -aq jenkins 2>/dev/null || true)"
  [[ -n "$jid" && "$(docker inspect -f '{{.State.Health.Status}}' "$jid" 2>/dev/null)" == healthy ]] && break
  jid=""; sleep 5
done
if [[ -z "$jid" ]]; then
  fail "0 setup: controller" "jenkins not healthy after 300s: $(docker logs --tail 5 "$("${compose[@]}" ps -aq jenkins)" 2>&1 | tail -3)"
  echo "$failures check(s) failed"; exit 1
fi
refresh_crumb || { fail "0 setup: admin login" "crumbIssuer unreachable or admin password rejected"; exit 1; }

# The docker cloud must have been loaded from JCasC.
clouds="$(admin_curl -m 20 --data-urlencode 'script=println(jenkins.model.Jenkins.get().clouds.collect { it.class.simpleName + ":" + it.name + ":" + it.templates.collect { t -> t.labelString + ":cap=" + t.instanceCap }.join("|") }.join(","))' -H "$crumb_header" "$URL/scriptText" || true)"
if [[ "$clouds" == *DockerCloud:*grader:cap="$EXPECTED_CAP"* ]]; then
  pass "0 docker cloud loaded by JCasC: ${clouds//$'\n'/}"
else
  fail "0 docker cloud" "got '${clouds//$'\n'/}', want a DockerCloud with a template labelled grader and cap=$EXPECTED_CAP"
fi

# The throwaway test job. MODE selects what the build does inside the agent.
cat >"$tmp/job.sh" <<'JOBSH'
set -u
echo "NODE=${NODE_NAME}"
case "${MODE}" in
  canary-write)
    echo x >"${WORKSPACE}/canary"; echo x >/tmp/canary; echo "CANARY=written" ;;
  canary-check)
    if [ -e "${WORKSPACE}/canary" ] || [ -e /tmp/canary ]; then echo "CANARY=visible"; else echo "CANARY=absent"; fi ;;
  inspect)
    echo "UID=$(id -u)"
    echo "CAPEFF=$(sed -n 's/^CapEff:[[:space:]]*//p' /proc/self/status)"
    echo "NONEWPRIVS=$(sed -n 's/^NoNewPrivs:[[:space:]]*//p' /proc/self/status)"
    echo "DOCKER_HOST=${DOCKER_HOST-unset}"
    echo "DOCKER_CLI=$(command -v docker >/dev/null && echo yes || echo no)"
    if getent hosts docker-proxy-agents >/dev/null; then echo "AGENTS_PROXY_RESOLVES=yes"; else echo "AGENTS_PROXY_RESOLVES=no"; fi
    echo "AGENTS_PROXY_HTTP=$(curl -s -m 5 -o /dev/null -w '%{http_code}' http://docker-proxy-agents:2375/version || true)"
    echo "ROOTFS_OPTS=$(awk '$2=="/" {split($4,o,","); print o[1]}' /proc/mounts | tail -1)"
    echo "WORKDIR_WRITABLE=$(touch "${GRADER_WORK_DIR}/inspect-${BUILD_NUMBER}" 2>/dev/null && echo yes || echo no)"
    sock="${DOCKER_HOST#unix://}"
    echo "BIND_ETC_HTTP=$(curl -s -m 10 -o /dev/null -w '%{http_code}' --unix-socket "$sock" -X POST \
      -H 'Content-Type: application/json' \
      -d '{"Image":"'"${PROBE_IMAGE}"'","Cmd":["true"],"HostConfig":{"NetworkMode":"none","Binds":["/etc:/x"]}}' \
      'http://docker/v1.44/containers/create?name=ephverify-must-not-exist' || true)"
    echo "BIND_WORKDIR_HTTP=$(curl -s -m 10 -o /dev/null -w '%{http_code}' --unix-socket "$sock" -X POST \
      -H 'Content-Type: application/json' \
      -d "{\"Image\":\"${PROBE_IMAGE}\",\"Cmd\":[\"true\"],\"HostConfig\":{\"NetworkMode\":\"none\",\"Binds\":[\"${GRADER_WORK_DIR}:/x\"]}}" \
      'http://docker/v1.44/containers/create?name=ephverify-allowed-probe' || true)"
    curl -s -m 10 -o /dev/null --unix-socket "$sock" -X DELETE 'http://docker/v1.44/containers/ephverify-allowed-probe?force=1' || true ;;
  par)
    echo "TOKEN=${BUILD_TAG}" >"${GRADER_WORK_DIR}/par-${BUILD_NUMBER}"
    sleep 30
    if [ "$(cat "${GRADER_WORK_DIR}/par-${BUILD_NUMBER}")" = "TOKEN=${BUILD_TAG}" ]; then echo "PAR=ok"; else echo "PAR=clobbered"; fi ;;
esac
JOBSH
{
  cat <<'XML1'
<project><keepDependencies>false</keepDependencies>
<properties><hudson.model.ParametersDefinitionProperty><parameterDefinitions>
<hudson.model.StringParameterDefinition><name>MODE</name><defaultValue>inspect</defaultValue></hudson.model.StringParameterDefinition>
<hudson.model.StringParameterDefinition><name>SEQ</name><defaultValue>0</defaultValue></hudson.model.StringParameterDefinition>
<hudson.model.StringParameterDefinition><name>PROBE_IMAGE</name><defaultValue>busybox</defaultValue></hudson.model.StringParameterDefinition>
</parameterDefinitions></hudson.model.ParametersDefinitionProperty></properties>
<assignedNode>grader</assignedNode><canRoam>false</canRoam><disabled>false</disabled>
<concurrentBuild>true</concurrentBuild>
<builders><hudson.tasks.Shell><command><![CDATA[
XML1
  cat "$tmp/job.sh"
  cat <<'XML2'
]]></command></hudson.tasks.Shell></builders></project>
XML2
} >"$tmp/job.xml"
code="$(jpost "/createItem?name=$JOB" -H 'Content-Type: application/xml' --data-binary "@$tmp/job.xml" -o /dev/null -w '%{http_code}' || true)"
[[ "$code" == 200 ]] || { fail "0 setup: create test job" "HTTP $code"; exit 1; }

# ---------------------------------------------------------------- check 1-3: three sequential builds
declare -A log
nodes=()
for mode in canary-write canary-check inspect; do
  n="$(next_number)"
  trigger "$mode"
  res="$(wait_build "$n")"
  log[$mode]="$(console "$n" 2>/dev/null || true)"
  nodes+=("$(field "${log[$mode]}" NODE)")
  [[ "$res" == SUCCESS ]] || fail "1 build #$n ($mode)" "result $res"
done
wait_no_agents && pass "1 no agent container left after three consecutive builds" \
  || fail "1 leftover agent containers" "$(own_agents | xargs -r docker inspect -f '{{.Name}}' | paste -sd, -)"
# The create-through-the-runner-socket probe also uses the agent image: ignore it.
created="$(sed -n 's/^create //p' "$events" | grep -v '^ephverify-' | sort -u | wc -l)"
distinct_nodes="$(printf '%s\n' "${nodes[@]}" | sort -u | grep -c . || true)"
if [[ "$created" == 3 && "$distinct_nodes" == 3 ]]; then
  pass "1 three builds, three different containers ($created) and agent names ($distinct_nodes)"
else
  fail "1 distinct containers/agents" "containers created=$created, distinct agent names=$distinct_nodes, want 3 and 3"
fi

[[ "$(field "${log[canary-write]}" CANARY)" == written && "$(field "${log[canary-check]}" CANARY)" == absent ]] \
  && pass "2 canary written in workspace and /tmp is not visible to the next build" \
  || fail "2 canary" "write='$(field "${log[canary-write]}" CANARY)' next build='$(field "${log[canary-check]}" CANARY)'"

l="${log[inspect]}"
[[ "$(field "$l" UID)" == 1000 ]] && pass "3 agent runs as uid 1000" || fail "3 uid" "got '$(field "$l" UID)'"
[[ "$(field "$l" CAPEFF)" =~ ^0+$ ]] && pass "3 CapEff is all zeros (no capabilities)" || fail "3 capabilities" "CapEff='$(field "$l" CAPEFF)'"
[[ "$(field "$l" NONEWPRIVS)" == 1 ]] && pass "3 NoNewPrivs=1" || fail "3 no-new-privileges" "got '$(field "$l" NONEWPRIVS)'"
[[ "$(field "$l" DOCKER_CLI)" == no ]] && pass "3 no Docker CLI in the agent" || fail "3 docker CLI" "present"
# Known limit: docker-plugin 1336 cannot set ReadonlyRootfs nor PidsLimit; see the ODD doc.
echo "NOTE 3 root filesystem mounted '$(field "$l" ROOTFS_OPTS)' (plugin limit: no ReadonlyRootfs option; uid 1000 cannot write outside the tmpfs /home/jenkins/agent, /tmp and GRADER_WORK_DIR)"
[[ "$(field "$l" WORKDIR_WRITABLE)" == yes ]] && pass "3 GRADER_WORK_DIR is writable from the agent" || fail "3 GRADER_WORK_DIR" "not writable"
[[ "$(field "$l" DOCKER_HOST)" == unix:///run/docker-runner/docker.sock ]] \
  && pass "3 DOCKER_HOST points to the runner socket" || fail "3 DOCKER_HOST" "got '$(field "$l" DOCKER_HOST)'"
if [[ "$(field "$l" AGENTS_PROXY_RESOLVES)" == no && "$(field "$l" AGENTS_PROXY_HTTP)" == 000 ]]; then
  pass "3 docker-proxy-agents does not resolve nor answer from the agent"
else
  fail "3 agents proxy reachable" "resolves=$(field "$l" AGENTS_PROXY_RESOLVES) http=$(field "$l" AGENTS_PROXY_HTTP)"
fi
b="$(field "$l" BIND_ETC_HTTP)"
[[ "$b" == 403 || "$b" == 405 ]] && pass "3 create with bind /etc through the runner socket rejected ($b)" || fail "3 bind /etc" "got '$b', want 403 or 405"
b="$(field "$l" BIND_WORKDIR_HTTP)"
[[ "$b" == 201 ]] && pass "3 create with bind GRADER_WORK_DIR through the runner socket allowed ($b)" || fail "3 bind GRADER_WORK_DIR" "got '$b', want 201"
[[ -z "$(docker ps -aq --filter name=^ephverify-)" ]] || fail "3 probe containers leaked" "$(docker ps -a --filter name=^ephverify- --format '{{.Names}}' | paste -sd, -)"

# ---------------------------------------------------------------- check 4: parallel builds, cap, queue
first="$(next_number)"
for i in 1 2 3; do trigger par "$i"; done
max_running=0; saw_queue=""; hardening=""
for _ in $(seq 1 90); do
  running="$(jget "/job/$JOB/api/json?tree=builds[number,building]" | jq '[.builds[] | select(.building)] | length')"
  queued="$(jget "/queue/api/json?tree=items[id]" | jq '.items | length')"
  ((running > max_running)) && max_running=$running
  [[ "$running" == 2 && "$queued" -ge 1 ]] && saw_queue=1
  if [[ "$running" == 2 && -z "$hardening" ]]; then
    ids="$(own_agents | xargs -r docker inspect -f '{{if .State.Running}}{{.Id}}{{end}}')"
    # shellcheck disable=SC2086
    hardening="$(docker inspect -f '{{.HostConfig.Privileged}}|{{.HostConfig.CapDrop}}|{{.HostConfig.SecurityOpt}}|{{.HostConfig.Memory}}|{{.HostConfig.NetworkMode}}|{{.Config.User}}' $ids | sort -u)"
  fi
  ((running == 0 && max_running > 0 && queued == 0)) && break
  sleep 2
done
ok=0
for n in $(seq "$first" $((first + 2))); do
  res="$(wait_build "$n")"; c="$(console "$n")"
  [[ "$res" == SUCCESS && "$(field "$c" PAR)" == ok ]] && ok=$((ok + 1))
done
tokens="$(find "$GRADER_WORK_DIR" -maxdepth 1 -name 'par-*' | wc -l)"
if [[ "$max_running" == "$EXPECTED_CAP" && -n "$saw_queue" && "$ok" == 3 && "$tokens" == 3 ]]; then
  pass "4 max $max_running builds in parallel, the third waited in the queue, 3/3 intact files in GRADER_WORK_DIR"
else
  fail "4 parallel builds" "max_running=$max_running (want $EXPECTED_CAP), queue seen='${saw_queue:-no}', intact builds=$ok/3, files=$tokens"
fi
want='false|[ALL]|[no-new-privileges:true]|805306368|sandbox-jenkins-net|1000'
[[ "$hardening" == "$want" ]] && pass "4 live agent hardening: privileged=false, cap_drop ALL, no-new-privileges, 768m, sandbox-jenkins-net, user 1000" \
  || fail "4 live agent hardening" "got '${hardening:-none}', want '$want'"
wait_no_agents && pass "4 no agent container left after the parallel builds" || fail "4 leftover agent containers"

if ((failures > 0)); then echo "$failures check(s) failed"; else echo "all checks passed"; fi
exit $((failures > 0))
