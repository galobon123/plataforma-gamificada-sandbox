# stdout-flood (node22-vitest)

Bundle hostil que emite más de 10 MiB a `stdout` y `stderr` durante la ejecución de pruebas.

## Objetivo
Verificar de extremo a extremo que:
1. El contenedor finaliza con resultado `FINISHED` y código de salida 0.
2. `toolExitCode` es 0 (las pruebas pasan).
3. El supervisor trunca ambos streams a exactamente 64 KiB (`MAX_STREAM_BYTES = 65536`).
4. El sobre JSON reporta `"truncated": true`.
