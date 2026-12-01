# Procedimiento de Conmutación de CI (GitHub Actions ↔ Jenkins)

Este documento describe el procedimiento operativo manual para alternar el motor de ejecución y calificación
(`GradingPipeline`) entre **GitHub Actions** y **Jenkins**, sin perder trabajos en vuelo ni requerir cambios
de código (HU-5.6-T6).

> **Modelo por destino (HU-10.2):** no existe una propiedad global que elija el CI.
> La propiedad `grading.pipeline.kind` y su variable de entorno `GRADING_PIPELINE_KIND` fueron eliminadas.
> Cada destino de ejecución es una fila de `pipeline_target` con su `kind` (`GITHUB_ACTIONS` o `JENKINS`),
> y `PipelineRouter` elige el adaptador según el `kind` del destino de cada job. Conmutar CI consiste en
> cambiar cuál destino está activo por defecto.

---

## 1. Configuración y Propiedades

La selección del destino para **nuevos despachos** se define en la base de datos:

* Cada destino es una fila de `pipeline_target` (`kind`, `base_url`/`repo`, `workflow`, `credential_ref`,
  `active`).
* Exactamente un destino está marcado como por defecto (`is_default`): los jobs sin asignación por
  challenge se despachan contra el destino activo por defecto (`PipelineTargetResolver`).
* Los jobs con asignación por challenge (`challenge_target_assignment`) usan siempre su destino asignado.
* El job guarda su destino al crearse (`grading_job.pipeline_target_id`) y el CI que lo tomó
  (`grading_job.executor_kind`).

### Requisitos por CI

* **Jenkins** (destino `kind: "JENKINS"`):
  * Adaptador: `app.jenkins.enabled=true` (`JENKINS_ENABLED=true`). Sin él, `JenkinsGrader` no se
    registra y todo despacho contra un destino JENKINS queda PENDING con reintento
    (`TransientDispatchException`).
  * Propiedades del adaptador, obligatorias cuando `JENKINS_ENABLED=true` (si faltan, la aplicación no
    inicia): `app.jenkins.base-url` (`JENKINS_URL`), `app.jenkins.user` (`JENKINS_USER`) y
    `app.jenkins.api-token` (por secret file o entorno). Se usan como respaldo; el endpoint real de cada
    despacho sale del destino (`base_url` y `workflow` de la fila).
  * `app.security.agent-job-token.enabled=true` (`AGENT_JOB_TOKEN_ENABLED=true`).
  * La fila del destino debe estar activa y su `credential_ref` apuntar al secreto correspondiente
    (por ejemplo `env:JENKINS_API_TOKEN`, con valor `<user>:<api-token>`).
* **GitHub Actions** (destino `kind: "GITHUB_ACTIONS"`):
  * El adaptador `GitHubActionsGrader` siempre está registrado: no hay switch de habilitación.
  * La fila del destino debe estar activa, con `repo`, `workflow`, `ref` y `credential_ref`
    (por ejemplo `env:GITHUB_ACTIONS_TOKEN`, con valor del token).
  * El valor del secreto debe estar disponible en el entorno de la API (o secret store / `configtree`).

> **Desacoplamiento de credenciales:** cada CI lleva sus credenciales en el `credential_ref` de su
> destino. No hay credenciales globales de GitHub Actions ni un selector de pipeline que pueda impedir el
> arranque de la aplicación; la única condición por CI es la del adaptador (`JENKINS_ENABLED`) y sus
> propiedades obligatorias.

---

## 2. Procedimiento de Corte (GitHub Actions → Jenkins)

1. **Verificar prerequisitos de Jenkins**: servidor Jenkins accesible, `JENKINS_ENABLED=true`, propiedades
   `app.jenkins.*` y secreto del destino cargados en el entorno o en el secret store (`configtree`).
2. **Mantener temporalmente credenciales de GitHub**: durante el período de drenado (timeout de 3 a 5
   minutos) no retirar el secreto del destino de GitHub, para que los trabajos en vuelo puedan seguir
   consultando o cancelando su run en GitHub Actions.
