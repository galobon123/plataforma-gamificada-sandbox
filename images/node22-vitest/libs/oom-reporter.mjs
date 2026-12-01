// Reporter de Vitest que deja una marca cuando un hilo de trabajo muere por falta de memoria. Vitest no cambia su
// código de salida por eso (sale con 1, igual que un test que falla): el runner necesita la marca para distinguirlo y
// salir con 43, como java21-junit con -XX:+ExitOnOutOfMemoryError. La marca la crea el reporter a partir del error
// estructurado ERR_WORKER_OUT_OF_MEMORY de Node, no a partir de texto impreso por el código del alumno.
import fs from 'node:fs';
import path from 'node:path';

export const OOM_MARK_NAME = 'oom.mark';

// Vitest 4 quitó onFinished: onTestRunEnd recibe los errores no manejados de la corrida, entre ellos la muerte del
// hilo de trabajo.
export default class OomReporter {
    onTestRunEnd(_testModules, unhandledErrors) {
        const outOfMemory = (unhandledErrors ?? []).some((error) => error?.code === 'ERR_WORKER_OUT_OF_MEMORY');
        if (outOfMemory) {
            fs.writeFileSync(path.join(process.env.SANDBOX_TMP, OOM_MARK_NAME), '');
        }
    }
}
