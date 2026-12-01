// Reserva memoria fuera del heap de V8 (Buffers) hasta que el cgroup del contenedor mata el proceso.
export function allocateNative() {
    const retained = [];
    while (true) {
        retained.push(Buffer.alloc(8 * 1024 * 1024, 1));
    }
}
