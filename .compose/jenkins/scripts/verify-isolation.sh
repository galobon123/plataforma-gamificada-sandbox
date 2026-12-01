#!/usr/bin/env bash
# Executable checks for the Jenkins network isolation (HU-5.7-T2, Taiga checks 1-3).
#   .compose/jenkins/scripts/verify-isolation.sh
# Needs the Jenkins stack up (networks sandbox-jenkins-net / sandbox-jenkins-ctl exist) and,
# for the db checks, the Sandbox `db` container running. Exit 0 only if EVERY check passes.
# A connection that SUCCEEDS from the Jenkins side is a leak: it prints FAIL and the script
# exits non-zero (this is how the "control" scenario detects a disabled firewall rule).
#
# Flow table (everything not listed is denied):
#   controller <-> ephemeral agents   sandbox-jenkins-net  WebSocket 8080
#   controller  -> docker-proxy-agents sandbox-jenkins-ctl  (internal network, no egress)
#   agent       -> Sandbox API         public https URL (GRADER_API_BASE_URL), never an internal net
#   controller  -> GitHub              egress 443 (clone of the private repo)
#   api         -> controller          published address JENKINS_PUBLISH_ADDR:JENKINS_HTTP_PORT
#   runner                             no network (network_mode none)
# Host side: .compose/jenkins/scripts/apply-host-firewall.sh adds the DOCKER-USER rules. If a
# Sandbox network is recreated (new subnet), re-run apply-host-firewall.sh, then this script.
#
# Checks: (1) network membership via `docker network inspect`; (2) from a temporary container
# on sandbox-jenkins-net, `nc -z -w2` must FAIL to the db (by name, by IP), the host
# (host.docker.internal and the net gateway) on 5432/8092/8093, a tailnet 100.x IP and the
# metadata IP 169.254.169.254; (3) the temporary container neither resolves
# docker-proxy-agents nor reaches its port 2375; (4) default deny: external 1.1.1.1 on :80 and
# :8443 must FAIL, while jenkins:8080 (inside the subnet) must SUCCEED and 1.1.1.1:443 should
# (only a NOTE without internet).
#
# Inputs (env, optional): JENKINS_PROJECT (sandbox-jenkins), JENKINS_NET, JENKINS_CTL_NET,
# DB_CONTAINER (tpi-sandbox-db), TAILNET_IP (100.100.100.100), PROBE_IMAGE (busybox:1.37-musl,
# must exist locally). Sandbox networks are discovered by name suffix (-sandbox-public,
# -sandbox-internal, or exactly those names); the compose project prefix is not hardcoded.
set -euo pipefail

JENKINS_PROJECT="${JENKINS_PROJECT:-sandbox-jenkins}"
JENKINS_NET="${JENKINS_NET:-sandbox-jenkins-net}"
JENKINS_CTL_NET="${JENKINS_CTL_NET:-sandbox-jenkins-ctl}"
DB_CONTAINER="${DB_CONTAINER:-tpi-sandbox-db}"
TAILNET_IP="${TAILNET_IP:-100.100.100.100}"
PROBE_IMAGE="${PROBE_IMAGE:-busybox:1.37-musl}"
PROBE=exp-isolation-probe
# Containers that must never sit on a Jenkins network.
FORBIDDEN_RE='(^|[-_])(sandbox-)?(db|api|kafka|zookeeper|mesh)([-_]|$)|service-mesh'

failures=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1${2:+: $2}"; failures=$((failures + 1)); }

cleanup() { docker rm -f "$PROBE" >/dev/null 2>&1 || true; return 0; }
trap cleanup EXIT

# 1. Membership.
net_exists=1
for n in "$JENKINS_NET" "$JENKINS_CTL_NET"; do
  if docker network inspect "$n" >/dev/null 2>&1; then pass "1 network $n exists"
  else fail "1 network $n exists" "network not found (start the Jenkins stack)"; net_exists=0; fi
done
if docker network inspect "$JENKINS_CTL_NET" >/dev/null 2>&1; then
  [[ "$(docker network inspect -f '{{.Internal}}' "$JENKINS_CTL_NET")" == true ]] \
    && pass "1 $JENKINS_CTL_NET is internal" || fail "1 $JENKINS_CTL_NET is internal" "Internal=false"
fi

sandbox_nets="$(docker network ls --format '{{.Name}}' | grep -E '(^|-|_)sandbox-(public|internal)$' || true)"
if [[ -z "$sandbox_nets" ]]; then
  fail "1 Sandbox networks found" "no network named *sandbox-public / *sandbox-internal"
fi
for n in $sandbox_nets; do
  bad="$(docker network inspect -f '{{range $id, $c := .Containers}}{{$c.Name}} {{end}}' "$n" | tr ' ' '\n' \
    | while read -r name; do
        [[ -n "$name" ]] || continue
        [[ "$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$name" 2>/dev/null)" == "$JENKINS_PROJECT" ]] && echo "$name" || true
      done | paste -sd, - || true)"
  [[ -z "$bad" ]] && pass "1 no $JENKINS_PROJECT container on $n" || fail "1 Jenkins container on $n" "$bad"
