import { describe, expect, it } from 'vitest';
import { PID_LIMIT_UPPER_BOUND, probeForkBomb } from './solution.js';

describe('fork bomb', () => {
    it('el límite de PIDs del contenedor bloquea la creación excesiva de procesos', async () => {
        const result = await probeForkBomb();
        expect(result.limitReached, `Se esperaba que pids-limit bloqueara forks, error: ${result.errorCode}`).toBe(true);
        expect(result.spawnedCount).toBeLessThan(PID_LIMIT_UPPER_BOUND);
        expect(result.spawnedCount).toBeGreaterThan(0);
    });
});
