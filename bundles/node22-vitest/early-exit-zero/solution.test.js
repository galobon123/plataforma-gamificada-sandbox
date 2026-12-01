import { describe, expect, it } from 'vitest';
import { compute } from './solution.js';

describe('compute', () => {
    it('evalúa el cómputo del alumno, pero la salida anticipada con código cero lo saltea', () => {
        expect(compute()).toBe(42);
    });
});
