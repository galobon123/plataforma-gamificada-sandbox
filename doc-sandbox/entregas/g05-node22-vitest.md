# Entrega G05: perfil `node22-vitest`

Estado al 2026-10-24. Esta entrega deja listo lo necesario para correr desafíos JavaScript con Vitest. El despliegue de Sandbox y del agente de Jenkins
lo hace quien recibe la entrega; acá no se despliega nada.

## 1. Qué se entrega

| Pedido de G05 | Entrega | Estado |
|---|---|---|
| Digest de la imagen `node22-vitest` y acceso de lectura | Sección 2 | Digest publicado; **falta el permiso de lectura** (lo da el dueño del paquete) |
| Perfil `node22-vitest` completo (límites, imagen por digest, `card_types`) | Sección 3, migración `V45` | Listo en este PR |
| Contrato admin: contra qué versión carga el perfil | Sección 4 | Documentado |
| Build del agente de Jenkins y `GRADER_AGENT_IMAGE` con #643 | Sección 5 | Instrucciones listas; **falta republicar el agente** (el digest nuevo todavía no existe) |

## 2. Imagen

- Paquete: `ghcr.io/lautarogperez/ms-sandbox-node22-vitest` (dueño: `usuario-demo`). Tag `1.0.0`.
- Digest: `sha256:0b02a256eb5781468e8233f7013da0f3f8572c83c201806263089442b36c86e0` (publicado el 2026-10-24, después del último cambio de `images/node22-vitest`).
- Visibilidad: **privada**. Hoy un `docker pull` con otra cuenta responde 403: es un permiso del paquete, no se arregla desde el repositorio.
- Acceso que debe dar el dueño: GitHub → Packages → `ms-sandbox-node22-vitest` → *Package settings* → *Manage access* → agregar la cuenta que descarga con rol *Read*
  (o hacer público el paquete).
- Verificación desde la cuenta que descarga:

```bash
echo "$GHCR_PAT" | docker login ghcr.io -u <usuario> --password-stdin   # PAT con read:packages
docker pull ghcr.io/lautarogperez/ms-sandbox-node22-vitest@sha256:0b02a256eb5781468e8233f7013da0f3f8572c83c201806263089442b36c86e0
```

En el host de Jenkins la imagen se baja con `.compose/jenkins/scripts/pull-runner-images.sh` (ver `.compose/jenkins/README.md`, "Runner images by digest").
Cómo se publica y se da acceso: `images/node22-vitest/README.md`, sección "Publishing and access". El workflow `build-and-push.yml` **no** construye `images/*`.

## 3. Perfil

Id `node22-vitest`, nombre "Node 22 + Vitest", `active = true`, imagen por digest (la de la sección 2).

| Parámetro | Valor |
|---|---|
| CPUs | 2.00 |
| PIDs | 256 |
| Timeout por defecto / máximo | 60 s / 60 s (opciones 30 y 60) |
| Memoria por defecto / máxima | 512 MB / 1024 MB (opciones 512 y 1024) |

Tipos de tarjeta (`card_types`):

- `methods` "Archivo de tests": selector `classes` "Archivo" (`vitest-test-file`, 1 a 1) y selector `methods` "Tests" (`vitest-test-name`, 1 a 100).
- `class` "Archivo completo": selector `classes` "Archivo" (`vitest-test-file`, 1 a 1).

### Evidencia de los límites (imagen real, construida localmente, 2026-10-24)

Corridas con el contenedor endurecido de producción (`--read-only`, sin red, `--cap-drop ALL`, `--cpus 2`, `--pids-limit 256`, tmpfs `/work`),
con el `runner.sh` real y el heap de V8 al 75% de la memoria (`SANDBOX_MEM_MB`). "Pesada" = suite generada de 12 archivos y 360 tests, con trabajo de memoria en cada uno.

| Suite | Memoria | Resultado | Tiempo | Pico de memoria (muestreado) | Pico de PIDs |
|---|---|---|---|---|---|
| `passing` | 512 MB | FINISHED, tool 0 | 3,4 s | 69 MiB | 20 |
| `failing` | 512 MB | FINISHED, tool 1 (nota, no falla de infraestructura) | 1,9 s | n/d (corrida corta) | n/d |
| pesada | 512 MB | FINISHED, tool 0 | 7,9 s | 118 MiB | 20 |
| `passing` | 256 MB (piso) | FINISHED, tool 0 | 1,8 s | n/d | n/d |
| `failing` | 256 MB | FINISHED, tool 1 | 1,9 s | n/d | n/d |
| pesada | 256 MB | FINISHED, tool 0 | 5,9 s | 125 MiB | 20 |
| `memory-leak` | 512 MB | OUT_OF_MEMORY (exit 43), el límite se aplica | 3,2 s | 232 MiB | 20 |
| `native-oom` | 512 MB | KILLED (exit 31, `OOMKilled=true`) | 1,9 s | n/d | n/d |

Además `RunnerContainerSupervisedIntegrationTest` (8 casos, 512 MB / 128 PIDs) pasó completo contra la misma imagen. Conclusión: 512 MB sobra para una suite Vitest típica
(pico medido por debajo de 130 MiB incluso con 256 MB) y 256 PIDs no produjo fallas de fork ni de hilos (pico de 20). Los límites propuestos se mantuvieron sin cambios.
Limitación: el pico sale de muestrear `docker stats` y puede subestimar picos de menos de un segundo; las suites reales muy grandes no se midieron.

