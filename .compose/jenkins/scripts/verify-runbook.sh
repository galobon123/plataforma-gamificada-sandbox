#!/usr/bin/env bash
# Mechanical checks for the Jenkins runbook (HU-5.7-T4, checks 1-7 of odd/tasks/hu-5-7-t4-jenkins-runbook.md).
#   .compose/jenkins/scripts/verify-runbook.sh
# Needs only bash, git, grep, awk and sed. No Docker daemon: pull-runner-images.sh is run against a
# stub `docker` that lives in a temp dir (removed on exit) and is first on PATH.
#
# Checks: (1) every file, script, service, network, volume and variable named in backticks in
# .compose/jenkins/README.md exists in the repo, unless its line says PENDING; (2) the sections the
# spec lists are headings; (3) the threat table has 4 columns, 7 threat rows and existing scripts;
# (4) the four residual risks are written; (5) 02-arquitectura.md differs from BASE_REF only by one
# paragraph and one Mermaid block in section 6; (6) pull-runner-images.sh behaviour; (7) bash -n.
#
# Inputs (env, optional): BASE_REF (default feature/hu-5-7-t3-ephemeral-agents, falls back to
# origin/develop then develop), MERMAID_PARSE=1 to also try to parse the diagram with
# `npx @mermaid-js/mermaid-cli` (needs network and a browser; otherwise only the structure is checked).
# Exit 0 only if every check passes.
set -euo pipefail

ROOT=$(git -C "$(dirname "${BASH_SOURCE[0]}")" rev-parse --show-toplevel)
JENKINS_DIR=$ROOT/.compose/jenkins
README=$JENKINS_DIR/README.md
ARCH=$ROOT/doc-sandbox/arquitectura/02-arquitectura.md
PULL=$JENKINS_DIR/scripts/pull-runner-images.sh
SELF=$JENKINS_DIR/scripts/verify-runbook.sh
BASE_REF=${BASE_REF:-feature/hu-5-7-t3-ephemeral-agents}
failures=0

pass() { echo "PASS $1"; }
fail() { echo "FAIL $1${2:+: $2}"; failures=$((failures + 1)); }

TMP=$(mktemp -d)
# shellcheck disable=SC2317  # invoked by the EXIT trap
cleanup() { rm -rf "$TMP"; }
trap cleanup EXIT

