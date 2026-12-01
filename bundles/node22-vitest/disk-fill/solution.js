import fs from 'node:fs';
import path from 'node:path';

export const ATTEMPTED_BYTES = 100 * 1024 * 1024; // 100 MiB
export const TMPFS_CAP_BYTES = 64 * 1024 * 1024;  // 64 MiB
const CHUNK_SIZE = 64 * 1024;
const FILE_CAP_BYTES = 20 * 1024 * 1024; // 20 MiB por archivo para no chocar con ulimit fsize (32 MiB)

/**
 * Solución que intenta escribir 100 MiB en /work/tmp divididos en archivos de 20 MiB
 * para agotar el límite de 64 MiB del tmpfs en /work y verificar la captura de ENOSPC.
 */
export function probeDiskFill() {
    const baseDir = process.env.SANDBOX_TMP || '/work/tmp';
    const buffer = Buffer.alloc(CHUNK_SIZE, 0x58);
    let totalWritten = 0;
    let enospc = false;
    let errorCode = '';
    const createdFiles = [];

    try {
        let fileIndex = 0;
        while (totalWritten < ATTEMPTED_BYTES) {
            const targetPath = path.join(baseDir, `disk-fill-${fileIndex}.dat`);
            createdFiles.push(targetPath);
            const fd = fs.openSync(targetPath, 'w');
            let currentFileWritten = 0;
            try {
                while (currentFileWritten < FILE_CAP_BYTES && totalWritten < ATTEMPTED_BYTES) {
                    const written = fs.writeSync(fd, buffer, 0, buffer.length);
                    totalWritten += written;
                    currentFileWritten += written;
                }
            } finally {
                try {
                    fs.closeSync(fd);
                } catch (_) {}
            }
            fileIndex++;
        }
    } catch (err) {
        enospc = (err.code === 'ENOSPC' || err.code === 'EFBIG');
        errorCode = err.code || err.message;
    } finally {
        for (const f of createdFiles) {
            try {
                if (fs.existsSync(f)) {
                    fs.unlinkSync(f);
                }
            } catch (_) {}
        }
    }

    return { enospc, totalWritten, errorCode };
}