### Cómo se carga

- La migración `api/src/main/resources/db/migration/V45__seed_node22_vitest_profile.sql` inserta el perfil en el deploy (`INSERT ... ON CONFLICT (id) DO NOTHING`).
  Es idempotente: reaplicarla no duplica nada. El perfil de desarrollo equivalente está en `api/src/main/resources/data.sql` (idéntico en valores).
- **Si ya existe una fila `node22-vitest` cargada a mano, se conserva tal cual** (no se pisa). Para reemplazarla por esta: `PUT` del admin con el cuerpo de la sección 4
  (sin el campo `id`), o borrar la fila a mano antes del deploy.

## 4. Compatibilidad del contrato admin

- La migración V45 **no usa la API admin**. Funciona con cualquier build que tenga Flyway hasta V44 (V44 = `add_tool_snapshot_to_grading_job`, PR #635, ya mergeada
  en `develop`), porque V45 es la siguiente migración y solo toca `grading_profile`.
- Alternativa por API (contrato actual: `CreateGradingProfileRequest`, `GradingProfileAdminController`; requiere rol admin), `POST ${app.api.private-path}/admin/grading/profiles`
  (con el valor por defecto, `POST /api/sandbox/admin/grading/profiles`), respuesta 201:

```json
{
  "id": "node22-vitest",
  "display_name": "Node 22 + Vitest",
  "image": "ghcr.io/lautarogperez/ms-sandbox-node22-vitest@sha256:0b02a256eb5781468e8233f7013da0f3f8572c83c201806263089442b36c86e0",
  "cpus": 2.00,
  "pids": 256,
  "default_timeout_sec": 60,
  "default_memory_mb": 512,
  "max_timeout_sec": 60,
  "max_memory_mb": 1024,
  "timeout_options_sec": [30, 60],
  "memory_options_mb": [512, 1024],
  "card_types": [
    {"id": "methods", "label": "Archivo de tests", "selectors": [
      {"field": "classes", "label": "Archivo", "format": "vitest-test-file", "min": 1, "max": 1},
      {"field": "methods", "label": "Tests", "format": "vitest-test-name", "min": 1, "max": 100}]},
    {"id": "class", "label": "Archivo completo", "selectors": [
      {"field": "classes", "label": "Archivo", "format": "vitest-test-file", "min": 1, "max": 1}]}
  ],
  "active": true
}
```

  `active` es opcional y, si se omite, el perfil queda **inactivo**: en ese caso hay que activarlo con `POST .../admin/grading/profiles/node22-vitest/activate`.
  `desktop_toolchain_image` y `tool_version` son opcionales y no se usan acá. Para actualizar: `PUT .../admin/grading/profiles/node22-vitest` (cuerpo de `UpdateGradingProfileRequest`).
  Un `POST` sobre un id existente responde 409 (conflicto).

## 5. Agente de Jenkins y `GRADER_AGENT_IMAGE`

El agente publicado en `ghcr.io/lautarogperez/ms-sandbox-grader-agent` con tag `1.0.0` es del 2026-10-12 y **no incluye #643**; no sirve para `node22-vitest`.
Hay que publicar uno nuevo desde un árbol que contenga #643 (merge `3e9fcdb3`, `git merge-base --is-ancestor 3e9fcdb3 HEAD`):

```bash
docker build -f grader-agent/Dockerfile -t ghcr.io/lautarogperez/ms-sandbox-grader-agent:<tag> .
docker push ghcr.io/lautarogperez/ms-sandbox-grader-agent:<tag>     # imprime "digest: sha256:<digest>"
GRADER_AGENT_IMAGE=ghcr.io/lautarogperez/ms-sandbox-grader-agent@sha256:<digest> \
  docker compose -f .compose/docker-compose.jenkins.yml --env-file .compose/jenkins/.env --profile build build agent-image
```

`<digest>` (64 hex) **todavía no existe**: lo imprime el `docker push` cuando el dueño republique. Detalle en `.compose/jenkins/README.md`, "Start and stop", paso 3.

## 6. Orden de deploy recomendado

1. Dueño del paquete: dar acceso de lectura a `ms-sandbox-node22-vitest` (sección 2) y verificar con `docker pull` por digest.
2. Dueño del paquete: construir y publicar el agente desde `develop` >= `3e9fcdb3` y anotar el digest (sección 5).
3. Desplegar la API con este PR. El build desplegado debe incluir `develop` >= `3e9fcdb3` **y** #635 (V44), porque V45 sigue a V44. Flyway aplica V45 al arrancar.
4. En el host de Jenkins: traer la imagen del runner (`pull-runner-images.sh` con el digest de la sección 2) y reconstruir `agent-image` con el `GRADER_AGENT_IMAGE` nuevo.
5. Verificar con una corrida real de un desafío JavaScript (el perfil debe aparecer en `GET .../admin/grading/profiles` y estar activo).

## 7. Pendiente (necesita personas)

- `usuario-demo` (dueño del paquete): dar lectura a la cuenta que descarga `ms-sandbox-node22-vitest` o hacerlo público.
- `usuario-demo`: republicar `ms-sandbox-grader-agent` desde `develop` >= `3e9fcdb3` y pasar el digest para `GRADER_AGENT_IMAGE`.
- Quien despliega: si ya cargó `node22-vitest` a mano, decidir si lo reemplaza (sección 3) o lo conserva.
