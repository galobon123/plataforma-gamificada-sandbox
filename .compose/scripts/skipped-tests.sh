#!/usr/bin/env bash
# Resume los tests saltados por modulo a partir de los reportes de surefire.
#   .compose/scripts/skipped-tests.sh [modulo ...]     (default: runner grader-agent)
# Correlo despues de `./mvnw -B verify`. Fuera de Linux los tests del runner y del agente que
# necesitan `setsid`, mkfifo o POSIX se saltan en silencio (issue #556): este resumen los hace
# visibles. Sale con 0 siempre: informa, no falla el build.
set -euo pipefail

repo="$(cd "$(dirname "$0")/../.." && pwd)"
modules=("$@")
[ ${#modules[@]} -gt 0 ] || modules=(runner grader-agent)

for m in "${modules[@]}"; do
  dir="$repo/$m/target/surefire-reports"
  if ! compgen -G "$dir/TEST-*.xml" > /dev/null; then
    echo "$m: sin reportes de surefire (corre ./mvnw -B verify antes)"
    continue
  fi
  awk -v m="$m" '
    /<testsuite / {
      t = $0; sub(/.*[ ]tests="/, "", t); sub(/".*/, "", t)
      s = $0; sub(/.*[ ]skipped="/, "", s); sub(/".*/, "", s)
      n = $0; sub(/.*[ ]name="/, "", n); sub(/".*/, "", n)
      tests += t; skipped += s
      if (s > 0) detail = detail sprintf("    %3d  %s\n", s, n)
    }
    END {
      printf "%s: %d tests, %d saltados\n", m, tests, skipped
      if (detail != "") printf "%s", detail
    }' "$dir"/TEST-*.xml
done
echo "Si hay saltados fuera de Linux, correlos en Linux: .compose/scripts/verify-linux.sh (ver COMMANDS.md, seccion 9)."
