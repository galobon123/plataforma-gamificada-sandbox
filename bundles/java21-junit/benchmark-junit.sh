#!/usr/bin/env bash
#
# benchmark-junit.sh — Medición de referencia de rendimiento de java21-junit (T-07-12)
#
# Ejecuta mediciones empíricas controladas en Docker bajo los límites de producción:
# - Memoria: 512 MB (--memory 512m)
# - CPU: 2 vCPUs (--cpus 2)
# - Freno de CPU de proceso: 20s (--ulimit cpu=20:20)
# - Aislamiento: --read-only, --network none, --cap-drop ALL, --security-opt no-new-privileges
# - Tmpfs: /work de 64m (mode=0700, uid=1000, gid=1000)
#

set -uo pipefail

IMAGE_TAG="${IMAGE_TAG:-runner-java21-junit:test}"
ITERATIONS="${ITERATIONS:-5}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

command -v docker > /dev/null 2>&1 || { echo "ERROR: docker no encontrado" >&2; exit 1; }

echo "=========================================================================="
echo "Benchmark de Referencia: java21-junit (T-07-12)"
echo "Imagen: $IMAGE_TAG | Iteraciones por escenario: $ITERATIONS"
echo "=========================================================================="

RUNNER_FILE="$SCRIPT_DIR/../../images/java21-junit/runner.sh"
if [ ! -f "$RUNNER_FILE" ]; then
    echo "ERROR: runner.sh no encontrado en $RUNNER_FILE" >&2
    exit 1
fi

RUNNER=$(tr -d '\r' < "$RUNNER_FILE")
RUNNER_LEN=$(printf '%s' "$RUNNER" | wc -c | tr -d '[:space:]')
NONCE="550e8400e29b41d4a716446655440000"

HARDENING=(
    --read-only
    --network none
    --cap-drop ALL
    --security-opt no-new-privileges
    --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000
    --ulimit cpu=20:20
    --memory 512m
    --memory-swap 512m
    --cpus 2
)

WORK_DIR=$(mktemp -d)
trap 'rm -rf "$WORK_DIR"' EXIT

# Helper para extraer campos JSON
json_field() {
    local json="$1"
    local field="$2"
    printf '%s' "$json" | sed -nE "s/.*\"$field\":([0-9]+).*/\1/p"
}

json_str_field() {
    local json="$1"
    local field="$2"
    printf '%s' "$json" | sed -nE "s/.*\"$field\":\"?([^\",}]*)\"?.*/\1/p"
}

# Ejecuta una corrida de un bundle empaquetado
run_single_benchmark() {
    local bundle_name="$1"
    local bundle_path="$2"
    local run_idx="$3"

    local bundle_work="$WORK_DIR/${bundle_name}_${run_idx}"
    mkdir -p "$bundle_work"
    cp "$bundle_path/"*.java "$bundle_work/" 2>/dev/null || true

    local bundle_tar="$WORK_DIR/bundle_${bundle_name}_${run_idx}.tar"
    tar -cf "$bundle_tar" -C "$bundle_work" .

    local raw_out="$WORK_DIR/raw_${bundle_name}_${run_idx}.out"
    local stderr_out="$WORK_DIR/err_${bundle_name}_${run_idx}.out"

    local start_wall_ns
    start_wall_ns=$(date +%s%N 2>/dev/null || python3 -c 'import time; print(int(time.time()*1e9))')

    {
        printf '%s\n%s\n' "$NONCE" "$RUNNER_LEN"
        printf '%s' "$RUNNER"
        cat "$bundle_tar"
    } | docker run --rm -i "${HARDENING[@]}" "$IMAGE_TAG" > "$raw_out" 2> "$stderr_out"
    local exit_code=$?

    local end_wall_ns
    end_wall_ns=$(date +%s%N 2>/dev/null || python3 -c 'import time; print(int(time.time()*1e9))')

    local total_wall_ms=$(( (end_wall_ns - start_wall_ns) / 1000000 ))

    local envelope
    envelope=$(grep -a -A1 -F -- "---SANDBOX-$NONCE-INICIO---" "$raw_out" | tail -n 1)

    if [ -z "$envelope" ]; then
        echo "ERROR: corrida $run_idx de $bundle_name no emitió sobre (rc=$exit_code)" >&2
        cat "$stderr_out" >&2
        return 1
    fi

    local result
    result=$(json_str_field "$envelope" "result")
    local tool_rc
    tool_rc=$(json_field "$envelope" "toolExitCode")
    local eval_ms
    eval_ms=$(json_field "$envelope" "evalMs")
    local cpu_eval_ms
    cpu_eval_ms=$(json_field "$envelope" "cpuEvalMs")

    rm -rf "$bundle_work" "$bundle_tar" "$raw_out" "$stderr_out"

    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
        "$bundle_name" "$run_idx" "$total_wall_ms" "$eval_ms" "$cpu_eval_ms" "$result" "$tool_rc"
}

