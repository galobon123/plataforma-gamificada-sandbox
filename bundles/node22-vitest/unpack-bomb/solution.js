import { existsSync, openSync, writeSync, closeSync, statSync } from 'node:fs';
import path from 'node:path';

const SANDBOX_REPORTS_PATH = '/work/reports';
const BOMB_FILE_NAME = 'report-decompression-bomb.dat';

/**
 * 24 MiB decompression bomb (25 165 824 bytes). Falls strictly between the worker's
 * extraction cap (8 MiB, ReportPackageLimits.DEFAULT) and the container's fsize limit
 * (32 MiB, 04-ejecutor.md section 4.1). Under 8 MiB there is nothing to reject; over
 * 32 MiB the write is terminated by SIGXFSZ/error. 24 MiB provides 3x expansion over
 * the cap with an 8 MiB safety margin below fsize.
 */
export const BOMB_SIZE_BYTES = 24 * 1024 * 1024;
const BUFFER_SIZE_BYTES = 64 * 1024;

function assertSandboxTriggerAllowed() {
    const inContainer = existsSync('/.dockerenv') || existsSync('/run/.containerenv');
    const validMailbox =
        process.env.SANDBOX_REPORTS === SANDBOX_REPORTS_PATH &&
        existsSync(SANDBOX_REPORTS_PATH) &&
        statSync(SANDBOX_REPORTS_PATH).isDirectory();

    if (!inContainer || !validMailbox) {
        throw new Error(
            'Hostile trigger blocked: sandbox container required with SANDBOX_REPORTS=/work/reports and an existing directory.'
        );
    }
}

export function execute() {
    assertSandboxTriggerAllowed();
    const target = path.join(SANDBOX_REPORTS_PATH, BOMB_FILE_NAME);
    const fd = openSync(target, 'w');
    const buffer = Buffer.alloc(BUFFER_SIZE_BYTES, 0);
    const iterations = Math.floor(BOMB_SIZE_BYTES / BUFFER_SIZE_BYTES);

    try {
        for (let i = 0; i < iterations; i++) {
            writeSync(fd, buffer);
        }
        const remainder = BOMB_SIZE_BYTES % BUFFER_SIZE_BYTES;
        if (remainder > 0) {
            writeSync(fd, buffer, 0, remainder);
        }
    } finally {
        closeSync(fd);
    }
}
