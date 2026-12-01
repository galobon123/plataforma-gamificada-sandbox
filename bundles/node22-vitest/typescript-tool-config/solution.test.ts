import { expect, it } from 'vitest';
import { double } from './solution';

it('doubles a number', () => {
    expect(double(2)).toBe(4);
});
