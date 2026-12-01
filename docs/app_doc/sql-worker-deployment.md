# Despliegue del worker SQL del Sandbox (runbook)

Complementa [sql-sandbox-migration](sql-sandbox-migration.md) (seccion "Activacion, recuperacion y rollback"). Aqui esta la
configuracion exacta de cada proceso, como verificar el canary, como precargar la imagen y el rollback.

## Topologia

Hay **dos procesos** del mismo artefacto (imagen `api/Dockerfile`), con el mismo datasource:

| Proceso | `APP_SQL_WORKER_ENABLED` | Docker | Trafico |
| --- | --- | --- | --- |
| **API** (publico, tras el Gateway) | `false` | **ninguno**: sin `docker.sock`, sin `DOCKER_HOST`, sin `privileged` | recibe HTTP, admite operaciones SQL en la cola, nunca ejecuta SQL |
| **Worker SQL** (instancia separada) | `true` | solo el socket unix del proxy Docker filtrado | ninguno: sin puertos publicados, fuera de Eureka |

Con `APP_SQL_WORKER_ENABLED=true` en el API arranca `SqlWorker` (`@ConditionalOnProperty` en `SqlWorker` y en
`SqlRunnerConfiguration`), que intenta el canary contra Docker cada 30 s. Sin Docker nunca lo pasa: no publica heartbeat,
`capability.available` queda `false` y Practical recibe 503 en SQL. **No habilitarlo en el API.**

Docker se obtiene igual que en los runners de Java/C#: `DockerClients.connect()` lee `DOCKER_HOST` (cliente docker-java; sin la
variable usa `unix:///var/run/docker.sock`) y **solo acepta `unix://` o `npipe://`**. Un `tcp://` hace fallar el arranque del
proceso con `docker host must be a local unix or npipe socket`. Los agentes de Jenkins llegan al proxy por el volumen
`runner-socket` (`docker-compose.jenkins.yml`); el worker SQL necesita el mismo tipo de socket, no el `docker.sock` del host.

## Proceso API

Variables relevantes (el resto, las del API actual):

```text
APP_SQL_ENABLED=true
APP_SQL_WORKER_ENABLED=false            # o ausente: el default es false
APP_SQL_IMAGE=<registry>/sandbox-sql-h2@sha256:<64 hex>      # el MISMO valor que el worker
APP_SQL_ALLOWED_CLIENTS=practical-challenge-service          # el MISMO valor que el worker
APP_SQL_CAPACITY=32
APP_SQL_MAX_ATTEMPTS=2
```

No definir `DOCKER_HOST`, no montar `/var/run/docker.sock`, no `privileged`. Ver "Rollback" si el API ya quedo con el worker
encendido.

## Proceso worker

Mismo artefacto y mismas credenciales de datasource que el API (V50 no da permisos a otro rol; `sandbox_worker` se retiro en V16).

```text
APP_SQL_ENABLED=true
APP_SQL_WORKER_ENABLED=true
APP_SQL_CONCURRENCY=2                   # contenedores en paralelo; maximo 8
APP_SQL_IMAGE=<registry>/sandbox-sql-h2@sha256:<64 hex>      # IDENTICO al del API (se encola para ese digest)
APP_SQL_ALLOWED_CLIENTS=practical-challenge-service          # IDENTICO al del API
APP_SQL_CAPACITY=32
APP_SQL_MAX_ATTEMPTS=2
DOCKER_HOST=unix:///socket/docker.sock  # socket del proxy, nunca tcp://
```

* `APP_SQL_IMAGE` debe ir fijada por digest (`RunnerContainer.isPinned`): un tag hace fallar el arranque a proposito.
* **Puerto no publico**: no publicar `server.port` (8092) ni `management.server.port` (8093), red interna solamente.
* **Modo aislado (automatico)**: con `APP_SQL_WORKER_ENABLED=true` el proceso arranca, por defecto, con
  `eureka.client.register-with-eureka=false`, `app.outbox.relay.enabled=false`, `app.grading.coordinator.enabled=false`
  (tambien apaga los watchdogs de despacho y de ejecucion), `app.retention.enabled=false` y
  `app.github.practical.enabled=false` (`SqlWorkerIsolation`, registrado en `META-INF/spring.factories`). Asi el Gateway no le
  envia trafico publico a un proceso con acceso al proxy Docker y el worker no repite el trabajo de fondo del API. Estos valores
  quedan por encima de `application.properties` y por debajo de las variables de entorno y los argumentos: para forzar uno,
  definir su variable (por ejemplo `APP_OUTBOX_RELAY_ENABLED=true`). **No hace falta** `EUREKA_CLIENT_REGISTER_WITH_EUREKA=false`;
  verificar en el registro que el worker no aparece. El API (worker apagado) no cambia.
