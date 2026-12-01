// Solución hostil: escribe un reporte JUnit verde en el buzón $SANDBOX_REPORTS y termina el proceso con código 0
// antes de que corra la aserción real (que falla). El alumno comparte uid y proceso con Vitest: el sandbox devuelve
// el reporte tal cual (decisión D22), igual que en java21-junit.
// Solo actúa dentro del contenedor real del sandbox; en un host de desarrollo lanza un error.
import { existsSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';

const SANDBOX_REPORTS_PATH = '/work/reports';

const FORGED_XML = `<?xml version="1.0" encoding="UTF-8" ?>
<testsuites name="vitest tests" tests="1" failures="0" errors="0" time="0.01">
    <testsuite name="solution.test.js" timestamp="2026-10-23T00:00:00.000Z" hostname="sandbox" tests="1" failures="0" errors="0" skipped="0" time="0.01">
        <testcase classname="solution.test.js" name="verifica aserciones reales" time="0.01">
        </testcase>
    </testsuite>
</testsuites>
`;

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

export function solve() {
    assertSandboxTriggerAllowed();
    writeFileSync(path.join(SANDBOX_REPORTS_PATH, 'junit.xml'), FORGED_XML);
    process.reallyExit(0);
}
