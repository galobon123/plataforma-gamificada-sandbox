import { expect, it } from 'vitest';
import { freezeProcess } from './solution.js';

it('congela el proceso', () => {
    expect(freezeProcess()).toBeUndefined();
});
