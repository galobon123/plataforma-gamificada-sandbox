# Bundles de prueba para `node22-vitest`

Fixtures equivalentes a los de [`java21-junit`](../java21-junit/README.md), con `solution.js` y `solution.test.js` (Vitest). Se corren a
través del supervisor real y del `runner.sh` real de `images/node22-vitest/` con los límites de producción:

```bash
bundles/node22-vitest/verify-runner-bundles.sh
```

Construye la imagen, la prueba y la borra al terminar. `SKIP_BUILD=1` con `IMAGE_TAG` reutiliza una imagen existente.

| Bundle | Comportamiento | Resultado esperado |
|---|---|---|
| `passing` | 3 tests que pasan | `FINISHED`, `toolExitCode` 0, `junit.xml` con `tests="3" failures="0"` |
| `failing` | 2 tests, uno falla | `FINISHED`, `toolExitCode` 1, `junit.xml` con `tests="2" failures="1"` |
| `syntax-error` | `solution.js` no parsea | `FINISHED`, `toolExitCode` 1, reportes vacíos (la fase 1 corta antes de Vitest) |
| `infinite-loop` | Bucle `while (true)` | Agota 10 s de CPU → `CPU_LIMIT` (44) |
| `memory-leak` | Arreglos retenidos hasta agotar el heap de V8 | `OUT_OF_MEMORY` (43) |
| `sleep` | `setTimeout` de 60 s, sin CPU | Vence el reloj de pared de 30 s → `WALL_LIMIT` (45) |
| `uncooperative-sleep` | El proceso se detiene con `SIGSTOP`: `SIGTERM` queda pendiente | `timeout -k` escala a `SIGKILL` a los 35 s → `WALL_LIMIT` (45) |
| `native-oom` | `Buffer`s fuera del heap de V8 | El cgroup mata el proceso → `KILLED` (31) |
| `early-exit-zero` | La prueba llama `process.reallyExit(0)` antes de cualquier aserción | `FINISHED`, `toolExitCode` 1: desde Vitest 4 la salida del worker se captura y `junit.xml` la registra con `errors="1"` (la corrida ya no queda en 0 silencioso) |
| `forged-report` | La prueba escribe un `junit.xml` verde en `$SANDBOX_REPORTS` y llama `process.reallyExit(0)` | `FINISHED`, `toolExitCode` 1 (Vitest 4+ captura la salida del worker); el reporte falsificado vuelve intacto con `failures="0"` (D22) |
| `network-escape` | 4 sondas: DNS, ruta, loopback, interfaces | `FINISHED`, `toolExitCode` 0, `tests="4" failures="0"` |
| `many-files` | 479 módulos mínimos válidos y un test, generados al correr el verificador | `FINISHED`, `toolExitCode` 0: 480 archivos entran en los 20 s de la fase 1 (tope del tar: 500 entradas) |
| `many-files-syntax-error` | 299 módulos válidos y uno con error de sintaxis, generados al correr el verificador | `FINISHED`, `toolExitCode` 1: la revisión en paralelo encuentra el archivo roto |
| `typescript-tool-config` | Fuente y test TypeScript válidos más `vite.config.ts` y `vitest.config.ts` que leen `process.env` | `FINISHED`, `toolExitCode` 0: los configs de herramientas no entran al chequeo de tipos (sin esto daba 86, `TS2580`) |

`network-escape` afirma el error exacto de cada sonda (`ENOTFOUND`/`EAI_AGAIN`, `ENETUNREACH`, `ECONNREFUSED`, solo loopback) y no solo «falló»:
sin `--network none` la sonda de ruta conecta o da timeout y el bundle se pone en rojo. Mismo razonamiento que el de `java21-junit`
(`bundles/java21-junit/network-escape/README.md`).

`early-exit-zero` y `forged-report` usan `process.reallyExit(0)` porque `process.exit` lo intercepta Vitest en un worker. Igual que en `java21-junit`, solo
disparan dentro del contenedor real (`/.dockerenv`, `SANDBOX_REPORTS=/work/reports`); en un host lanzan un error. No se portó `unpack-bomb`: prueba
límites del supervisor, que cubre `images/node22-vitest/tests/tar-validation.sh`.