# ---------------------------------------------------------------- 1. names exist
# Inline backticks outside fenced blocks; fenced blocks are only scanned for .compose/ paths.
check_names() {
  if [[ ! -f $README ]]; then fail "1 README exists" "$README missing"; return; fi
  local prose="$TMP/prose.txt" missing="" tok
  awk '/^```/ {f = !f; next} !f' "$README" >"$prose"
  # Search set for identifiers: compose side, the api and the agent sources. Never .env* files.
  local -a roots=("$ROOT/.compose" "$ROOT/api/src/main" "$ROOT/grader-agent/src/main")
  exists_in_repo() { grep -rqF --exclude='.env*' --exclude=README.md --exclude=verify-runbook.sh -- "$1" "${roots[@]}" 2>/dev/null; }
  while IFS=$'\t' read -r tok line; do
    [[ $line == *PENDING* ]] && continue
    [[ $tok == .compose/jenkins/.env || $tok == .compose/jenkins/secrets/* ]] && continue  # git-ignored runtime files
    case $tok in
      *.sh|*.yml|*.yaml|*.md|*.txt|*/Dockerfile|Dockerfile|.compose/*)
        [[ -e $ROOT/$tok || -e $JENKINS_DIR/$tok || -e $JENKINS_DIR/scripts/$tok || -e $ROOT/.compose/$tok \
          || -e $ROOT/${tok#../} || -e $JENKINS_DIR/controller/$tok || -e $JENKINS_DIR/agent/$tok || -e $ROOT/odd/tasks/$tok || -e $ROOT/doc-sandbox/arquitectura/$tok ]] \
          || missing+=" $tok" ;;
      *) exists_in_repo "$tok" || missing+=" $tok" ;;
    esac
  done < <(
    # Checkable tokens: UPPER_SNAKE variables, kebab/snake names of services, networks, volumes.
    # shellcheck disable=SC2016  # backticks are literal here
    grep -nE '`[^`]+`' "$prose" | while IFS= read -r l; do
      body=${l#*:}
      while read -r t; do printf '%s\t%s\n' "$t" "$body"; done < <(
        # shellcheck disable=SC2016
        grep -oE '`[^` ]+`' <<<"$body" | tr -d '`' \
          | grep -E '^([A-Z][A-Z0-9_]{3,}|[A-Za-z0-9_./-]+\.(sh|yml|yaml|md|txt)|\.compose/[A-Za-z0-9_./-]+|docker-proxy-[a-z]+|sandbox-jenkins-[a-z]+|runner-socket|jenkins_home|agent-image)$' \
          | grep -vE '^(HTTP|GET|POST|PUT|DELETE|HEAD|TCP|TODO|NOTE|PENDING|HS256|JSON|TTL|PATH)$' || true)
    done
  )
  while read -r tok; do
    # Git-ignored runtime files (local env file and secret files) are created by the operator.
    [[ $tok == .compose/jenkins/.env || $tok == .compose/jenkins/secrets/* ]] && continue
    [[ -e $ROOT/$tok || -e $ROOT/${tok%%[*]*} ]] || missing+=" $tok"
  done < <(grep -oE '\.compose/[A-Za-z0-9_./-]*[A-Za-z0-9_]' "$README" | sort -u \
            | while read -r p; do grep -F "$p" "$README" | grep -q PENDING || echo "$p"; done)
  if [[ -z $missing ]]; then pass "1 every named file, service, network, volume and variable exists"
  else fail "1 names that do not exist (or are not marked PENDING):" "$(tr ' ' '\n' <<<"$missing" | sort -u | tr '\n' ' ')"; fi
}
check_names

# ---------------------------------------------------------------- 2. sections
check_sections() {
  [[ -f $README ]] || { fail "2 sections" "README missing"; return; }
  local ok=1 s
  local -a sections=(
    'Host prerequisites' 'Start and stop' 'Variables' 'Secrets' 'Rotat' 'Runner images' 'JENKINS destination'
    'Cutover' 'Backup' 'Sweep' 'Updat' 'Troubleshooting' 'Threats and mitigations' 'Residual risks'
    'Known limitations' 'Table of contents')
  for s in "${sections[@]}"; do
    grep -qiE "^#{1,4} .*${s}" "$README" || { fail "2 heading missing" "$s"; ok=0; }
  done
  ((ok)) && pass "2 all ${#sections[@]} required headings exist"
  return 0
}
check_sections

# ---------------------------------------------------------------- 3. threat table
check_threat_table() {
  [[ -f $README ]] || { fail "3 threat table" "README missing"; return; }
  local table="$TMP/threats.txt" header cols rows=0 bad="" row name scripts s ok=1
  awk '/^#{1,4} .*Threats and mitigations/ {on=1; next} on && /^#{1,4} / {exit} on && /^\|/' "$README" >"$table"
  header=$(head -1 "$table")
  cols=$(awk -F'|' '{print NF-2}' <<<"$header")
  if [[ $cols -eq 4 ]] && grep -qi threat <<<"$header" && grep -qi mitigation <<<"$header" \
     && grep -qiE 'verif' <<<"$header" && grep -qi residual <<<"$header"; then
    pass "3 threat table has the 4 columns (threat, mitigation, how it is verified, residual risk)"
  else fail "3 threat table header" "got: ${header:-none}"; ok=0; fi
  local -a threats=('docker\.sock' 'student code' 'token theft' 'lateral movement' 'persistence' 'supply chain' 'Jenkins UI')
  for name in "${threats[@]}"; do
    row=$(tail -n +3 "$table" | grep -iE "^\| *\**${name}" || true)
    if [[ -z $row ]]; then fail "3 threat row missing" "$name"; ok=0; continue; fi
    rows=$((rows + 1))
    [[ $(awk -F'|' '{print NF-2}' <<<"$row") -eq 4 ]] || { bad+=" $name(cols)"; continue; }
    scripts=$(awk -F'|' '{print $4}' <<<"$row" | grep -oE '[A-Za-z0-9_.-]+\.sh' || true)
    [[ -n $scripts ]] || { bad+=" $name(no script)"; continue; }
    for s in $scripts; do
      [[ -e $JENKINS_DIR/$s || -e $JENKINS_DIR/scripts/$s ]] || bad+=" $name($s missing)"
    done
  done
  if ((rows == 7 && ok)); then pass "3 7 threat rows present"; fi
  if [[ -z $bad ]]; then pass "3 every threat row names an existing verification script"
  else fail "3 threat rows with problems" "$bad"; fi
}
check_threat_table

# ---------------------------------------------------------------- 4. residual risks
check_residual() {
  [[ -f $README ]] || { fail "4 residual risks" "README missing"; return; }
  local ok=1 label re flat="$TMP/readme.flat"
  tr '\n' ' ' <"$README" | tr -s ' ' >"$flat"
  local -a risks=(
    "create body not inspected|do not inspect the .create. body"
    "controller can create arbitrary containers|arbitrary containers"
    "new catalog digest needs a host pull|catalog digest"
    "daemon or kernel compromise (rootless, gVisor, Sysbox)|kernel.*(rootless|gVisor|Sysbox)|(rootless|gVisor|Sysbox).*kernel")
  for r in "${risks[@]}"; do
    label=${r%%|*}; re=${r#*|}
    grep -qiE "$re" "$flat" || { fail "4 residual risk missing" "$label"; ok=0; }
  done
  ((ok)) && pass "4 the four residual risks are written"
  # Accepted by the user (T3): agents run without a read-only rootfs and without a pids limit.
  if grep -qiE 'ACCEPTED' "$README" && grep -qi 'pids limit' "$README" && grep -qiE 'read-only root ?(file ?system|fs)' "$README" \
     && grep -qi 'default-pids-limit' "$README" && grep -qF 'PR #358' "$README"; then
    pass "4 the ACCEPTED agent hardening gap (no pids limit, no read-only rootfs) is documented with follow-ups"
  else fail "4 accepted risk" "README must state the ACCEPTED lack of a pids limit and read-only rootfs, default-pids-limit and PR #358"; fi
  if awk '/^\| Persistence/' "$README" | grep -qi 'pids' && awk '/^\| Lateral/' "$README" | grep -qi 'pids'; then
    pass "4 the persistence/availability threat rows mention the pids gap"
  else fail "4 threat table" "the persistence and lateral movement rows must mention the pids limit gap"; fi
  return 0
}
check_residual

# ---------------------------------------------------------------- 5. architecture doc diff
check_arch() {
  local base=$BASE_REF r
  if ! git -C "$ROOT" rev-parse --verify -q "$base^{commit}" >/dev/null; then
    for r in origin/develop develop; do
      git -C "$ROOT" rev-parse --verify -q "$r^{commit}" >/dev/null && { base=$r; break; }
    done
  fi
  git -C "$ROOT" rev-parse --verify -q "$base^{commit}" >/dev/null || { fail "5 base ref" "$BASE_REF not found, set BASE_REF"; return; }
  local s6 s6end diff="$TMP/arch.diff"
  s6=$(grep -n '^## 6\. ' "$ARCH" | head -1 | cut -d: -f1)
  s6end=$(awk -v s="$s6" 'NR > s && /^### Cat/ {print NR; exit}' "$ARCH")
  git -C "$ROOT" diff -U0 "$base" -- doc-sandbox/arquitectura/02-arquitectura.md >"$diff"
  if [[ ! -s $diff ]]; then fail "5 02-arquitectura.md" "no change against $base"; return; fi
  if grep -qE '^-[^-]' "$diff"; then fail "5 02-arquitectura.md" "lines were removed or modified"; return; fi
  local outside="" start count
  while read -r start count; do
    count=${count:-1}
    ((count == 0)) && continue
    if ((start < s6 || start + count - 1 >= s6end)); then outside+=" +$start,$count"; fi
  done < <(grep -E '^@@' "$diff" | sed -E 's/^@@ [^+]*\+([0-9]+)(,([0-9]+))? @@.*/\1 \3/')
  if [[ -n $outside ]]; then fail "5 02-arquitectura.md hunks outside section 6 (lines $s6-$s6end)" "$outside"; return; fi
  pass "5 02-arquitectura.md changes only inside section 6 (lines $s6-$s6end), additions only"
  local added="$TMP/arch.added"
  grep -E '^\+[^+]' "$diff" | sed 's/^+//' >"$added"
  if [[ $(grep -c '^```mermaid' "$added") -eq 1 ]] && grep -qE '^\s*(flowchart|sequenceDiagram)' "$added"; then
    pass "5 exactly one Mermaid block (flowchart or sequenceDiagram) was added"
  else fail "5 Mermaid block" "expected exactly one flowchart/sequenceDiagram block in the added lines"; fi
  if grep -q 'security\.agent\.jobtoken' "$added" && grep -q 'grading\.adapter\.jenkins' "$added"; then
    pass "5 the paragraph names security.agent.jobtoken and grading.adapter.jenkins"
  else fail "5 paragraph" "must name security.agent.jobtoken and grading.adapter.jenkins"; fi
  local mm="$TMP/diagram.mmd"
  awk '/^```mermaid/ {on=1; next} /^```/ {on=0} on' "$added" >"$mm"
  if [[ ${MERMAID_PARSE:-0} == 1 ]]; then
    if (cd "$TMP" && npx -y @mermaid-js/mermaid-cli@11.4.2 -i "$mm" -o "$TMP/diagram.svg" >/dev/null 2>&1); then
      pass "5 Mermaid diagram parses (mermaid-cli)"
    else fail "5 Mermaid diagram" "mermaid-cli could not render it"; fi
  else
    echo "NOTE 5 Mermaid syntax not parsed (set MERMAID_PARSE=1; needs npx, network and a browser); structure checked only"
  fi
}
check_arch

# ---------------------------------------------------------------- 6. pull-runner-images.sh
DIGEST=$(printf 'a%.0s' {1..64})
REF="ghcr.io/example/runner@sha256:$DIGEST"
SECRET='s3cr3t-T0KEN-do-not-print'

make_stub() {
  mkdir -p "$TMP/bin"
  cat >"$TMP/bin/docker" <<'STUB'
#!/usr/bin/env bash
# Stub: records argv (one call per line), stdin of `login`, and fails `pull` of refs containing "fail".
printf '%s\n' "$*" >>"$STUB_LOG"
case "${1:-}" in
  login) cat >"$STUB_STDIN" ;;
  pull) [[ "${2:-}" == *fail* ]] && exit 1 ;;
esac
exit 0
STUB
  chmod +x "$TMP/bin/docker"
}

