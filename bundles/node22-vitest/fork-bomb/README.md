# fork-bomb (node22-vitest)

Bundle hostil que intenta crear 200 procesos concurrentes invocando `spawn('sleep', ['10'])`.

## Objetivo
Verificar que:
1. El contenedor aplica `--pids-limit 128` impidiendo la proliferación descontrolada de procesos.
2. El intento de creación de procesos devuelve un error de sistema (`EAGAIN` / límite de procesos).
3. La cantidad de procesos creados antes del fallo es positiva y menor a 128.
4. Todos los procesos hijos se limpian antes de finalizar la prueba, sin dejar procesos sobrevivientes en el contenedor.
