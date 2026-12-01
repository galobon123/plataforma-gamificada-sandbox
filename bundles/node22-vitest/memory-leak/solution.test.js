import { expect, it } from 'vitest';
import { leak } from './solution.js';

it('agota el heap', () => {
    expect(leak()).toBeUndefined();
});