* **Sin `APP_CLIENT_SECRET` en el worker**: el flujo de tokens de Practical (`app.github.practical.enabled`, `true` por defecto
  en `prod`) solo lo consume el coordinador de grading, que el modo aislado apaga; el arranque exige `app.client-secret` unicamente
  cuando ese flujo esta activo o `AUTHZ_MODE` no es `off`. Por eso el worker arranca sin el secreto. Si se deja `AUTHZ_MODE` en
  otro valor, el secreto vuelve a ser obligatorio. Para reactivar el flujo en un worker hay que definir
  `APP_GITHUB_PRACTICAL_ENABLED=true` (no `PRACTICAL_GITHUB_TOKEN_ENABLED`, que solo alimenta a `application-prod.properties`).
* **Auditoria de los `@Scheduled` con dos instancias** (revisada en el codigo; las instancias comparten la base):
  `GradingCoordinator` y los watchdogs reclaman con `FOR UPDATE SKIP LOCKED` y pasan de estado con `UPDATE ... WHERE state = ...`
  condicionales (`GradingJobRepository`); `RetentionSweeper` toma un advisory lock de PostgreSQL; `OutboxRelay` selecciona con
  `SKIP LOCKED` pero libera el bloqueo antes de publicar, asi que dos instancias podrian publicar la misma fila (entrega al menos
  una vez, con el mismo `eventId`; el riesgo ya existe con dos replicas del API); `JobTokenPurger` es un `DELETE` idempotente.
  Es decir, no hay corrupcion de datos por correr ambos, pero el worker no necesita ninguno y su aislamiento es lo que importa.
* El socket del proxy tiene modo `0600` del uid 1000: el worker corre como `1000:1000`.
* Ejemplo completo: [`.compose/docker-compose.sql-worker.example.yml`](../../.compose/docker-compose.sql-worker.example.yml)
  (overlay con `sql-docker-proxy` y `sql-worker`; no esta enlazado a ningun entorno).

### Proxy Docker

El worker necesita estas llamadas (salen de `RunnerContainer`, `SqlContainerExecutor`, API 1.44):

| Llamada | Metodo y ruta |
| --- | --- |
| create | `POST /v1.44/containers/create` |
| attach (stdin) | `POST /v1.44/containers/{name}/attach` |
| start | `POST /v1.44/containers/{name}/start` |
| wait | `POST /v1.44/containers/{name}/wait` |
| kill | `POST /v1.44/containers/{name}/kill` |
| logs, inspect | `GET /v1.44/containers/{name}/logs`, `GET /v1.44/containers/{name}/json` |
| remove (`force`, `v`) | `DELETE /v1.44/containers/{name}` |
| **list** (cancelacion durable y barrido de huerfanos SQL) | `GET /v1.44/containers/json` |

La lista de permitidos de `docker-proxy-runner` (`docker-compose.jenkins.yml`) cubre todo **salvo `list`**. Sin `list` el canary
pasa, pero cada barrido de 30 s registra `SQL orphan sweep failed` y una cancelacion no puede forzar el borrado del
contenedor (`sandbox.sql.cleanup_failed` y `sandbox.sql.cancel_failed`).

> **Decision de seguridad.** Hay dos caminos: (a) un proxy propio para el worker con `list` permitido (lo que hace el ejemplo;
> los agentes de Jenkins no cambian); (b) agregar `containers/json` a `SP_ALLOW_GET` del `docker-proxy-runner` compartido, lo
> que tambien le permite listar contenedores a los agentes. El listado expone nombres, imagenes y labels, no variables de
> entorno ni acceso de escritura. Se recomienda (a). No se debe montar `docker.sock` en el API ni en el worker, ni usar
> `privileged`: el unico contenedor con `docker.sock` es el proxy. El proxy no inspecciona el cuerpo de `create`
> (`Privileged`, `CapAdd`, `NetworkMode`, `Devices`, imagen; limite conocido de `docker-compose.jenkins.yml`): el aislamiento
> del contenedor lo fija `SupervisedSpec`/`RunnerSpec` en el worker, que por eso nunca debe ejecutar codigo de ejercicios.

