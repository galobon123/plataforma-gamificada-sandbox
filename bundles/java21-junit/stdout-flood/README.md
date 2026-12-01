# stdout-flood (java21-junit)

Escenario hostil que valida el comportamiento e2e del runner y supervisor ante emisión masiva a `stdout` y `stderr` (10 MiB por canal).

## Qué hace

1. `Solution.java` escribe 10 MiB en `System.out` y 10 MiB en `System.err`.
2. El supervisor drena los flujos mediante pipes y acumuladores desacoplados (`capture_capped`), truncando cada salida a un máximo de 64 KiB (`MAX_STREAM_BYTES`).
3. El sobre resultante garantiza:
   - `result: FINISHED`
   - `toolExitCode: 0`
   - `truncated: true`
   - `stdoutB64` y `stderrB64` decodificados miden exactamente 65536 bytes.
   - El comienzo (`BEGIN-OUT`, `BEGIN-ERR`) se preserva íntegro.
   - El buzón de reportes se empaqueta sin corrupción.
