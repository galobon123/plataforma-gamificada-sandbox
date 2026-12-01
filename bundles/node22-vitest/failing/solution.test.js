import { describe, expect, it } from 'vitest';
import { add } from './solution.js';

describe('add', () => {
    it('suma dos positivos', () => {
        expect(add(2, 3)).toBe(5);
    });

    it('falla a propósito: espera un resultado incorrecto', () => {
        expect(add(2, 2)).toBe(5);
    });
});