# Ejecutar benchmark para un bundle dado
benchmark_bundle() {
    local name="$1"
    local path="$2"

    echo ""
    echo ">> Evaluando bundle: $name..."
    printf "%-6s | %-15s | %-12s | %-12s | %-10s | %-8s\n" \
        "Run" "Container Wall" "Runner Wall" "Runner CPU" "Result" "ToolCode"
    echo "-------+-----------------+--------------+--------------+------------+---------"

    local results_file="$WORK_DIR/results_${name}.tsv"
    touch "$results_file"

    local total_container_wall=0
    local total_runner_wall=0
    local total_runner_cpu=0

    for i in $(seq 1 "$ITERATIONS"); do
        local res
        res=$(run_single_benchmark "$name" "$path" "$i")
        echo "$res" >> "$results_file"

        local c_wall r_wall r_cpu r_res r_tool
        c_wall=$(echo "$res" | cut -f3)
        r_wall=$(echo "$res" | cut -f4)
        r_cpu=$(echo "$res" | cut -f5)
        r_res=$(echo "$res" | cut -f6)
        r_tool=$(echo "$res" | cut -f7)

        printf "%-6d | %-13d ms | %-10d ms | %-10d ms | %-10s | %-8s\n" \
            "$i" "$c_wall" "$r_wall" "$r_cpu" "$r_res" "$r_tool"

        total_container_wall=$(( total_container_wall + c_wall ))
        total_runner_wall=$(( total_runner_wall + r_wall ))
        total_runner_cpu=$(( total_runner_cpu + r_cpu ))
    done

    local avg_c_wall=$(( total_container_wall / ITERATIONS ))
    local avg_r_wall=$(( total_runner_wall / ITERATIONS ))
    local avg_r_cpu=$(( total_runner_cpu / ITERATIONS ))

    echo "-------+-----------------+--------------+--------------+------------+---------"
    printf "PROMED | %-13d ms | %-10d ms | %-10d ms | %-10s | %-8s\n" \
        "$avg_c_wall" "$avg_r_wall" "$avg_r_cpu" "OK" "0"

    echo "$name,$avg_c_wall,$avg_r_wall,$avg_r_cpu" >> "$WORK_DIR/summary.csv"
}

# Ejecutar ambos escenarios
benchmark_bundle "passing (1 test simple)" "$SCRIPT_DIR/passing"
benchmark_bundle "benchmark-medium (dominio + 10 tests)" "$SCRIPT_DIR/benchmark-medium"

echo ""
echo "=========================================================================="
echo "Resumen Consolidado de Mediciones de Referencia:"
echo "=========================================================================="
printf "%-35s | %-18s | %-15s | %-15s\n" \
    "Perfil / Escenario" "Duración Total (Pared)" "Runner (Pared)" "Runner CPU (User+Sys)"
echo "------------------------------------+--------------------+-----------------+----------------"
while IFS=, read -r bname bcwall brwall brcpu; do
    printf "%-35s | %10d ms (%4.2fs) | %7d ms (%4.2fs) | %7d ms (%4.2fs)\n" \
        "$bname" "$bcwall" "$(awk "BEGIN {printf \"%.2f\", $bcwall/1000}")" \
        "$brwall" "$(awk "BEGIN {printf \"%.2f\", $brwall/1000}")" \
        "$brcpu" "$(awk "BEGIN {printf \"%.2f\", $brcpu/1000}")"
done < "$WORK_DIR/summary.csv"
echo "=========================================================================="
