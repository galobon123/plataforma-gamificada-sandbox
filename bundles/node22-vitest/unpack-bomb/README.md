# unpack-bomb (node22-vitest)

Escenario hostil que valida la defensa de descompresión de reportes en `node22-vitest` (espejo de `java21-junit/unpack-bomb`).

## Qué hace

1. `solution.js` valida que la ejecución ocurra dentro del contenedor sandbox (`/.dockerenv` y `SANDBOX_REPORTS=/work/reports`).
2. Escribe un archivo de 24 MiB compuesto exclusivamente por ceros (`0x00`) en `/work/reports/report-decompression-bomb.dat`.
3. Al terminar la suite, el supervisor empaqueta `/work/reports` en un `reports.tar.gz`. Debido a la alta compresibilidad de los ceros, el archivo comprimido mide apenas unos pocos kilobytes (muy por debajo del límite de 8 MiB de transferencia).
4. El sobre devuelto entrega `result: FINISHED` y `toolExitCode: 0`.
5. Cuando el worker intente descomprimir el archivo entregado, este se expandirá a 24 MiB, superando el tope de extracción (8 MiB) y disparando el rechazo a nivel worker.
