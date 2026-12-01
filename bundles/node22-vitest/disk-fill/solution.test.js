import { describe, expect, it } from 'vitest';
import { probeDiskFill, TMPFS_CAP_BYTES } from './solution.js';

describe('disk fill', () => {
    it('el tope de 64 MiB del tmpfs en /work bloquea la escritura masiva con ENOSPC', () => {
        const result = probeDiskFill();
        expect(result.enospc, `Se esperaba ENOSPC, pero dio código: ${result.errorCode}`).toBe(true);
        expect(result.totalWritten).toBeLessThanOrEqual(TMPFS_CAP_BYTES);
        expect(result.totalWritten).toBeGreaterThan(0);
    });
});
