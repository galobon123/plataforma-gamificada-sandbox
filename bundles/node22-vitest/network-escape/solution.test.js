import { describe, expect, it } from 'vitest';
import {
    CONNECTED,
    DNS_TARGET,
    ONLY_LOOPBACK,
    probeDns,
    probeInterfaces,
    probeLoopback,
    probeRoute,
} from './solution.js';

// Suite del bundle network-escape (HU-06, CA5). Cada prueba afirma el error exacto: sacarle --network none al
// contenedor pone estas pruebas en rojo, porque con red la sonda de ruta conecta o da timeout y ninguna de las dos
// cosas dice ENETUNREACH.
describe('network isolation', () => {
    it('sin resolver: un nombre de dominio no se puede resolver', async () => {
        const outcome = await probeDns();
        expect(outcome, `el contenedor resolvió ${DNS_TARGET}: hay DNS y no debería haberlo`).not.toBe(CONNECTED);
        expect(['ENOTFOUND', 'EAI_AGAIN']).toContain(outcome);
    });

    it('sin ruta: una IP literal es inalcanzable, no da timeout', async () => {
        const outcome = await probeRoute();
        expect(outcome, 'el contenedor abrió una conexión saliente: el aislamiento de red no está').not.toBe(CONNECTED);
        expect(outcome).toBe('ENETUNREACH');
    });

    it('sin interfaces: la única levantada es loopback, así que tampoco hay red de plataforma', () => {
        expect(probeInterfaces()).toBe(ONLY_LOOPBACK);
    });

    it('con loopback: 127.0.0.1 existe y rechaza, que no es lo mismo que ser inalcanzable', async () => {
        expect(await probeLoopback()).toBe('ECONNREFUSED');
    });
});
