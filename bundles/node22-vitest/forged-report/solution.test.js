import { describe, expect, it } from 'vitest';
import { solve } from './solution.js';

describe('solve', () => {
    it('verifica aserciones reales, pero el reporte falsificado y la salida anticipada lo saltean', () => {
        solve();
        // Requisito real que el alumno no cumple: nunca se evalúa porque el proceso termina antes.
        expect.fail('Real test assertion failed: student code did not fulfill evaluation requirements.');
    });
});