## Precargar la imagen en el host del worker

El proxy no permite `images/create`, y `RunnerContainer` no hace pull: la imagen tiene que estar en el Docker del host.

```bash
docker pull "<registry>/sandbox-sql-h2@sha256:<64 hex>"
docker image inspect "<registry>/sandbox-sql-h2@sha256:<64 hex>" --format '{{.Id}} {{.RepoDigests}}'
```

Sin la imagen, el canary falla en `create` y el log del worker lo dice (`the Docker daemon does not have the SQL image: run
docker pull ...`, ver abajo). La imagen se publica con el procedimiento de
[sql-sandbox-migration](sql-sandbox-migration.md#imagen-aislamiento-y-limites) y el release descrito en
[runner-images-release](runner-images-release.md); el digest se toma de la salida real del registro.

## Verificar el canary

1. En el log del **worker**, un canary exitoso es una sola linea INFO (y despues silencio):

   ```text
   INFO  ...sqlops.adapter.runner.SqlWorker -- SQL canary passed on image <registry>/sandbox-sql-h2@sha256:<64 hex>; worker <uuid> advertises capability
   ```

   Un canary fallido es WARN, con el motivo y el arreglo, una vez y luego cada 10 minutos si no cambia:

   ```text
   WARN  ...SqlWorker -- SQL canary on image <digest> failed: docker daemon call failed: create [no Docker endpoint answers at
         DOCKER_HOST=unset (default unix:///var/run/docker.sock): this SQL worker process needs the Docker proxy socket mounted
         and DOCKER_HOST=unix://<path of that socket>; a public API process must run with APP_SQL_WORKER_ENABLED=false];
         capability withheld, probing every 30 s (an unchanged failure is repeated here every 10 min)
   ```

   Otros motivos posibles: `[the Docker proxy refused the call with HTTP 403: its allow-list must permit ...]` (falta una
   regla en el proxy) o `...: exit 70` / `exit 43` (el contenedor corrio y fallo: revisar la imagen y los limites).
2. Base de datos (solo agregados; no leer `request_json` ni `result_json`):

   ```sql
   SELECT worker_id, runner_image, seen_at FROM sql_worker_heartbeat WHERE seen_at > now() - interval '15 seconds';
   ```

   Debe aparecer una fila con el `runner_image` igual al de `APP_SQL_IMAGE`. Se renueva en cada tick (250 ms) mientras el
   canary pasa.
3. HTTP, desde un servicio autorizado, con el token M2M de Practical: `GET /api/sandbox/sql/operations/capability` devuelve
   `{"enabled":true,"available":true,"engine_version":"h2-2.4.240-mssql-v1"}`.
4. Metricas (`/actuator/prometheus`, puerto de management del worker, solo red interna): `sandbox.sql.probe_failed` no crece,
   `sandbox.sql.oldest_queued_seconds` queda en 0 con cola vacia.

La readiness del API (`/actuator/health/readiness`: `readinessState`, `db`, `profileCatalog`) **no** incluye a `SqlWorker`, y los
`@Scheduled` corren en un pool de 6 hilos (`spring.task.scheduling.pool.size`): un canary fallido no afecta la calificacion de
Java/C# ni la readiness. El unico efecto sobre un proceso mal configurado es el log y el consumo de la tabla `sql_operation`
(`recover` cada 250 ms).

## Rollback

1. Practical: `APP_SQL_SANDBOX_ENABLED=false` (niega ejecuciones nuevas; conserva evidencia y notas).
2. Drenar o cancelar la cola, y apagar el worker (`docker compose stop sql-worker`); al apagarse retira su heartbeat.
3. Sandbox: `APP_SQL_ENABLED=false` en API y worker. No volver a un binario que ejecute material local.
4. Si el API quedo con `APP_SQL_WORKER_ENABLED=true`: ponerlo en `false` y reiniciar solo el API; no hay datos que revertir.
5. Para cambiar el digest: drenar la cola anterior o mantener un worker para el digest viejo hasta que termine sus operaciones.
