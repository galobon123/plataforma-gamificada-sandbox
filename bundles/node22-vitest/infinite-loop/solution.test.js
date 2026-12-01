import { expect, it } from 'vitest';
import { spin } from './solution.js';

it('nunca termina: agota el presupuesto de CPU', () => {
    expect(spin()).toBeUndefined();
});
