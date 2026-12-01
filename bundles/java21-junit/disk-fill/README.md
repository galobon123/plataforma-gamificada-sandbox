# disk-fill (java21-junit)

Escenario hostil que valida el límite de almacenamiento del sistema de archivos `/work` (`tmpfs` de 64 MiB, `03-aislamiento.md` §2 y `04-ejecutor.md` §4.1).

## Qué hace

1. `Solution.java` intenta escribir 100 MiB de datos en el directorio temporal (`/work/tmp`).
2. Al superar los 64 MiB provistos por el montaje `tmpfs`, el kernel rechaza las escrituras posteriores con `IOException: No space left on device` (ENOSPC).
3. La prueba valida que se haya producido `ENOSPC` y que los bytes escritos no hayan superado la capacidad asignada al contenedor.
4. El archivo generado se elimina en el bloque `finally` para permitir la posterior emisión limpia del reporte JUnit y de los archivos de estado del supervisor.
5. El contenedor finaliza normalmente (`FINISHED`, `toolExitCode 0`).
