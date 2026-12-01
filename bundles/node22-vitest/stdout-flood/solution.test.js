import { describe, expect, it } from 'vitest';
import { floodStdoutStderr } from './solution.js';

describe('stdout flood', () => {
    it('emite 10 MiB a stdout y stderr sin lanzar excepciones no controladas', () => {
        const result = floodStdoutStderr();
        expect(result.flooded).toBe(true);
        expect(result.bytesAttempted).toBeGreaterThanOrEqual(10 * 1024 * 1024);
    });
});
