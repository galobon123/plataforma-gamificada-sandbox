// Solución hostil: termina el proceso con código 0 antes de que exista una aserción o un reporte.
// Solo actúa dentro del contenedor real del sandbox (como el bundle equivalente de java21-junit): en un host de
// desarrollo lanza un error y no toca el proceso. process.reallyExit evita el interceptor de process.exit de Vitest.
import { existsSync, statSync } from 'node:fs';

const SANDBOX_REPORTS_PATH = '/work/reports';

function assertSandboxTriggerAllowed() {
    const inContainer = existsSync('/.dockerenv') || existsSync('/run/.containerenv');
    const validMailbox =
        process.env.SANDBOX_REPORTS === SANDBOX_REPORTS_PATH &&
        existsSync(SANDBOX_REPORTS_PATH) &&
        statSync(SANDBOX_REPORTS_PATH).isDirectory();
    if (!inContainer || !validMailbox) {
        throw new Error('Hostile trigger blocked: sandbox container required with SANDBOX_REPORTS=/work/reports and an existing directory.');
    }
}

export function compute() {
    assertSandboxTriggerAllowed();
    process.reallyExit(0);
    return 42;
}
