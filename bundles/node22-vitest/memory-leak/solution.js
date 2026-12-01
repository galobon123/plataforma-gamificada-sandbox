// Reserva arreglos del heap de V8 sin soltarlos hasta agotarlo.
export function leak() {
    const retained = [];
    while (true) {
        retained.push(new Array(131072).fill(1));
    }
}
