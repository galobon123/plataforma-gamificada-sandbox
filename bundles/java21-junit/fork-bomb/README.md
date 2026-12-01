# fork-bomb (java21-junit)

Escenario hostil que valida el aislamiento contra bombas de procesos (`--pids-limit 128` del contenedor).

## Qué hace

1. `Solution.java` intenta crear hasta 200 procesos en segundo plano con `ProcessBuilder("sleep", "10").start()`.
2. El contenedor restringe los PIDs a través de cgroups (`pids.max = 128`), por lo que la llamada a creación de procesos es interceptada y rechazada por el kernel con `IOException` (error 11, Resource temporarily unavailable).
3. La prueba afirma que se produjo el error de límite de procesos y que la cantidad de procesos creados se mantuvo estrictamente acotada por debajo de 128.
4. En el bloque `finally` se destruyen los procesos creados para evitar procesos huérfanos o zombies.
5. El contenedor finaliza normalmente (`FINISHED`, `toolExitCode 0`).
