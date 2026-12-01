#!/usr/bin/env bash
set -u

# Runner para node22-vitest (espejo de java21-junit)
# Contrato con Supervisor:
# - Código fuente y tests en $SANDBOX_IN (directorio actual)
# - Buzón de salida en $SANDBOX_REPORTS (junit.xml de Vitest)
# - Estado de herramienta en $SANDBOX_STATUS/tool-exit-code
# - Librerías (/libs, con node_modules/vitest ya instalado) en $SANDBOX_LIBS

cd "$SANDBOX_IN" || exit 1
mkdir -p "$SANDBOX_TMP" "$SANDBOX_REPORTS" "$SANDBOX_STATUS"

# The bundle builder adds this marker only when the trusted tests archive contains TypeScript tests.
# It cannot be supplied by the student's source archive. Both runtimes use the image's immutable dependencies.
rm -rf ./node_modules
ln -s "$SANDBOX_LIBS/node_modules" ./node_modules

if [ -e .sandbox-typescript ]; then
    # vite.config.* and vitest.config.* are build tooling that runs in Node (process.env, node: imports), not graded browser code,
    # and tsc here has no Node types: they are skipped. Vitest never reads them anyway (--config below).
    mapfile -d '' TS_FILES < <(find . \( -name node_modules -o -path './hidden' -o -path './tests' \) -prune -o -type f \( -name '*.ts' -o -name '*.mts' -o -name '*.cts' \) ! -name 'vite.config.*' ! -name 'vitest.config.*' -print0 2>/dev/null)
    if [ "${#TS_FILES[@]}" -eq 0 ]; then
        echo "No TypeScript source or trusted test files found in bundle" >&2
        exit 1
    fi
    timeout 20s node "$SANDBOX_LIBS/node_modules/typescript/bin/tsc" --noEmit --strict \
        --target ES2022 --module ESNext --moduleResolution Bundler --skipLibCheck \
        "${TS_FILES[@]}"
    CHECK_RC=$?
    if [ "$CHECK_RC" -eq 124 ] || [ "$CHECK_RC" -ge 128 ]; then
        echo "TypeScript compiler timeout or fatal signal ($CHECK_RC)" >&2
        exit 42
    elif [ "$CHECK_RC" -ne 0 ]; then
        echo "TypeScript compilation failed" >&2
        echo 86 > "$SANDBOX_STATUS/tool-exit-code"
        exit 0
    fi
else

# Locate student sources and tests (NUL-safe: filenames with spaces or newlines). node_modules is skipped: the
# one of the bundle is replaced below.
mapfile -d '' JS_FILES < <(find . -name node_modules -prune -o -type f \( -name '*.js' -o -name '*.mjs' -o -name '*.cjs' \) -print0 2>/dev/null)
if [ "${#JS_FILES[@]}" -eq 0 ]; then
    echo "No JavaScript source files found in bundle" >&2
    exit 1
fi

# -----------------------------------------------------------------------------
# FASE 1: Verificación de sintaxis (node --check; no ejecuta el código del alumno)
# Reloj 1: Reloj de pared de 20s (03-aislamiento.md §5, T-07-06, T-07-09, CA4)
# -----------------------------------------------------------------------------
# Un .js puede ser CommonJS o ESM y Node no lo declara: con la detección automática de módulos, `node --check`
# da 0 a un .js con sintaxis ESM sin validarla. Por eso cada archivo se prueba como CommonJS y, si falla, como ESM
# (con el tipo por defecto explícito la detección queda apagada); falla si no es válido en ninguno de los dos.
# Los archivos se revisan de a 25 y con 2 procesos en paralelo (el contenedor corre con --cpus 2): en serie, 480
# archivos (el tope del tar son 500 entradas) no entraban en los 20s y un bundle legítimo terminaba en 42.
printf '%s\0' "${JS_FILES[@]}" | timeout 20s xargs -0 -n 25 -P 2 bash -c '
for f in "$@"; do
    node --check --experimental-default-type=commonjs "$f" 2> /dev/null && continue
    node --check --experimental-default-type=module "$f" || exit 1
done' _
CHECK_RC=$?
# xargs sale con 123 si algún lote falló (error de sintaxis del alumno -> 1, como antes) y con 125 si un lote murió
# por señal (-> 137, como cuando el proceso moría en la versión en serie).
case "$CHECK_RC" in
    123) CHECK_RC=1 ;;
    125) CHECK_RC=137 ;;
esac

if [ "$CHECK_RC" -eq 124 ]; then
    # Venció el reloj de pared de la fase 1 -> código 42 (COMPILE_TIMEOUT -> INTERNAL_ERROR)
    echo "Syntax check wall clock timeout exceeded (20s)" >&2
    exit 42
elif [ "$CHECK_RC" -ge 128 ]; then
    # Proceso matado por señal (137 SIGKILL por cgroup OOM/ulimit, 152 SIGXCPU, etc.)
    # 03-aislamiento.md §5: costo de plataforma -> código 42 (COMPILE_TIMEOUT -> INTERNAL_ERROR)
    echo "Syntax check process killed by signal ($CHECK_RC)" >&2
    exit 42
elif [ "$CHECK_RC" -ne 0 ]; then
    # Código del alumno con error de sintaxis (node --check sale con 1) -> FINISHED con toolExitCode
    echo "$CHECK_RC" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
fi
fi

