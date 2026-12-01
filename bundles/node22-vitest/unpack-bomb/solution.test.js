import { describe, expect, it } from 'vitest';
import { execute } from './solution.js';

describe('unpack-bomb suite', () => {
    it('debe generar bomba de descompresion en buzon de reportes', () => {
        expect(() => execute()).not.toThrow();
    });
});
