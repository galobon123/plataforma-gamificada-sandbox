#!/usr/bin/env bash
# Checks that every runner image digest a grading run can select is present on this Docker host.
#   PROFILES_FILE=<file|-> .compose/jenkins/scripts/verify-runner-images.sh [<repo>@sha256:<64 hex> ...]
# The grader agent never pulls images (the runner proxy denies `images/create`), so a digest missing on
# the host makes the job publish RUNNER_UNAVAILABLE, an INFRA_ERROR for the whole job. Run this on the
# Jenkins host before relying on sandbox.composition.* (docs/app_doc/composition-activation-runbook.md).
#
# Which images a grading run can select:
#   - the runner image of the job's grading profile (a component without `stack_id` runs with it), and
#   - the runner image of the profile every stack in web-stacks-v1.json points to (`grading_profile`).
# The desktop toolchain image is not a runner of any grading job and is not checked.
#
# Where the digests come from. The deployed profile catalog is the table `grading_profile` of the API
# database, seeded by Flyway and editable through the admin API. `data.sql` is a local seed and is not
# applied in production; this script does not read it. The operator provides the ACTIVE profiles, in one of
# two formats (see the runbook for the exact commands):
#   1. Plain list, one `<profile id> <repo>@sha256:<64 hex>` line per active profile (for example the output of
#      `psql -At -F ' ' -c "SELECT id, image FROM grading_profile WHERE active ORDER BY id"`).
#   2. The JSON of `GET <private-path>/admin/grading/profiles`, i.e. {"profiles": [{"id", "active", "image", ...}]}.
#      It lists inactive profiles too, so only `active` ones are used. Needs `jq`; without it the script exits 2.
# Blank lines and `#` lines of a plain list are ignored; the last line is read even without a trailing newline.
# Every plain line needs the profile id: the stack check (every grading_profile that web-stacks-v1.json
# references must be in the list) cannot run on a list of images only, so such a file is refused with exit 2
# instead of being checked partially. Without PROFILES_FILE the script also stops with exit 2.
# Digests passed as arguments are checked in addition.
#
# Each digest is checked with `docker image inspect` (read-only, never pulls). Exit 0 when all are present,
# 1 when any is missing or a stack profile is not in the list (the fix command is printed), 2 on a usage or
# source error.
# Inputs (env): PROFILES_FILE (required, `-` reads stdin), WEB_STACKS_JSON (optional, overrides the stacks file).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../../.." && pwd)"
WEB_STACKS_JSON="${WEB_STACKS_JSON:-$repo/api/src/main/resources/web-stacks-v1.json}"
PROFILES_FILE="${PROFILES_FILE:-}"

die() { echo "$1" >&2; exit 2; }

ref_re='^[a-z0-9]+([._-][a-z0-9]+)*(:[0-9]+)?(/[a-z0-9]+([._-][a-z0-9]+)*)+@sha256:[0-9a-f]{64}$'
for ref in "$@"; do
  [[ $ref =~ $ref_re ]] || die "Refused '$ref': expected <repo>@sha256:<64 lowercase hex> (tags are not accepted)"
done

[[ -n $PROFILES_FILE ]] || die "PROFILES_FILE is not set: the job profile images are not in the repository. Export the active profiles of the deployed catalog (see the header of this script) and rerun with PROFILES_FILE=<file>. Refusing to pass on a partial list."
[[ $PROFILES_FILE == - || -r $PROFILES_FILE ]] || die "Cannot read PROFILES_FILE: $PROFILES_FILE"
[[ -r $WEB_STACKS_JSON ]] || die "Cannot read the web stacks: $WEB_STACKS_JSON"
command -v docker >/dev/null 2>&1 || die "docker not found: run this on the Jenkins Docker host"

if [[ $PROFILES_FILE == - ]]; then profiles_raw="$(cat)"; else profiles_raw="$(cat "$PROFILES_FILE")"; fi
profiles_text=$profiles_raw
# The admin endpoint answers JSON: flatten its active profiles into the `<id> <image>` lines of the plain format.
if [[ $profiles_raw =~ ^[[:space:]]*[\{\[] ]]; then
  command -v jq >/dev/null 2>&1 || die "The profile list is JSON but jq is not installed: install jq or export the plain '<id> <image>' list (see the header of this script)."
  profiles_text="$(printf '%s' "$profiles_raw" | jq -r '(if type == "object" then .profiles else . end)[] | select(.active == true) | "\(.id) \(.image // "")"')" \
    || die "The profile list is not the JSON of GET .../admin/grading/profiles ({\"profiles\": [{\"id\", \"active\", \"image\"}]})"
fi

images=()
listed_ids=()
while IFS= read -r line || [[ -n $line ]]; do
  line=${line%$'\r'}
  read -r first second extra <<<"$line" || true
  [[ -z ${first:-} || $first == \#* ]] && continue
  [[ -n ${second:-} ]] || die "Refused profile line '$first': every line must be '<profile id> <image>'. The stack check needs the ids, so a list of images only is refused instead of being checked partially."
  [[ -z ${extra:-} ]] || die "Refused profile line '$first $second $extra': expected '<profile id> <image>'"
  listed_ids+=("$first")
  ref=$second
  [[ $ref =~ $ref_re ]] || die "Refused '$ref' in the profile list: expected <repo>@sha256:<64 lowercase hex>"
  images+=("$ref")
done <<<"$profiles_text"
((${#images[@]} > 0)) || die "The profile list is empty: no image to check. Refusing to pass."

# Every profile a stack points to must be an active profile of the list.
stack_missing=()
mapfile -t stack_profiles < <(grep -oE '"grading_profile": *"[a-z0-9-]+"' "$WEB_STACKS_JSON" | sed -E 's/.*: *"([^"]+)"/\1/' | sort -u)
((${#stack_profiles[@]} > 0)) || die "No grading_profile found in $WEB_STACKS_JSON"
for profile in "${stack_profiles[@]}"; do
  printf '%s
' "${listed_ids[@]}" | grep -qxF "$profile" || stack_missing+=("$profile")
done
images+=("$@")

mapfile -t images < <(printf '%s\n' "${images[@]}" | sort -u)

missing=()
for profile in ${stack_missing[@]+"${stack_missing[@]}"}; do
  echo "FAIL stack profile '$profile' (web-stacks-v1.json) is not an active profile in the provided list"
done
for ref in "${images[@]}"; do
  if docker image inspect "$ref" >/dev/null 2>&1; then
    echo "PASS present $ref"
  else
    echo "FAIL missing $ref"
    missing+=("$ref")
  fi
done

if ((${#stack_missing[@]} > 0)); then
  echo "${#stack_missing[@]} stack profile(s) are not active in the deployed catalog: stacks that select them fail with their profile unavailable."
fi
if ((${#missing[@]} > 0)); then
  echo "${#missing[@]} of ${#images[@]} runner image(s) missing. Pull them on this host (the agent never does):"
  echo "  GHCR_USER=<user> GHCR_TOKEN=<read:packages token> $here/pull-runner-images.sh ${missing[*]}"
fi
if ((${#missing[@]} > 0 || ${#stack_missing[@]} > 0)); then
  exit 1
fi
echo "all ${#images[@]} runner image(s) present"
