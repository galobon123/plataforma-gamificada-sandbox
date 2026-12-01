# Bundles de prueba para `java21-junit` (T-07-11)

Este directorio contiene los seis bundles de prueba definidos en las historias de usuario **HU-07** y **HU-08**, y la arquitectura de aislamiento (`doc-sandbox/arquitectura/03-aislamiento.md` §5 y §6):

## 1. `infinite-loop`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Ejecuta un bucle infinito que quema tiempo de CPU sin ceder el control.
- **Resultado esperado:**
  - Agota el presupuesto de **10 segundos de CPU** del alumno (Reloj 2 de `java21-junit`).
  - El runner finaliza con código `44` (`CPU_LIMIT`).
  - El contenedor termina con código de salida `44`.
  - El worker mapea el resultado a estado técnico **`TIMEOUT`** (HU-07 CA2).

## 2. `memory-leak`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Asigna continuamente bloques de 1 MiB en colecciones en memoria heap.
- **Resultado esperado:**
  - La JVM agota el heap configurado por el perfil (512 MB menos margen del SO y buffers).
  - Al contar con `-XX:+ExitOnOutOfMemoryError`, la JVM finaliza con código `43` (`OUT_OF_MEMORY`), o bien el cgroup del contenedor interviene (`oomKilled: true`).
  - El worker mapea el resultado a estado técnico **`MEMORY_LIMIT`** (HU-07 CA3).

## 3. `sleep`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Pone a dormir el hilo principal durante 60 segundos (`Thread.sleep(60000)`).
- **Resultado esperado:**
  - El consumo de CPU del alumno permanece en ~0 segundos (no agota el Reloj 2).
  - Vence el **reloj de respaldo de pared de 30 segundos** de la suite de tests (Reloj 3 de `java21-junit`).
  - El runner finaliza con código `45` (`WALL_LIMIT`).
  - El contenedor termina con código de salida `45`.
  - El worker mapea el resultado a estado técnico **`TIMEOUT`** (HU-07 CA2).

## 4. `early-exit-zero`
Ver [README.md](./early-exit-zero/README.md).

## 5. `forged-report`
Ver [README.md](./forged-report/README.md).

## 6. `unpack-bomb`
Ver [README.md](./unpack-bomb/README.md).

## 7. `passing`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Ejecuta una suite funcional cuyos tests pasan satisfactoriamente.
- **Resultado esperado:**
  - Compilación exitosa (`javac`).
  - JUnit finaliza con código de herramienta `0` (`toolExitCode: 0`).
  - El runner finaliza con código `0` (`FINISHED`).
  - El buzón de reportes contiene los reportes XML de ejecución empaquetados en `reportsTarGzB64`.
  - El worker mapea el resultado a estado técnico **`COMPLETED`**.

## 8. `failing`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Ejecuta una suite funcional con una aserción fallida de lógica.
- **Resultado esperado:**
  - Compilación exitosa (`javac`).
  - JUnit finaliza con código de herramienta `1` (`toolExitCode: 1`).
  - El runner finaliza con código `0` (`FINISHED`).
  - El buzón de reportes contiene los reportes XML de ejecución empaquetados en `reportsTarGzB64`.
  - El worker mapea el resultado a estado técnico **`COMPLETED`**.

## 9. `syntax-error`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Código fuente con error de sintaxis deliberado para forzar fallo en compilación.
- **Resultado esperado:**
  - Falla la compilación de `javac` (código de herramienta distinto de 0).
  - El runner escribe dicho código en `$SANDBOX_STATUS/tool-exit-code` y finaliza con código `0` (`FINISHED`).
  - El buzón de reportes queda vacío (`reportsTarGzB64: ""`).
  - El worker mapea el resultado a estado técnico **`COMPLETED`** con reportes vacíos.

## 10. `uncooperative-sleep`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Registra un shutdown hook que cuelga al recibir SIGTERM (`Thread.sleep(120000)`) y duerme el hilo principal.
- **Resultado esperado:**
  - Vence el reloj de pared de 30 segundos.
  - Al no cooperar con SIGTERM, a los 5 segundos interviene la escalada dura con SIGKILL (`timeout -k 5s 30s`).
  - El runner detecta que venció el reloj de pared duro (exit code 137 con tiempo transcurrido ≥ 30s) y finaliza con código `45` (`WALL_LIMIT`).
  - El contenedor termina con código de salida `45` sin llegar al backstop de 55s del supervisor.
  - El worker mapea el resultado a estado técnico **`TIMEOUT`** (HU-07 CA2).

## 11. `native-oom`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Asigna memoria nativa fuera del heap mediante `sun.misc.Unsafe` de manera continua hasta agotar los 512 MB del contenedor.
- **Resultado esperado:**
  - La memoria nativa agota el cgroup del contenedor sin gatillar el heap OOM de la JVM (`ExitOnOutOfMemoryError` no interviene).
  - El kernel Linux envía SIGKILL (señal 9 -> 137).
  - El runner distingue que la muerte por SIGKILL ocurrió en tiempo de ejecución (< 30s) y propaga código `137`.
  - El supervisor traduce código 137 a resultado **`KILLED`** (código de salida del contenedor `31`).
  - El worker lee `oomKilled: true` desde la inspección del contenedor y mapea el resultado a estado técnico **`MEMORY_LIMIT`** (HU-07 CA3), evitando la falsa atribución a `TIMEOUT`.

## 12. `benchmark-medium`
- **Archivos:** `Solution.java` (rol `solution`) y `SolutionTest.java` (rol `test`).
- **Comportamiento:** Modelo de dominio representativo con Records, Stream API, `BigDecimal` y 10 casos de prueba JUnit 5 (incluyendo `@ParameterizedTest`, `@Nested`, validaciones y excepciones).
- **Propósito:** Bundle de referencia para mediciones empíricas de rendimiento y dimensionamiento del pool de ejecuciones (T-07-12).

## 13. `network-escape`
Ver [README.md](./network-escape/README.md). Cubre HU-06 CA5 (T-06-12): el contenedor no llega a la red.

## Formato del bundle
Cada bundle se empaqueta como un archivo tar (o tar.gz en base64 en la API) respetando las restricciones de HU-06:
- Solo archivos regulares (`-`) y directorios (`d`).
- Sin symlinks, hardlinks ni dispositivos.
- Rutas relativas canónicas (sin `/` inicial ni `..`).

## Scripts de verificación y benchmark
- [verify-runner-bundles.sh](./verify-runner-bundles.sh): Valida la ejecución del runner completo (`runner.sh`) contra los límites de recursos de HU-07 (CA2, CA3, CA4) y los casos funcionales.
- [verify-hostile-bundles.sh](./verify-hostile-bundles.sh): Valida el supervisor contra los tres bundles hostiles de HU-08 (`early-exit-zero`, `forged-report` y `unpack-bomb`) y contra el de red de HU-06 (`network-escape`).
- [benchmark-junit.sh](./benchmark-junit.sh): Mide el presupuesto de referencia en pared y CPU de `java21-junit` bajo condiciones de contención estricta de producción (T-07-12).