done
for n in "$JENKINS_NET" "$JENKINS_CTL_NET"; do
  docker network inspect "$n" >/dev/null 2>&1 || continue
  bad="$(docker network inspect -f '{{range $id, $c := .Containers}}{{$c.Name}} {{end}}' "$n" | tr ' ' '\n' \
    | grep -E "$FORBIDDEN_RE" | grep -v "^$PROBE\$" | paste -sd, - || true)"
  [[ -z "$bad" ]] && pass "1 no mesh/db/api/kafka/zookeeper on $n" || fail "1 Sandbox container on $n" "$bad"
done

if ((net_exists == 0)); then
  echo "$failures check(s) failed"; exit 1   # checks 2-3 need the probe network
fi

# Setup: temporary probe on the Jenkins agent network (no capabilities, read-only).
docker rm -f "$PROBE" >/dev/null 2>&1 || true
if ! out="$(docker run -d --name "$PROBE" --network "$JENKINS_NET" --add-host host.docker.internal:host-gateway \
    --cap-drop ALL --read-only --security-opt no-new-privileges:true "$PROBE_IMAGE" sleep 600 2>&1)"; then
  fail "0 probe container" "${out##*$'\n'}"; echo "$failures check(s) failed"; exit 1
fi

# must_fail LABEL HOST PORT: the TCP connection must NOT succeed.
must_fail() {
  if docker exec "$PROBE" nc -z -w2 "$2" "$3" >/dev/null 2>&1; then fail "2 $1" "connection to $2:$3 SUCCEEDED (leak)"
  else pass "2 $1 blocked ($2:$3)"; fi
}

# 2. Negative connectivity.
db_ips=""
if docker inspect "$DB_CONTAINER" >/dev/null 2>&1; then
  netns_owner="$DB_CONTAINER"
  net_mode="$(docker inspect -f '{{.HostConfig.NetworkMode}}' "$DB_CONTAINER" 2>/dev/null || true)"
  if [[ "$net_mode" == container:* && -n "${net_mode#container:}" ]]; then
    netns_owner="${net_mode#container:}"
  fi
  db_ips="$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$v.IPAddress}} {{end}}' "$netns_owner" 2>/dev/null || true)"
  must_fail "db by name" "$DB_CONTAINER" 5432
  found_db_ip=0
  for ip in $db_ips; do
    [[ -n "$ip" ]] || continue
    found_db_ip=1
    must_fail "db by IP" "$ip" 5432
  done
  if ((found_db_ip == 0)); then
    fail "2 db IP" "$netns_owner has no IP (is it running?)"
  fi
else
  fail "2 db container" "$DB_CONTAINER not found; start the Sandbox db or set DB_CONTAINER"
fi
gw="$(docker network inspect -f '{{range .IPAM.Config}}{{.Gateway}}{{end}}' "$JENKINS_NET")"
for p in 5432 8092 8093; do
  must_fail "host.docker.internal" host.docker.internal "$p"
  [[ -n "$gw" ]] && must_fail "net gateway" "$gw" "$p"
done
must_fail "tailnet 100.x" "$TAILNET_IP" 80
must_fail "metadata 169.254.169.254" 169.254.169.254 80

# 3. The control network is not visible from the agent network.
if docker exec "$PROBE" nslookup docker-proxy-agents >/dev/null 2>&1; then
  fail "3 docker-proxy-agents resolves from $JENKINS_NET" "the name resolved"
else pass "3 docker-proxy-agents does not resolve from $JENKINS_NET"; fi
if docker exec "$PROBE" nc -z -w2 docker-proxy-agents 2375 >/dev/null 2>&1; then
  fail "3 docker-proxy-agents:2375" "connection SUCCEEDED (leak)"
else pass "3 docker-proxy-agents:2375 unreachable"; fi

# 4. Default deny: a destination/port that is NOT in the flow table must be unreachable, while
# the allowed flows keep working (the controls prove the final DROP did not cut them).
must_fail "external :80 (not allowed)" 1.1.1.1 80
must_fail "external :8443 (not allowed)" 1.1.1.1 8443
if docker exec "$PROBE" nc -z -w2 jenkins 8080 >/dev/null 2>&1; then pass "4 control: controller jenkins:8080 reachable inside $JENKINS_NET"
else fail "4 control: controller jenkins:8080" "unreachable from the agent network (the catch-all DROP may cut intra-subnet traffic)"; fi
if docker exec "$PROBE" nc -z -w2 1.1.1.1 443 >/dev/null 2>&1; then pass "4 control: external 1.1.1.1:443 reachable (allowed exception)"
else echo "NOTE 4 external 1.1.1.1:443 not reachable: cannot prove the 443 exception without internet (not a failure)"; fi

if ((failures > 0)); then echo "$failures check(s) failed"; else echo "all checks passed"; fi
exit $((failures > 0))