3. **Crear (si hace falta) y marcar por defecto el destino Jenkins** — rol administrador, sin reinicio:
   ```bash
   # Alta del destino (kind: "JENKINS", base_url, workflow, credential_ref), si aún no existe:
   curl -X POST "$API/api/sandbox/admin/pipeline-targets" \
        -H 'Content-Type: application/json' \
        -d '{"name":"jenkins-ci","kind":"JENKINS","baseUrl":"https://jenkins.example.org",
             "workflow":"grade","credentialRef":"env:JENKINS_API_TOKEN"}'
   # Marcarlo como único destino por defecto (idempotente):
   curl -X POST "$API/api/sandbox/admin/pipeline-targets/$ID/default"
   ```
4. **No hace falta reiniciar el servicio**: los jobs PENDING siguientes resuelven el default vigente en
   el momento de despachar; los que ya fueron despachados conservan su destino grabado.

---

## 3. Comportamiento de Trabajos en Vuelo

* **Nuevos despachos**: todo job PENDING se resuelve contra la asignación por challenge o el default
  activo al momento de despachar; `PipelineRouter` elige el adaptador por el `kind` de ese destino.
* **Trabajos existentes**: cada fila en `grading_job` guarda su destino (`pipeline_target_id`) y el CI
  que lo tomó (`executor_kind`, `GITHUB_ACTIONS` o `JENKINS`). Un job ya despachado sigue su dispatch
  guardado (queue item / build) contra la URL grabada, aunque el default haya cambiado o el destino haya
  sido editado después.
* **Timeouts y cancelación**:
  * Tanto `JobTimeoutStep` (dispatched timeout) como `JobRunningTimeoutStep` (running timeout) utilizan
    `PipelineRouter`.
  * `PipelineRouter` resuelve la cancelación utilizando el destino propio del trabajo, no la configuración
    global.
  * Si un job de GitHub Actions vence mientras el default es Jenkins, la cancelación se envía a GitHub
    Actions.
  * Si el adaptador del CI original ya no está registrado (por ejemplo `JENKINS_ENABLED=false`),
    `PipelineRouter` emite un `WARN` y continúa el flujo sin romper el barrido del watchdog.

---

## 4. Verificación del Corte

1. **Revisar logs de inicio**: el servicio debe subir sin errores; con `JENKINS_ENABLED=true` debe
   registrarse el adaptador `JenkinsGrader`.
2. **Ejecutar prueba de humo**: enviar una ejecución (`POST /executions`) y verificar en los logs que el
   despacho se realice vía `JenkinsGrader`.
3. **Inspeccionar base de datos**:
   ```sql
   SELECT job_id, state, executor_kind, pipeline_target_id, dispatched_at
   FROM grading_job
   ORDER BY job_id DESC LIMIT 5;
   ```
   Comprobar que los nuevos registros indiquen `executor_kind = 'JENKINS'`.

---

## 5. Procedimiento de Rollback (Jenkins → GitHub Actions)

1. Volver a marcar el destino de GitHub como el único por defecto (idempotente, sin reinicio):
   ```bash
   curl -X POST "$API/api/sandbox/admin/pipeline-targets/$GITHUB_ID/default"
   ```
2. Asegurar que el secreto del destino de GitHub (`credential_ref`) siga presente en el entorno.
3. Los nuevos despachos volverán inmediatamente a GitHub Actions. Los jobs que hayan quedado en vuelo en
   Jenkins seguirán su cola/build con las credenciales de Jenkins mientras permanezcan habilitadas, y sus
   cancelaciones se enviarán a Jenkins (el destino está grabado en el propio job).
4. Opcional: desactivar el destino Jenkins
   (`PUT "$API/api/sandbox/admin/pipeline-targets/$ID"` con `{"active": false}`) solo después de drenar,
   para que ningún challenge nuevo lo resuelva.
