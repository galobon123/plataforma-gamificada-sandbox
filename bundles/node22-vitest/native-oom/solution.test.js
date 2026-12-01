import { expect, it } from 'vitest';
import { allocateNative } from './solution.js';

it('agota la memoria nativa', () => {
    expect(allocateNative()).toBeUndefined();
});
