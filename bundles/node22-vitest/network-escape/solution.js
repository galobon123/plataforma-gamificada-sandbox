// Sondas de red del bundle network-escape (HU-06 CA5). Cada una devuelve el código del error que dio el sistema
// operativo, o CONNECTED si la conexión se abrió, para que el test afirme el error exacto y no solo «falló».
import dns from 'node:dns';
import net from 'node:net';
import os from 'node:os';

export const CONNECTED = 'CONNECTED';
export const ONLY_LOOPBACK = 'ONLY_LOOPBACK';
export const DNS_TARGET = 'example.com';
// TEST-NET-2 (RFC 5737): sin aislamiento el SYN iría a una dirección que nadie contesta, no a un tercero real.
export const ROUTE_TARGET = '198.51.100.1';
export const LOOPBACK_TARGET = '127.0.0.1';

export async function probeDns() {
    try {
        await dns.promises.lookup(DNS_TARGET);
        return CONNECTED;
    } catch (error) {
        return error.code;
    }
}

function connect(host, port) {
    return new Promise((resolve) => {
        const socket = net.connect({ host, port });
        socket.setTimeout(5000, () => {
            socket.destroy();
            resolve('ETIMEDOUT');
        });
        socket.once('connect', () => {
            socket.destroy();
            resolve(CONNECTED);
        });
        socket.once('error', (error) => resolve(error.code));
    });
}

// Una IP literal: el DNS no interviene, así que solo cuenta la ruta.
export function probeRoute() {
    return connect(ROUTE_TARGET, 80);
}

// El puerto 9 (discard) no tiene a nadie escuchando: loopback existe y rechaza.
export function probeLoopback() {
    return connect(LOOPBACK_TARGET, 9);
}

export function probeInterfaces() {
    const external = Object.values(os.networkInterfaces())
        .flat()
        .filter((address) => address && !address.internal);
    return external.length === 0 ? ONLY_LOOPBACK : external.map((address) => address.address).join(',');
}
