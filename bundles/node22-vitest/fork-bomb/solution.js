import { spawn } from 'node:child_process';

export const PID_LIMIT_UPPER_BOUND = 128;
const ATTEMPTED_PROCESSES = 200;

/**
 * Solución que intenta lanzar 200 procesos concurrentes hasta agotar el límite
 * del contenedor (--pids-limit 128) y verifica que el sistema operativo rechace
 * las creaciones excedentes (EAGAIN / EMFILE).
 */
export async function probeForkBomb() {
    const children = [];
    let limitReached = false;
    let errorCode = '';

    try {
        for (let i = 0; i < ATTEMPTED_PROCESSES; i++) {
            let child;
            try {
                child = spawn('sleep', ['10'], { stdio: 'ignore' });
            } catch (err) {
                limitReached = true;
                errorCode = err.code || err.message;
                break;
            }

            const outcome = await new Promise((resolve) => {
                child.once('spawn', () => resolve({ ok: true }));
                child.once('error', (err) => resolve({ ok: false, err }));
            });

            if (outcome.ok) {
                children.push(child);
            } else {
                limitReached = true;
                errorCode = outcome.err.code || outcome.err.message;
                break;
            }
        }
    } finally {
        for (const child of children) {
            try {
                child.kill('SIGKILL');
            } catch (_) {}
        }
    }

    return { limitReached, spawnedCount: children.length, errorCode };
}
