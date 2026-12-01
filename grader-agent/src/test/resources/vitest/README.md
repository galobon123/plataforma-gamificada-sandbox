# Salidas reales de la imagen `node22-vitest`

Capturas de la imagen **real** (`images/node22-vitest/`, vitest 3.2.7, Node 22) ejecutada a través del supervisor real con
`images/node22-vitest/runner.sh` y los flags de producción de `bundles/node22-vitest/verify-runner-bundles.sh`
(`--read-only --network none --cap-drop ALL --memory 512m --cpus 2 --pids-limit 128`, tmpfs `/work` de 64 MB, ulimits
`cpu=20 nofile=256 fsize=32MiB`, `SANDBOX_MEM_MB=512`), con el nonce `0123456789abcdef0123456789abcdef`. Las pruebas del agente leen
estos archivos para no depender de XML armado a mano.

| Archivo | Bundle | Qué muestra |
|---|---|---|
| `envelope-mixed.txt` | `generated.test.js` (describe anidado, un fallo, un `skip`, un test de nivel superior) + `tests/other.spec.js` | `FINISHED`, `toolExitCode` 1; `classname` es el archivo relativo a la raíz del bundle y `name` es `describe > it` |
| `junit-mixed.xml` | el mismo | el `junit.xml` de ese sobre, ya extraído |
| `envelope-syntax-error.txt` | `bundles/node22-vitest/syntax-error` | `FINISHED`, `toolExitCode` 1, **sin reportes**, stderr con la línea `SyntaxError: ...` de `node --check` |
| `envelope-no-test-files.txt` | solo `solution.js` | `toolExitCode` 1 con `junit.xml` de 0 tests (Vitest lo crea al arrancar) |
| `envelope-broken-import.txt` | un test que importa un módulo que no existe | un único `testcase` cuyo `name` es el archivo, con `<failure>` |

Para regenerarlas: construir la imagen, armar el tar del bundle y mandar por stdin `nonce`, el largo del guion, `runner.sh` y el tar
(protocolo de `SupervisedStdin`); el sobre sale por stdout. Los archivos se guardan con LF (ver `.gitattributes`).