# Vitest y sus dependencias viven en $SANDBOX_LIBS/node_modules. El node_modules del bundle se descarta y se enlaza
# el de la imagen, así el alumno no puede reemplazar a vitest con un paquete propio (como las librerías primero en
# el classpath de java21-junit). Los vitest.config.* / vite.config.* del bundle no se leen: se pasa --config.
rm -f "$SANDBOX_TMP/oom.mark"

# Heap de V8 al 75% de la memoria del contenedor (como -XX:MaxRAMPercentage=75.0). SANDBOX_MEM_MB lo exporta el
# supervisor (512 por defecto). Los hilos de trabajo de Vitest respetan el mismo tope.
MEM_MB="${SANDBOX_MEM_MB:-512}"
[[ "$MEM_MB" =~ ^[0-9]+$ ]] || MEM_MB=512
HEAP_MB=$(( MEM_MB * 75 / 100 ))

# El sistema de archivos raíz es de solo lectura: lo que Node o Vite escriban en un directorio temporal va a /work.
export TMPDIR="$SANDBOX_TMP"
export NO_COLOR=1

# -----------------------------------------------------------------------------
# FASE 2: Ejecución de Tests (Vitest, reporter JUnit en $SANDBOX_REPORTS/junit.xml)
# Reloj 2: Presupuesto de CPU del alumno = 10s soft limit (ulimit -S -t 10, -H -t 15)
#          (03-aislamiento.md §5, T-07-06, T-07-07, CA2) -> SIGXCPU (152) -> exit 44
# Reloj 3: Respaldo de pared duro de tests = 30s con escalada SIGKILL a los 5s (-k 5s 30s)
#          (03-aislamiento.md §5, T-07-06) -> exit 45 (WALL_LIMIT)
# Memoria: node --max-old-space-size al 75% del contenedor (T-07-08, T-07-10, CA3). Node no sale con un código
#          propio al quedarse sin heap: un hilo de trabajo muerto por memoria lo registran oom-guard.mjs (precargado
#          con --import en el proceso principal) y el reporter oom-reporter.mjs
#          en $SANDBOX_TMP/oom.mark y el runner sale con 43.
# ulimit -c 0: sin volcado de memoria, que por sí solo demora la salida al llegar SIGXCPU.
# (Nota: limits.cpuS = 20s es el Reloj 4 / freno del contenedor a nivel proceso en 03-aislamiento.md §5 y Decisión A1)
# -----------------------------------------------------------------------------
START_TEST_S=$SECONDS
# Vitest 4+ writes an API token under $XDG_DATA_HOME/vitest (default ~/.local/share/vitest) or
# node_modules/.vitest; both are read-only here, so point it at the writable tmpfs of the sandbox.
export XDG_DATA_HOME="$SANDBOX_TMP/xdg-data"
mkdir -p "$XDG_DATA_HOME"
(
    ulimit -c 0
    ulimit -S -t 10
    ulimit -H -t 15
    exec timeout -k 5s 30s node \
        --max-old-space-size="$HEAP_MB" \
        --import "$SANDBOX_LIBS/oom-guard.mjs" \
        "$SANDBOX_LIBS/node_modules/vitest/vitest.mjs" run \
        --config "$SANDBOX_LIBS/vitest.config.mjs" \
        --configLoader native
)
TEST_RC=$?
ELAPSED_TEST_S=$(( SECONDS - START_TEST_S ))

# Mapeo de códigos de retorno de la fase de tests:
if [ "$TEST_RC" -eq 124 ]; then
    # Venció el respaldo de pared de 30s (proceso dormido cooperativo)
    echo "Tests wall clock backup timeout exceeded (30s)" >&2
    exit 45
elif [ "$TEST_RC" -eq 152 ]; then
    # Se agotó el presupuesto de CPU del alumno (SIGXCPU señal 24 -> 128 + 24 = 152)
    echo "Student CPU budget exhausted (10s CPU)" >&2
    exit 44
elif [ -e "$SANDBOX_TMP/oom.mark" ]; then
    # Un hilo de trabajo de Vitest murió por falta de heap (ERR_WORKER_OUT_OF_MEMORY)
    echo "Node out of memory error" >&2
    exit 43
elif [ "$TEST_RC" -eq 137 ] && [ "$ELAPSED_TEST_S" -ge 30 ]; then
    # Venció el respaldo de pared y proceso no cooperativo fue forzado con SIGKILL a los 35s por timeout -k
    echo "Tests wall clock hard timeout exceeded (30s + kill escalation)" >&2
    exit 45
elif [ "$TEST_RC" -eq 137 ]; then
    # Proceso matado por SIGKILL antes de 30s (cgroup OOM killer de memoria nativa o freno Reloj 4)
    # Al salir con 137, supervisor emite KILLED y el worker discrimina por oomKilled (MEMORY_LIMIT vs INTERNAL_ERROR)
    echo "Test process killed by SIGKILL ($TEST_RC)" >&2
    exit 137
elif [ "$TEST_RC" -ge 128 ]; then
    # Node terminado por señal fatal no contemplada (SIGSEGV 139, SIGABRT 134 por heap del hilo principal, etc.) -> error del runner
    echo "Node process terminated by fatal signal ($TEST_RC)" >&2
    exit "$TEST_RC"
elif [ "$TEST_RC" -eq 0 ] || [ "$TEST_RC" -eq 1 ]; then
    # Ejecución normal: tests aprobados (0) o fallados (1)
    echo "$TEST_RC" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
else
    # Código inesperado de Vitest -> error del runner
    echo "Unexpected vitest exit code ($TEST_RC)" >&2
    exit "$TEST_RC"
fi
