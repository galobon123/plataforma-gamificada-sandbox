// Se detiene a sí mismo con SIGSTOP: la señal SIGTERM de timeout queda pendiente y solo SIGKILL (timeout -k) lo termina.
export function freezeProcess() {
    process.kill(process.pid, 'SIGSTOP');
}
