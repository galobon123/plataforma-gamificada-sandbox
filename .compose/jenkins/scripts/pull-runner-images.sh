#!/usr/bin/env bash
# Pulls runner images BY DIGEST on the Docker host (HU-5.7-T4). The agents never pull: the runner
# proxies allow no `images/create`, so a digest missing on the host makes the grader-agent publish
# RUNNER_UNAVAILABLE. Run this before the first job that uses a new catalog digest.
#   GHCR_USER=<user> GHCR_TOKEN=<read:packages token> \
#     .compose/jenkins/scripts/pull-runner-images.sh ghcr.io/<owner>/<image>@sha256:<64 hex> [...]
# Only `<repo>@sha256:<64 lowercase hex>` is accepted; tags are refused. All references are validated
# before anything touches Docker.
# Login happens HERE, on the host, never inside Jenkins. The token comes from the environment and is
# fed to `docker login --password-stdin`: it is never in argv, never printed (xtrace is off) and the
# login is removed with `docker logout` on exit, also when a pull fails.
# Arguments are required on purpose: the digests in use are the catalog's (profiles), and the
# RUNNER_IMAGE default in docker-compose.jenkins.yml is a shell-style `${VAR:-default}` inside YAML
# that is not worth parsing here. List the digests explicitly.
# Inputs (env): GHCR_USER, GHCR_TOKEN (both required).
set -euo pipefail
set +x

usage() {
  echo "Usage: GHCR_USER=<user> GHCR_TOKEN=<token> $0 <repo>@sha256:<64 hex> [<repo>@sha256:<64 hex> ...]" >&2
  exit 2
}

(($# > 0)) || usage

re='^[a-z0-9]+([._-][a-z0-9]+)*(:[0-9]+)?(/[a-z0-9]+([._-][a-z0-9]+)*)+@sha256:[0-9a-f]{64}$'
for ref in "$@"; do
  [[ $ref =~ $re ]] || { echo "Refused '$ref': expected <repo>@sha256:<64 lowercase hex> (tags are not accepted)" >&2; exit 2; }
  [[ ${ref%%/*} == *[.:]* ]] || { echo "Refused '$ref': the registry host must be explicit (e.g. ghcr.io/...)" >&2; exit 2; }
done

: "${GHCR_USER:?set GHCR_USER (registry user)}"
: "${GHCR_TOKEN:?set GHCR_TOKEN (registry token with read access to the images)}"

# One login per registry host of the references (the first path part when it looks like a host).
declare -A hosts=()
for ref in "$@"; do
  hosts[${ref%%/*}]=1
done

logged_in=()
cleanup() {
  local h
  for h in ${logged_in[@]+"${logged_in[@]}"}; do docker logout "$h" >/dev/null 2>&1 || true; done
}
trap cleanup EXIT

for h in "${!hosts[@]}"; do
  printf '%s' "$GHCR_TOKEN" | docker login "$h" --username "$GHCR_USER" --password-stdin >/dev/null
  logged_in+=("$h")
done

for ref in "$@"; do
  echo "Pulling $ref"
  docker pull "$ref"
done
echo "Done: $# image(s) pulled."