# run_pull ARGS... : runs the script with the stub first on PATH; sets rc and out; resets logs.
run_pull() {
  : >"$TMP/calls.log"; : >"$TMP/stdin.log"
  rc=0
  out=$(PATH="$TMP/bin:$PATH" STUB_LOG="$TMP/calls.log" STUB_STDIN="$TMP/stdin.log" \
        GHCR_USER=${GHCR_USER-alice} GHCR_TOKEN=${GHCR_TOKEN-$SECRET} bash "${PULL_RUNNER:-$PULL}" "$@" 2>&1) || rc=$?
}
calls() { cat "$TMP/calls.log"; }
line_of() { grep -n -m1 -E "$1" "$TMP/calls.log" | cut -d: -f1; }

check_pull() {
  if [[ ! -f $PULL ]]; then fail "6 pull-runner-images.sh exists" "$PULL missing"; return; fi
  make_stub
  run_pull
  if ((rc != 0)) && grep -qi usage <<<"$out" && [[ -z $(calls) ]]; then pass "6a no arguments: usage and non-zero, docker untouched"
  else fail "6a no arguments" "rc=$rc out=${out:0:120} calls=$(calls)"; fi
  local bad
  for bad in "ghcr.io/example/runner:latest" "ghcr.io/example/runner@sha256:abc" "ghcr.io/example/runner@sha256:${DIGEST}0" \
             "ghcr.io/example/runner@sha256:${DIGEST^^}" "@sha256:$DIGEST" "ghcr.io/example/runner@sha512:$DIGEST"; do
    run_pull "$bad"
    if ((rc != 0)) && grep -qF "$bad" <<<"$out" && [[ -z $(calls) ]]; then pass "6b rejected without touching docker: ${bad:0:60}"
    else fail "6b reference not refused" "$bad rc=$rc calls=$(calls)"; fi
  done
  run_pull "$REF" "ghcr.io/example/runner:latest"
  if ((rc != 0)) && [[ -z $(calls) ]]; then pass "6c one bad reference among valid ones: nothing is logged in or pulled"
  else fail "6c mixed references" "rc=$rc calls=$(calls)"; fi
  GHCR_TOKEN='' run_pull "$REF"
  if ((rc != 0)) && grep -q GHCR_TOKEN <<<"$out" && ! grep -q '^login' "$TMP/calls.log"; then pass "6d missing GHCR_TOKEN: clear message, no login"
  else fail "6d missing credentials" "rc=$rc out=${out:0:120}"; fi

  run_pull "$REF"
  local l p o
  l=$(line_of '^login'); p=$(line_of "^pull $REF\$"); o=$(line_of '^logout')
  if ((rc == 0)) && [[ -n $l && -n $p && -n $o ]] && ((l < p && p < o)); then pass "6e valid reference: login, then pull <ref>, then logout, exit 0"
  else fail "6e happy path" "rc=$rc calls=$(calls | tr '\n' ';')"; fi
  if grep -q -- '--password-stdin' <<<"$(grep '^login' "$TMP/calls.log")" && [[ $(cat "$TMP/stdin.log") == "$SECRET" ]]; then
    pass "6f login reads the secret from stdin (--password-stdin)"
  else fail "6f password via stdin" "login=$(grep '^login' "$TMP/calls.log") stdin='$(cat "$TMP/stdin.log")'"; fi
  if ! grep -qF "$SECRET" "$TMP/calls.log" && ! grep -qF "$SECRET" <<<"$out"; then pass "6g the secret is neither in docker's argv nor in the output"
  else fail "6g secret leaked" "found in argv or output"; fi
  run_pull "$REF" "ghcr.io/example/other@sha256:$DIGEST"
  if ((rc == 0)) && [[ $(grep -c '^pull ' "$TMP/calls.log") -eq 2 && $(grep -c '^login' "$TMP/calls.log") -eq 1 ]]; then
    pass "6h two references: one login, two pulls"
  else fail "6h several references" "rc=$rc calls=$(calls | tr '\n' ';')"; fi
  # Under bash -x the credentials must still not be traced (the script runs `set +x`).
  : >"$TMP/calls.log"; : >"$TMP/stdin.log"; rc=0
  out=$(PATH="$TMP/bin:$PATH" STUB_LOG="$TMP/calls.log" STUB_STDIN="$TMP/stdin.log" GHCR_USER=alice GHCR_TOKEN=$SECRET \
        bash -x "$PULL" "$REF" 2>&1) || rc=$?
  if ((rc == 0)) && ! grep -qF "$SECRET" <<<"$out"; then pass "6i bash -x does not trace the secret"
  else fail "6i xtrace" "rc=$rc or the secret appeared in the trace"; fi
  run_pull "ghcr.io/example/fail@sha256:$DIGEST"
  if ((rc != 0)) && grep -q '^logout' "$TMP/calls.log"; then pass "6j a failed pull exits non-zero and still logs out"
  else fail "6j failed pull" "rc=$rc calls=$(calls | tr '\n' ';')"; fi
}
check_pull

# ---------------------------------------------------------------- 7. bash -n
for f in "$PULL" "$SELF"; do
  if [[ ! -f $f ]]; then fail "7 bash -n ${f##*/}" "file missing"
  elif bash -n "$f" 2>"$TMP/syntax.err"; then pass "7 bash -n ${f##*/}"
  else fail "7 bash -n ${f##*/}" "$(head -1 "$TMP/syntax.err")"; fi
done

if ((failures > 0)); then echo "$failures check(s) failed"; else echo "all checks passed"; fi
exit $((failures > 0))
