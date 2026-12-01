#!/usr/bin/env bash
# Host firewall for the Jenkins networks (HU-5.7-T2). Idempotent; needs root on Linux
# (iptables), NOT applied by compose. Verify the effect with verify-isolation.sh.
#   sudo .compose/jenkins/scripts/apply-host-firewall.sh
#   DRY_RUN=1 .compose/jenkins/scripts/apply-host-firewall.sh   # prints the commands, no root
#
# Flow table (everything not listed is denied to the Jenkins subnet J = sandbox-jenkins-net):
#   J  -> Sandbox networks (sandbox-public/-internal subnets)   DROP   (DOCKER-USER)
#   J  -> any :5432 :8092 :8093 (db, api published ports)       DROP   (DOCKER-USER, after DNAT)
#   J  -> this host's own IPs :5432 :8092 :8093                 DROP   (INPUT: DOCKER-USER does
#                                                                       not see host-local traffic)
#   J  -> 100.64.0.0/10 (tailnet), 169.254.0.0/16 (metadata)    DROP   (DOCKER-USER)
#   J  -> established/related, DNS (53), 443 outbound           ACCEPT (DOCKER-USER, after the DROPs)
#   J  -> J (controller <-> agents, WebSocket 8080)             ACCEPT (DOCKER-USER, after 443)
#   J  -> anything else (e.g. :80, arbitrary ports)             DROP   (DOCKER-USER, FINAL rule for J:
#                                                                       default deny)
#   controller -> docker-proxy-agents (sandbox-jenkins-ctl, internal) and api -> controller
#   (published port, host INPUT path) never traverse the J catch-all.
# The catch-all is safe because the J -> J ACCEPT sits before it: with br_netfilter, traffic
# between containers of the same bridge also crosses DOCKER-USER and would otherwise be cut.
# The INPUT rule below is NOT default-deny: host-bound traffic stays port-based (5432/8092/8093).
#
# Order matters: DOCKER-USER is evaluated top-down and the ACCEPT of 443 would bypass the DROPs
# of the metadata or Sandbox ranges, so the rules are inserted at fixed positions (1..N) and
# each one is first checked with `iptables -C`, so a re-run adds nothing. The final DROP lands
# at the last position, before Docker's trailing `-j RETURN`, so on a host that already has the
# previous rules a re-run only inserts the two new ones right after them. IPv6 is not handled.
#
# RE-RUN this script whenever a Sandbox network is recreated (its subnet may change) or
# JENKINS_NET_SUBNET changes. Old rules for a previous subnet are not removed: delete them with
# `iptables -D` (list them with `iptables -S DOCKER-USER`).
# Persistence is NOT done here (rules vanish on reboot or on a Docker restart that rebuilds
# DOCKER-USER): after applying, save with `netfilter-persistent save` (iptables-persistent),
# or run this script at boot (systemd unit / cron @reboot).
#
# Inputs (env, optional): DRY_RUN=1, JENKINS_NET (sandbox-jenkins-net), IPTABLES (iptables),
# DB_CONTAINER (tpi-sandbox-db).
set -euo pipefail

JENKINS_NET="${JENKINS_NET:-sandbox-jenkins-net}"
IPT="${IPTABLES:-iptables}"
DRY_RUN="${DRY_RUN:-}"
PORTS=5432,8092,8093
DB_CONTAINER="${DB_CONTAINER:-tpi-sandbox-db}"

if [[ -z "$DRY_RUN" && "$(id -u)" != 0 ]]; then
  echo "ERROR: apply-host-firewall.sh must run as root (try: sudo $0). Use DRY_RUN=1 to print the commands without root." >&2
  exit 1
fi

subnet_of() { docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}} {{end}}' "$1" | tr ' ' '\n' | grep -E '^[0-9.]+/[0-9]+$' || true; }

jenkins_subnet="$(subnet_of "$JENKINS_NET" | head -1)"
[[ -n "$jenkins_subnet" ]] || { echo "ERROR: network $JENKINS_NET not found or without an IPv4 subnet (start the Jenkins stack)" >&2; exit 1; }
# Sandbox networks by name suffix; the compose project prefix is not hardcoded.
sandbox_nets="$(docker network ls --format '{{.Name}}' | grep -E '(^|-|_)sandbox-(public|internal)$' || true)"
[[ -n "$sandbox_nets" ]] || { echo "ERROR: no Sandbox network (*sandbox-public / *sandbox-internal) found" >&2; exit 1; }
# In hybrid mode (mesh sidecar), the db shares the network namespace of the mesh container.
# Include any networks connected to the netns owner so their subnets are also blocked.
if docker inspect "$DB_CONTAINER" >/dev/null 2>&1; then
  net_mode="$(docker inspect -f '{{.HostConfig.NetworkMode}}' "$DB_CONTAINER" 2>/dev/null || true)"
  if [[ "$net_mode" == container:* && -n "${net_mode#container:}" ]]; then
    netns_owner="${net_mode#container:}"
    owner_nets="$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' "$netns_owner" 2>/dev/null || true)"
    sandbox_nets="$(printf '%s\n%s\n' "$sandbox_nets" "$owner_nets" | tr ' ' '\n' | grep -v '^$' | sort -u || true)"
  fi
fi
sandbox_subnets="$(for n in $sandbox_nets; do subnet_of "$n"; done | sort -u)"
[[ -n "$sandbox_subnets" ]] || { echo "ERROR: the Sandbox networks have no IPv4 subnet" >&2; exit 1; }

echo "# jenkins subnet: $jenkins_subnet"
echo "# sandbox subnets: $(paste -sd' ' <<<"$sandbox_subnets")"

# rule CHAIN POSITION SPEC...: insert SPEC at POSITION unless already present.
rule() {
  local chain="$1" pos="$2"; shift 2
  if [[ -n "$DRY_RUN" ]]; then
    echo "$IPT -C $chain $* 2>/dev/null || $IPT -I $chain $pos $*"
  elif "$IPT" -C "$chain" "$@" 2>/dev/null; then
    echo "present: $chain $*"
  else
    "$IPT" -I "$chain" "$pos" "$@"; echo "added:   $chain $*"
  fi
}

pos=1
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -m conntrack --ctstate ESTABLISHED,RELATED -j ACCEPT
for s in $sandbox_subnets; do
  rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -d "$s" -j DROP
done
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -p tcp -m multiport --dports "$PORTS" -j DROP
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -d 100.64.0.0/10 -j DROP
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -d 169.254.0.0/16 -j DROP
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -p udp --dport 53 -j ACCEPT
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -p tcp --dport 53 -j ACCEPT
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -p tcp --dport 443 -j ACCEPT
# Intra-subnet traffic (controller <-> agents) must be accepted BEFORE the catch-all.
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -d "$jenkins_subnet" -j ACCEPT
# Default deny for J: must stay the LAST J rule.
rule DOCKER-USER $((pos++)) -s "$jenkins_subnet" -j DROP
# Traffic to the host itself (published ports on 0.0.0.0, loopback-bound services via the
# bridge gateway) goes through INPUT, not DOCKER-USER.
rule INPUT 1 -s "$jenkins_subnet" -m addrtype --dst-type LOCAL -p tcp -m multiport --dports "$PORTS" -j DROP

[[ -n "$DRY_RUN" ]] || echo "done; verify with verify-isolation.sh, persist with: netfilter-persistent save"
