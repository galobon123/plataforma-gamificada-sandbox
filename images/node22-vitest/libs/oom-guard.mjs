// Guardia de memoria de la imagen node22-vitest, precargada en el proceso principal con `node --import`.
// Desde Vitest 4 el pool de hilos ya no entrega a los reporters el error ERR_WORKER_OUT_OF_MEMORY de Node: cuando un
// hilo de trabajo se queda sin heap, el proceso principal termina con "Worker exited unexpectedly" y sale con 1, igual
// que un test que falla. Esta guardia observa el evento 'error' estructurado de cada Worker del proceso principal y
// deja la misma marca que oom-reporter.mjs, así el runner sigue saliendo con 43. Solo se instala en el hilo principal,
// que es el que crea los hilos de trabajo de Vitest.
import fs from 'node:fs';
import path from 'node:path';
import { isMainThread, Worker } from 'node:worker_threads';

import { OOM_MARK_NAME } from './oom-reporter.mjs';

if (isMainThread) {
    const emit = Worker.prototype.emit;
    Worker.prototype.emit = function guardedEmit(event, ...args) {
        if (event === 'error' && args[0]?.code === 'ERR_WORKER_OUT_OF_MEMORY') {
            fs.writeFileSync(path.join(process.env.SANDBOX_TMP, OOM_MARK_NAME), '');
        }
        return emit.call(this, event, ...args);
    };
}
