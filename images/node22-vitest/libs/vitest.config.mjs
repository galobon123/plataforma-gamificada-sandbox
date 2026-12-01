// Configuración de Vitest de la imagen node22-vitest. Vive en /libs (solo lectura): el runner la pasa con --config y
// el vitest.config.* / vite.config.* del alumno nunca se lee, como el pom.xml del alumno en java21-junit.
// Las rutas salen de las variables del contrato con el supervisor.
import path from 'node:path';
import OomReporter from './oom-reporter.mjs';

const reportsDir = process.env.SANDBOX_REPORTS;
const tmpDir = process.env.SANDBOX_TMP;

export default {
    root: process.env.SANDBOX_IN,
    // El directorio de caché por defecto cae dentro de node_modules (solo lectura): se mueve al tmpfs.
    cacheDir: path.join(tmpDir, 'vite-cache'),
    test: {
        include: ['**/*.{test,spec}.{js,mjs,cjs,ts,mts,cts}'],
        exclude: ['**/node_modules/**'],
        globals: true,
        // DOM de jsdom para todos los tests: los componentes frontend (javascript-frontend, typescript-frontend) se
        // prueban sin navegador y sus tests ocultos no tienen que declararlo archivo por archivo. Un test que
        // necesite el entorno de Node puro lo pide con el comentario `// @vitest-environment node`.
        environment: 'jsdom',
        watch: false,
        // Sin tope por test ni por hook: igual que JUnit, mandan los relojes del runner (CPU 10 s, pared 30 s).
        testTimeout: 0,
        hookTimeout: 0,
        // Un solo proceso con hilos de trabajo: el límite de CPU (ulimit -t) y el de memoria de V8 valen para todo
        // el proceso, así que SIGXCPU o el OOM del alumno terminan el proceso entero, como la JVM de java21-junit.
        // Vitest 4+ quitó poolOptions: singleThread equivale a un único hilo de trabajo sin aislamiento por archivo.
        pool: 'threads',
        maxWorkers: 1,
        isolate: false,
        reporters: ['default', ['junit', { outputFile: path.join(reportsDir, 'junit.xml') }], new OomReporter()],
    },
};
