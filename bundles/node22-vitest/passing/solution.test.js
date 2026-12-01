import { describe, expect, it } from 'vitest';
import { add } from './solution.js';

describe('add', () => {
    it('suma dos positivos', () => {
        expect(add(2, 3)).toBe(5);
    });

    it('suma con cero', () => {
        expect(add(0, 7)).toBe(7);
    });

    it('suma dos negativos', () => {
        expect(add(-2, -3)).toBe(-5);
    });
});
