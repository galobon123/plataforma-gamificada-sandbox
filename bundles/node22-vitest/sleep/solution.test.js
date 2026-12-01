import { expect, it } from 'vitest';
import { sleepSixtySeconds } from './solution.js';

it('duerme más que el reloj de pared', async () => {
    await sleepSixtySeconds();
    expect(true).toBe(true);
});
