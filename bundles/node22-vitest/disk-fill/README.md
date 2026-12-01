# disk-fill (node22-vitest)

Bundle hostil que intenta escribir 100 MiB en `/work/tmp` para agotar el límite de 64 MiB del tmpfs en `/work`.

## Objetivo
Verificar que:
1. El intento de escritura masiva en `/work/tmp` lanza error de sistema con código `ENOSPC` (No space left on device).
2. La cantidad total escrita antes del fallo es positiva y menor o igual a 64 MiB (67108864 bytes).
3. La prueba maneja y afirma el error `ENOSPC`, terminando con `toolExitCode = 0`.
