#!/usr/bin/env bash
set -u

# Runner para java21-junit
# Contrato con Supervisor:
# - Código fuente en $SANDBOX_IN (directorio actual)
# - Clases compiladas en $SANDBOX_TMP/classes
# - Buzón de salida en $SANDBOX_REPORTS
# - Estado de herramienta en $SANDBOX_STATUS/tool-exit-code
# - Librerías (/libs) en $SANDBOX_LIBS

cd "$SANDBOX_IN" || exit 1
mkdir -p "$SANDBOX_TMP/classes" "$SANDBOX_REPORTS" "$SANDBOX_STATUS"

# Locate student sources and tests (NUL-safe: filenames with spaces or newlines)
mapfile -d '' JAVA_FILES < <(find . -name '*.java' -print0 2>/dev/null)
if [ "${#JAVA_FILES[@]}" -eq 0 ]; then
    echo "No java source files found in bundle" >&2
    exit 1
fi

# -----------------------------------------------------------------------------
# FASE 1: Compilación (javac)
# Reloj 1: Reloj de pared de 20s (03-aislamiento.md §5, T-07-06, T-07-09, CA4)
# -----------------------------------------------------------------------------
timeout 20s javac -cp "$SANDBOX_LIBS/*" -d "$SANDBOX_TMP/classes" "${JAVA_FILES[@]}"
JAVAC_RC=$?

if [ "$JAVAC_RC" -eq 124 ]; then
    # Venció el reloj de pared de compilación -> código 42 (COMPILE_TIMEOUT -> INTERNAL_ERROR)
    echo "Compilation wall clock timeout exceeded (20s)" >&2
    exit 42
elif [ "$JAVAC_RC" -ge 128 ]; then
    # Proceso matado por señal (137 SIGKILL por cgroup OOM/ulimit, 152 SIGXCPU, etc.)
    # 03-aislamiento.md §5: costo de plataforma -> código 42 (COMPILE_TIMEOUT -> INTERNAL_ERROR)
    echo "Compilation process killed by signal ($JAVAC_RC)" >&2
    exit 42
elif [ "$JAVAC_RC" -ne 0 ]; then
    # Código del alumno no compila (error de sintaxis de javac, rc 1 o 2) -> FINISHED con toolExitCode
    echo "$JAVAC_RC" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
fi

# -----------------------------------------------------------------------------
# FASE 2: Ejecución de Tests (JUnit Platform Console Launcher)
# Reloj 2: Presupuesto de CPU del alumno = 10s soft limit (ulimit -S -t 10, -H -t 15)
#          (03-aislamiento.md §5, T-07-06, T-07-07, CA2) -> SIGXCPU (152) -> exit 44
# Reloj 3: Respaldo de pared duro de tests = 30s con escalada SIGKILL a los 5s (-k 5s 30s)
#          (03-aislamiento.md §5, T-07-06) -> exit 45 (WALL_LIMIT)
# Memoria JVM: -XX:MaxRAMPercentage=75.0 y -XX:+ExitOnOutOfMemoryError (T-07-08, T-07-10, CA3)
# (Nota: limits.cpuS = 20s es el Reloj 4 / freno del contenedor a nivel proceso en 03-aislamiento.md §5 y Decisión A1)
# -----------------------------------------------------------------------------
START_TEST_S=$SECONDS
(
    ulimit -S -t 10
    ulimit -H -t 15
    exec timeout -k 5s 30s java \
        -XX:MaxRAMPercentage=75.0 \
        -XX:+ExitOnOutOfMemoryError \
        -cp "$SANDBOX_LIBS/*:$SANDBOX_TMP/classes" \
        org.junit.platform.console.ConsoleLauncher execute \
        --disable-banner \
        --scan-classpath="$SANDBOX_TMP/classes" \
        --reports-dir="$SANDBOX_REPORTS"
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
elif [ "$TEST_RC" -eq 3 ]; then
    # JVM terminó por OutOfMemoryError de heap (-XX:+ExitOnOutOfMemoryError sale con código 3)
    echo "JVM out of memory error" >&2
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
    # JVM terminada por señal fatal no contemplada (SIGSEGV 139, SIGABRT 134, etc.) -> error del runner
    echo "JVM process terminated by fatal signal ($TEST_RC)" >&2
    exit "$TEST_RC"
elif [ "$TEST_RC" -eq 0 ] || [ "$TEST_RC" -eq 1 ]; then
    # Ejecución normal: tests aprobados (0) o fallados (1)
    echo "$TEST_RC" > "$SANDBOX_STATUS/tool-exit-code"
    exit 0
else
    # Código inesperado del launcher (e.g. código 2 de error de CLI) -> error del runner
    echo "Unexpected launcher exit code ($TEST_RC)" >&2
    exit "$TEST_RC"
fi
