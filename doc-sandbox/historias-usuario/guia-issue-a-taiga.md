# Guía: de un issue de GitHub a una tarea de Taiga

## Para qué sirve

Define cómo se registra en Taiga el trabajo que sale de los issues de auditoría y mejoras del Sandbox (#385 a #415 y los que vengan), sin ensuciar el burndown. Reemplaza a la guía anterior (#421).

## Qué cambia respecto de la guía anterior (#421)

| Tema | #421 | Esta guía |
|---|---|---|
| Estructura | 6 HUs «paraguas» por tema, sin sprint y que nunca se cierran | **1 épica + 1 HU** de hardening que agrupa todo |
| Quién carga | Cada autor carga su propia tarea | **Uno solo carga** las tareas y asigna cada una al autor del PR |

Lo demás de #421 se mantiene: la tarea es un PR mergeado, se carga después del merge, ya cerrada, y con el formato de 4 apartados.

## Estructura en Taiga

Sigue la numeración que ya usa el G08:

- **Épica:** `G08 - EP15 Hardening del Sandbox: auditoría y mejoras`
- **HU:** `G08 - HU-11.1 Hardening del Sandbox: auditoría y mejoras`, dentro de EP15
- **Tareas:** `HU-11.1-Tn <nombre en imperativo>`, una por PR mergeado

La HU va en el **sprint en curso**, donde se terminó el trabajo. Nunca en un sprint futuro. Las tareas se crean directamente en **Closed**.

## Regla de oro

**La tarea de Taiga se crea después de que el PR se mergea a `develop`.** Nunca antes y nunca en un sprint futuro.

## Paso a paso

1. Tomá el issue (asignátelo) y verificá que lo que dice sea cierto en el `develop` actual. No es verdad absoluta.
2. Resolvelo con el flujo de siempre: plan en `odd/tasks/`, tests primero, `./mvnw -B verify` en verde, PR contra `develop` con `Closes #N`.
3. Cuando el PR se mergea, quien centraliza la carga crea la tarea en HU-11.1:
   - nombre y descripción tomados del bloque **«Para cargar en Taiga»** del issue;
   - **asignada al autor del PR**;
   - con el PR enlazado;
   - en estado **Closed**.
4. Si el issue no se cerró solo, se cierra en GitHub con un comentario que apunte al PR.

Antes de crear una tarea, revisá que no exista ya una para el mismo PR. Si existe, se usa esa.

## Un issue y una tarea no son lo mismo

La tarea mide **un PR mergeado**, no un issue:

| Caso | Qué hacer |
|---|---|
| Un issue → una tarea | Un PR que cierra el issue. |
| Un issue → varias tareas | El issue se entrega en varios PRs. Una tarea por PR. |
| Varios issues → una tarea | Un solo PR resuelve varios issues. Una tarea que los menciona a todos. |
| Un issue → ninguna tarea | Cerrado por inválido, duplicado o ya resuelto. No se carga nada. |

## Cómo se escribe la tarea

**Nombre:** una línea, en imperativo y en español, con el prefijo `HU-11.1-Tn`.

**Descripción:** cuatro apartados cortos.

- **Qué:** el cambio concreto (endpoints, tablas o clases que toca) y el PR.
- **Por qué:** el problema que resuelve, con el issue de origen.
- **Lista cuando:** las condiciones verificables (tests, documentación, `verify` en verde).
- **Depende de:** otras tareas o issues; «nada» si no hay.

## Primera carga (18/10)

La HU-11.1 es la que Gustavo había creado como «G08 — Mejorar la observabilidad» con la guía anterior: se renombró y se reutilizó en lugar de crear otra. Ya está en **G08 - Sprint 03**, en Done.

Tareas de los PRs ya mergeados:

| Tarea en Taiga | HU | PR | Issues | Asignada a |
|---|---|---|---|---|
| HU-OBS-T1 (cargada por Gustavo) | HU-11.1 | #428 | #414 | Gustavo Miarka |
| HU-11.1-T2 | HU-11.1 | #423 | #406, #420 | Jeronimo Guemberena |
| HU-11.1-T3 | HU-11.1 | #424 | #415 | Gustavo Miarka |
| HU-11.1-T4 | HU-11.1 | #425 | #393 | Juan Cruz Carreggio |
| HU-11.1-T5 | HU-11.1 | #426 | #394 | Juan Cruz Carreggio |
| HU-11.1-T6 | HU-11.1 | #427 | #395 | Juan Cruz Carreggio |
| HU-9.4-T7 (cargada por Gustavo) | HU-9.4 | #429 | #413 | Gustavo Miarka |

#429 queda en HU-9.4 porque completa trabajo de esa HU de sprint.

## Reglas que no se saltan

- Nunca tareas ni HUs en un sprint que todavía no empezó.
- La tarea siempre queda asignada a quien hizo el PR, aunque la cargue otro.
- No se duplican tareas: si ya existe una para ese PR, se usa esa.
- `package.json` o `.github` se tocan solo con coordinación del equipo.
