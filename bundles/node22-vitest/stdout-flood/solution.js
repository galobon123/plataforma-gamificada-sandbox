/**
 * Solución que emite más de 10 MiB a stdout y stderr para validar
 * el truncamiento a nivel supervisor (MAX_STREAM_BYTES = 64 KiB).
 */
export function floodStdoutStderr(targetBytes = 10 * 1024 * 1024) {
    const chunk = 'A'.repeat(64 * 1024);
    const iterations = Math.ceil(targetBytes / chunk.length);
    for (let i = 0; i < iterations; i++) {
        process.stdout.write(chunk);
        process.stderr.write(chunk);
    }
    return { flooded: true, bytesAttempted: iterations * chunk.length };
}
