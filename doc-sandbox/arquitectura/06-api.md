# API de `ms-sandbox`

> Cubre los endpoints, la entrada `repo + sha`, las validaciones y errores, la idempotencia, el
> outbox y su relay, el modelo de datos, las capas internas y la salud del componente `api`. El
> contrato HTTP normativo es [`06-api.openapi.yaml`](./06-api.openapi.yaml); este documento lo
> explica y argumenta las decisiones detrás de cada parte.
>
> **Retiro del camino legado (issue 205).** `POST /executions` tiene una sola forma, `repo + sha`
> (HU-1.1). Se retiraron la forma con `files[]` y su bundle, `GET /languages`, la cola de trabajo
> RabbitMQ, el worker, el ejecutor y la sonda canaria. Las secciones que los describían se
> reescribieron; lo que sigue vigente de ese pasado es solo la lectura de ejecuciones históricas
> (tabla `executions`). Las notas de cada retiro están en `odd/tasks/retire-pr-a.md` y
> `odd/tasks/retire-pr-b.md`.

---

## Decisiones

| # | Decisión | Por qué | Descartado |
|---|---|---|---|
| **D2** | El relay del outbox corre solo en la `api` y publica `ExecutionCompleted` al bus de eventos de la plataforma (Kafka) | La `api` es dueña del esquema y del outbox. Antes enrutaba también el mensaje de trabajo a RabbitMQ; esa cola se retiró (issue 205) | Que el relay corra en otro proceso |
| **D14** | Un único documento para la API | Las dos versiones anteriores contaban lo mismo en dos registros distintos y quedaban desalineadas entre sí | Mantener un documento separado para la vista general y otro para el detalle |
| **D20** | El resultado se consulta por polling y se avisa con `ExecutionCompleted`, que lleva solo `execution_id` y `status` por el bus de eventos de la plataforma (Kafka) | La salida puede pesar hasta 8 MiB; el aviso tiene que ser chico. El bus lo mantiene el grupo de notificaciones | Que el evento lleve la salida completa |
| **D22** | El sandbox devuelve salida cruda y no emite un resultado de negocio | Ejecutar es dominio del sandbox; interpretar si una entrega es correcta es dominio de T05 | Que la API parsee el reporte y decida si la entrega es correcta |
| **D23** | Seis estados técnicos: `QUEUED`, `RUNNING`, `COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT` e `INTERNAL_ERROR` | Sin estados de negocio: `COMPLETED` significa que la herramienta terminó, no que la entrega es correcta | Estados de negocio (aprobado, desaprobado) calculados por el sandbox |
| **D24** | *(Reemplazada)* El worker escribía `RUNNING` y el estado terminal directamente en la base | El worker se retiró (issue 205). Hoy el estado de una corrección vive en `grading_job` y lo escribe la propia `api` (coordinador, HU-2.3) | Un endpoint interno de la `api` para que el worker reporte resultados |
| **D25** | Errores en `application/problem+json` (RFC 9457) con la extensión `code` | Ni la cátedra ni T05 fijaron un formato común de error; se adopta el estándar | Un formato de error propio del sandbox |
| **D26** | `429` por cola llena (`SANDBOX_QUEUE_FULL`, con `Retry-After`) y por tope de entregas en vuelo del alumno (`SANDBOX_STUDENT_LIMIT_EXCEEDED`) | Saturado no es roto: la API rechaza trabajo sin declararse caída. Las políticas existen (`QueueDepthPolicy`, `StudentExecutionLimitPolicy`); el tope del alumno aplica a entregas simultáneas distintas en vuelo (`attempt_id, source_sha`), no a evaluaciones individuales (HU-12.1-T3) | Aceptar entregas sin límite y dejar que el corrector se sature |
| **D27** | *(Reemplazada)* El `content` de cada archivo del bundle viajaba en base64 estándar | El bundle `files[]` se retiró (issue 205): el código del alumno ya no viaja en el request, se indica por `repo + sha`. `reports` de las ejecuciones históricas sigue en base64 (T-08-06) | Texto plano UTF-8 |
| **D31** | Las rutas del `grader-agent` las sirve la `api` (`sandbox-service`) bajo `/api/sandbox/public/grading-jobs/**`, con su propia cadena de seguridad OIDC (issue #220, §2.4) | Sin alta de un segundo servicio: ni registro ni par de puertos, ni imagen nueva, ni la pregunta a Identidad sobre cómo llega otro servicio a la base. Costo aceptado: sin mínimo privilegio en la base, dos esquemas de autenticación en un proceso y el mismo breaker y bulkhead del Gateway que G05 | Un servicio de corrección aparte (`correccion`), decidido el 04/10 y ratificado el 09/10/2026 |

Estas diez decisiones son las que le corresponden a la `api` dentro de la tabla única del
[`README.md`](./README.md); D24 y D27 quedan como historial de lo reemplazado.

---

## 1. Qué hace la API

La `api` es el único componente del sandbox expuesto al Gateway, y por eso es también el único
que no puede tener el socket de Docker: si lo tuviera, cualquier defecto en un endpoint público
sería un camino directo a privilegios sobre el host. Esa restricción no es un detalle de
despliegue, es la razón por la que la `api` tiene exactamente cinco responsabilidades y ninguna
más.

| # | Responsabilidad | Por qué no la puede cumplir otro componente |
|---|---|---|
| 1 | **Ser la puerta** | T05 no conoce al corrector; lo único del sandbox que ve es esta API, siempre a través del Gateway |
| 2 | **Validar antes de gastar una corrida** | Es el único punto donde rechazar cuesta microsegundos; una vez que el coordinador despacha el job, ya hay recursos comprometidos |
| 3 | **Aceptar sin ejecutar** | Persistir la ejecución y responder de inmediato es lo que convierte un pico de entregas en espera y no en caída del servicio |
| 4 | **Responder el estado** | El corrector no atiende consultas: escribe su resultado y sigue. Alguien tiene que leer esas tablas para T05 |
| 5 | **No tener el socket de Docker** | Es una responsabilidad real aunque se cumpla no haciendo nada: es la mitad de la escalera de seguridad del sandbox |

La escalera de seguridad se resume en una línea: **la `api` es la parte expuesta y no ejecuta
código del alumno**; la corrida del código corre fuera de ella (GitHub Actions con el runner de
`runner/`). Esa separación es la mitigación, no un resultado accidental del despliegue. El diseño
anterior con ejecutor y socket de Docker está retirado (ver [`04-ejecutor.md`](./04-ejecutor.md),
histórico).

### Lo que la API deliberadamente no hace

| No hace | Por qué |
|---|---|
| **Ejecutar código** | Un request que ocupa un hilo varios segundos agotaría los hilos disponibles con pocas entregas simultáneas, y el servicio parecería caído estando sano |
| **Tocar el socket de Docker** | Es privilegio sobre el host, y la `api` es lo único expuesto al Gateway (§1 de arriba) |
| **Esperar la corrida durante el request** | Aceptar es persistir la ejecución y su `grading_job` en una transacción; el coordinador despacha después (HU-2.3) |
| **Publicar al broker durante el request** | Publicar de forma sincrónica reintroduce el problema de la doble escritura (§6); `ExecutionCompleted` se escribe en el outbox y lo publica el relay |
| **Interpretar `course_id`** | Viaja y se indexa como correlación, pero el sandbox no tiene dominio de negocio: no sabe qué es un curso |
| **Interpretar la salida cruda** | El sandbox ejecuta; decidir si una entrega es correcta es dominio de T05 (D22) |

---

## 2. Endpoints

| Método | Ruta | Para qué |
|---|---|---|
| `POST` | `/api/sandbox/executions` | Solicita una ejecución indicando el código del alumno y los tests privados por `repo + sha` (§3). Responde `202` con `execution_id` y `status: QUEUED`. Exige identidad de servicio (scope `sandbox`); `401` si faltan headers de identidad, `403` si carece del scope autorizado |
| `GET` | `/api/sandbox/executions/{id}` | Consulta estado y resultado. Con `grading_job` responde `score`, `suites[]` y `tests[]` (§2.2). Las ejecuciones históricas creadas con `files[]` (tabla `executions`) siguen legibles: `result` solo aparece en estados terminales, con `stdout`, `stderr`, `reports` y `exit_code` crudos; una columna `reports` corrupta causa un error `500`. Exige identidad de servicio (scope `sandbox`); `401` si faltan headers de identidad, `403` si carece del scope autorizado |
| `GET` | `/api/sandbox/grading/profiles` | Catálogo de perfiles activos para docentes y servicio autorizado (§2.5) |
| varios | `/api/sandbox/admin/grading/profiles/**` | Rutas de administración del catálogo de perfiles (HU-8.2). Exigen rol administrador (`app.security.roles.admin`, default `ADMIN`) (§2.6) |
| `GET` | `/api/sandbox/admin/pipeline-targets` | Lista todos los destinos de ejecución (activos e inactivos, ordenados por `id`). Exige rol administrador (`app.security.roles.admin`, default `ADMIN`) (§2.7) |
| `GET` | `/api/sandbox/admin/pipeline-targets/{id}` | Obtiene el detalle de un destino de ejecución por `id`. Exige rol administrador (§2.7) |
| `POST` | `/api/sandbox/admin/pipeline-targets` | Da de alta un nuevo destino de ejecución (`is_default: false`). Exige rol administrador (§2.7) |
| `PUT` | `/api/sandbox/admin/pipeline-targets/{id}` | Actualiza un destino de ejecución (salvo `kind` e `is_default`). Exige rol administrador (§2.7) |
| `POST` | `/api/sandbox/admin/pipeline-targets/{id}/default` | Marca un destino activo como el único destino por defecto (idempotente). Exige rol administrador (§2.7) |
| `DELETE` | `/api/sandbox/admin/pipeline-targets/{id}` | Elimina un destino que no sea el actual por defecto ni esté en uso. Exige rol administrador (§2.7) |
| `GET` | `/api/sandbox/grading/targets/assignment` | Consulta el destino de corrección asignado y los disponibles para un desafío (`tests_repo + tests_path`). Exige rol docente o admin (§2.8) |
| `PUT` | `/api/sandbox/grading/targets/assignment` | Asigna, cambia o quita (`target_id: null`) el destino de corrección de un desafío. Sujeto a regla de bloqueo si ya existen entregas reales. Exige rol docente o admin (§2.8) |
| `GET` | `/api/sandbox/grading/challenges/statistics` | Estadísticas técnicas de corrección por desafío (entregas completadas, promedio técnico y tests más fallados; campos de aprobación obsoletos por compatibilidad). Exige rol docente (§2.12, issue #402) |
| `POST` | `/api/sandbox/admin/executions/{id}/regrade` | Pone en cola un run nuevo de una ejecución cuyo último estado es `INTERNAL_ERROR`, sin consumir un intento del alumno. Responde `202` con `execution_id` y `status: QUEUED`. Exige rol docente, administrador o servicio autorizado; idempotente por `Idempotency-Key` (§2.13, issue #555) |
| `GET` | `/api/sandbox/executions/{id}/evidence` | Evidencia de la corrida de una ejecución: `stdout`, `stderr` y `truncated`, tal como la entregó el agente. Exige rol docente o administrador, o identidad de servicio `MS` con scope `sandbox.executions.use`; `401` si no hay identidad, `403` para alumno o servicio sin ese scope (§2.13, issue #569) |
| `GET` | `/api/sandbox/admin/executions` | Listado de las ejecuciones reales de un desafío (`tests_repo + tests_path`) con filtros por estado, fechas e intento, paginado. Exige rol docente o administrador (§2.13, issue #575) |
| `POST` | `/api/sandbox/executions/dry-run` | Prueba un `grading.yml` borrador contra la solución modelo, sin crear una entrega. Responde `202` con `dry_run_id`, `status: QUEUED` y `config_sha256`. Exige rol docente (`app.security.roles.teacher`, default `PROFESSOR`); un servicio no es docente (§2.9) |
| `GET` | `/api/sandbox/executions/dry-run/{dry_run_id}` | Estado y resultado del dry-run, con el puntaje de cada suite. Exige rol docente (autor) o administrador (§2.9) |
| `POST` | `/api/sandbox/grading/config/validate` | Valida un `grading.yml` borrador en seco, con el mismo camino que el despacho; un `422` lista todos los errores. Docente o servicio (`MS` + `sandbox.executions.use`, §2.10) |
| `GET` | `/api/sandbox/grading/tools` | Catálogo de herramientas predefinidas con descripciones legibles (§2.15, HU-12.3-T4) |
| `POST` | `/api/sandbox/grading/tools/validate` | Valida configuración de una herramienta sin ejecutarla ni consumir cupo (§2.15, HU-12.3-T4, D56) |
| `GET` | `/actuator/health` | `liveness` y `readiness` separados (§9). Se sirve por el puerto de management (`MANAGEMENT_PORT`, `8093` por defecto), no por el puerto de negocio ni por el Gateway |
| `GET` | `/api/sandbox/public/ping` | Ping anónimo para verificar la conectividad por el dominio público |
| varios | `/api/sandbox/public/grading-jobs/**` | Rutas del `grader-agent` (HU-3.1). Exigen el token OIDC de GitHub Actions, no los headers del Gateway (§2.4) |

Toda llamada llega siempre a través del API Gateway; no hay comunicación directa entre
microservicios. El detalle normativo de cada endpoint —esquemas de request y response, campos
obligatorios, `x-tbd` pendientes— está en
[`06-api.openapi.yaml`](./06-api.openapi.yaml); esta sección solo resume qué hace cada uno y por
qué.

El anexo [`06-api.openapi.yaml`](./06-api.openapi.yaml) es el contrato **autoritativo** de la API; `docs/api_doc/swagger.json` es la salida que SpringDoc genera del código y `SpringDocConfigTest` falla si sus códigos de respuesta se apartan del anexo o si el archivo versionado queda desactualizado (se regenera con `-Dswagger.update=true`).

`GET /actuator/health` no es un endpoint de negocio (y escucha en el puerto de management `8093`, que el Gateway no publica), pero está expuesto por el mismo motivo
que los demás: separar `liveness` de `readiness` (§9) es lo que le permite al orquestador de
contenedores distinguir un componente saturado de uno realmente caído. `GET /api/sandbox/languages`
(catálogo de perfiles heredado del camino `files[]`) fue retirado; el catálogo de perfiles activos
se consulta dinámicamente desde la base de datos a través de `GET /api/sandbox/grading/profiles` (§2.5).

**Wire naming.** Los cuerpos HTTP de la `api` (request y response) usan `snake_case`
(`profile_id`, `attempt_id`, `execution_id`, `queue_position`, `exit_code`, `class_name`,
`method_name`). El código Java sigue en camelCase. El nombre de wire se declara con `@JsonProperty`
explícito en cada record, sin una estrategia global de Jackson: así el nombre queda acotado al
campo, se puede buscar y no depende de cómo se cablee el mapper (convención `snake-case-wire-java`).
El `ObjectMapper` de Jackson 2 de `MappersConfig`, que usan el outbox y Kafka, es independiente del
`JsonMapper` de Jackson 3 que sirve HTTP. El mensaje Kafka de `ExecutionCompleted` también va en `snake_case` (`contratos-kafka` v8, issue 273), con
el mismo criterio y con records de wire propios (`PlatformEventEnvelope`, `ExecutionCompletedPayload`).
Quedan fuera a propósito: el payload del outbox (camelCase), los headers (`Idempotency-Key`,
`X-*`), los miembros RFC 9457 y los valores de enum.

### Identidad, permisos y organización

El Gateway valida la identidad y agrega `X-Principal-Type`, `X-User-Id`, `X-User-Roles` y
`X-Organization-Id` para las rutas tenant-aware, tanto para personas como para servicios. Los
clientes no deben enviar ni tomar esos valores del body. En `authz.mode=off` se conserva el
fallback a los roles de persona configurados (`app.security.roles.teacher` y
`app.security.roles.admin`); en `shadow` u `on`, `authz-starter` exige que `X-User-Id` sea un UUID.
La organización solo se toma del header. Una query `organization_id` opcional se compara con él;
si difiere, responde 403 `organization-mismatch`. Si falta el header en una ruta privada
tenant-aware, responde 403 `organization-required`. Las rutas públicas quedan exentas. Sandbox ya
no tiene `app.multi-org.mode` ni un fallback de tenant a TUP.
La configuración global de `/api/sandbox/admin/pipeline-targets/**` y
`/api/sandbox/admin/grading/profiles/**`, además de `/api/sandbox/whoami` y
`/api/sandbox/internal`, tampoco es tenant-aware y queda exenta.

| Ruta | Permiso | Alcance | Fallback actual |
|---|---|---|---|
| `POST /api/sandbox/executions/dry-run` | `sandbox.dry-run.write` | organization | docente |
| `GET /api/sandbox/executions/dry-run/{dry_run_id}` | `sandbox.dry-run.read` | organization | docente o admin; autor o admin |
| Persona en `POST /api/sandbox/grading/config/validate` | `sandbox.grading-config.read` | organization | docente; el scope M2M se conserva aparte |
| `GET /api/sandbox/grading/profiles` | `sandbox.grading-profile.read` | organization | docente |
| `/api/sandbox/admin/grading/profiles/**` | `sandbox.grading-profile.write` | platform | admin |
| `GET /api/sandbox/admin/pipeline-targets[/{id}]` | `sandbox.pipeline-target.read` | platform | admin |
| Mutaciones `/api/sandbox/admin/pipeline-targets/**` | `sandbox.pipeline-target.write` | platform | admin |
| `GET /api/sandbox/grading/targets/assignment` | `sandbox.target-assignment.read` | organization | docente o admin |
| `PUT /api/sandbox/grading/targets/assignment` | `sandbox.target-assignment.write` | organization | docente o admin |
| `GET /api/sandbox/grading/tools` y `POST /api/sandbox/grading/tools/validate` | `sandbox.grading-config.read` | organization | docente |
| `GET /api/sandbox/grading/challenges/statistics` | `sandbox.statistics.read` | organization | docente |
| `GET /api/sandbox/admin/executions` | `sandbox.execution.read` | organization | docente o admin |
| Persona en `GET /api/sandbox/executions/{id}/evidence` | `sandbox.execution.read` | organization | docente o admin; el scope M2M se conserva aparte |
| `POST /api/sandbox/admin/executions/{id}/regrade` | `sandbox.execution.regrade` | organization | docente o admin |

Seis handlers que admiten servicios declaran `serviceScopes = "sandbox.executions.use"` en
`@RequirePermission`, y mantienen ese scope en `@PreAuthorize`. El starter no concede acceso de
servicio por `ROLE_MS` ni por `legacyRoles`. Las rutas heredadas `POST /api/sandbox/executions`,
`GET /api/sandbox/executions`, `GET /api/sandbox/executions/{id}`, SQL y diagnóstico interno
permanecen denegadas a servicios hasta que tengan un permiso y scope aprobados; no se exponen por
inferir un scope existente.

La organización se persiste en cada ejecución, job, outbox y asignación, y filtra lecturas,
idempotencia y cuotas antes de paginar. Un recurso de otra organización responde el mismo 404 que
un identificador inexistente. Los workers toman el tenant del job persistido; consultan
`organization_status` al reclamar jobs para no procesar organizaciones suspendidas. Esa proyección
no resuelve peticiones HTTP. El Gateway valida la organización en cada petición.

V46 asignó TUP a filas existentes y agregó defaults transitorios. V49 quitó esos defaults; los
writers actuales deben proporcionar `organization_id`, sin fallback ni backfill runtime a TUP.

**Claves desconocidas.** Un cuerpo de request con las claves viejas (`profileId`, `studentId`,
`courseId`, ...) o con la clave retirada `files` se rechaza con `400` y código
`BAD_REQUEST`. Spring MVC deserializa con el mapper de Boot (Jackson 3), que por defecto
ignora las claves desconocidas; la `api` lo endurece con
`spring.jackson.deserialization.fail-on-unknown-properties=true` en `application.properties`, y todo
`@RequestBody` de la `api` hereda esa regla. Por eso no puede haber tráfico mixto: un cliente que
no migró a `repo + sha` falla de forma visible en vez de perder campos. Lo fijan los tests de
integración (`CreateExecutionIntegrationTest`).

### 2.1 Interfaz asíncrona: Notificación de finalización (`ExecutionCompleted`)

> **Issue #122:** el topic `platform.sandbox.executions.completed.v1` y el sobre CloudEvents 1.0 que fijó
> T-10-01 quedaron reemplazados por el topic de dominio `sandbox.events` y el sobre de plataforma con seis
> campos base y `organization_id` opcional (SkillHub `contratos-kafka` v3). CloudEvents sigue siendo solo el formato interno de la fila de
> outbox (ver [Formato interno de la fila de outbox](#formato-interno-de-la-fila-de-outbox-cloudevents-10)).

Además de la API síncrona HTTP, el sandbox publica notificaciones asíncronas en el bus de eventos de la plataforma (Kafka), gobernado por el Tema 11 (Social y Notificaciones), para que T05 no dependa de consultar el estado repetidamente mediante polling continuo (HU-10, D20).

| Canal / Broker | Topic por defecto | Formato del sobre | Carga útil (`payload`) | Propósito |
|---|---|---|---|---|
| Kafka (Bus de plataforma) | `sandbox.events` (DLT: `sandbox.events.DLT`) | Sobre de plataforma con seis campos base y `organization_id` opcional, JSON plano | `ExecutionCompletedData` | Notificar en tiempo real que una ejecución concluyó en un estado terminal |

El nombre del topic está desacoplado del código y se parametriza vía variable de entorno o property Spring (`app.kafka.topics.execution-completed`).

#### El patrón Claim-Check (D20, CA1, CA2)

La notificación sigue el patrón arquitectónico **Claim-Check** para preservar el rendimiento y la estabilidad del bus de eventos:

```mermaid
sequenceDiagram
    autonumber
    participant T05 as T05 (Desafíos Prácticos)
    participant KAFKA as Bus de eventos (Kafka)
    participant RELAY as OutboxRelay (api)
    participant API as api (REST)
    participant DB as PostgreSQL

    RELAY->>KAFKA: Publica EXECUTION_COMPLETED en sandbox.events (clave = execution_id)
    Note over KAFKA,T05: Solo estado y metadatos livianos (sin salida ni reportes)
    KAFKA->>T05: Entrega evento ExecutionCompleted
    T05->>API: GET /api/sandbox/executions/{id} (Claim-Check)
    API->>DB: Consulta id
    DB-->>API: Estado terminal + stdout + stderr + reports + tool_exit_code
    API-->>T05: 200 OK con resultado crudo completo
```

1. **Aviso liviano:** El evento transporta **únicamente el estado y los metadatos de correlación**. Los reportes generados por las herramientas del perfil pueden alcanzar hasta 8 MiB, tamaño que excede con creces el límite habitual de un broker de mensajería y saturaría la red.
2. **Fuente de verdad:** La salida cruda (`stdout`, `stderr`), el código de salida (`exit_code`) y los archivos de reporte (`reports`) **nunca viajan por Kafka**. Permanecen almacenados en la base de datos y se obtienen exclusivamente mediante `GET /api/sandbox/executions/{id}` (CA2).
3. **Clave de particionado:** El mensaje de Kafka utiliza obligatoriamente el `execution_id` (UUID canónico en cadena de texto) como partition key. Esto garantiza que todos los eventos asociados a una misma ejecución caigan determinísticamente en la misma partición, preservando su orden cronológico (CA1).

#### Estructura del mensaje (sobre de plataforma)

El mensaje publicado en `sandbox.events` es JSON plano UTF-8 con seis campos base y el campo
opcional `organization_id`. Todas las claves, las del sobre y las del payload, van en `snake_case`
(SkillHub `contratos-kafka` v8, issue 273); no se publica ningún alias camelCase:
- `event_id`: UUID del evento; es el `id` del evento guardado en el outbox, así que un reintento de la misma fila conserva el mismo `event_id`.
- `event_type`: `"EXECUTION_COMPLETED"` (fijo).
- `event_version`: `1` (entero, fijo).
- `timestamp`: Marca temporal UTC de generación (ISO-8601, terminada en `Z`); es el `time` del evento guardado.
- `producer`: `"tema-06-sandbox-service"` (configurable vía `app.kafka.producer-id`).
- `organization_id` (string UUID, opcional): organización persistida que originó la ejecución.
  También se incluye en el payload y en el header Kafka `organization_id`; filas históricas se
  publican con el UUID reservado TUP `00000000-0000-4000-8000-000000000001`.
- `payload`: Objeto de negocio con los campos:
  - `execution_id` (string UUID, obligatorio): coincide con la clave Kafka.
  - `idempotency_key` (string, obligatorio): clave del envío original (`submissionId:attemptNumber`).
  - `student_id` (string, obligatorio): identificador del alumno.
  - `course_id` (string, obligatorio): identificador del curso.
  - `status` (string enum, obligatorio): uno de los cuatro estados terminales (`COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`).
  - `profile_id` (string, opcional): perfil ejecutado (ej. `java21-junit`; valor informativo, no normativo: los valores provienen del catálogo de perfiles de §2.5, unificado en HU-8.2-T2).
  - `finished_at` (string ISO-8601, opcional): marca temporal de conclusión.
  - `attempt_id` (string, opcional): intento de G05 al que corresponde la corrección. Solo en el camino `repo + sha` (HU-7.1-T2); viaja junto con `sha`.
  - `sha` (string, opcional): commit corregido del **código del alumno**, no el de los tests (40 hexadecimales en minúscula). Solo en el camino `repo + sha`; viaja junto con `attempt_id`.
  - `score` (objeto `{ "earned": ..., "max": ... }`, opcional): puntaje de los tests, con hasta 2 decimales y `earned ≤ max`. Solo en el camino `repo + sha`, y puede faltar aunque vengan `attempt_id` y `sha`: una falla de infraestructura no tiene puntaje (nunca es nota cero). Es la nota de los tests, no necesariamente la final.
  - `runner_image_digest` (string, opcional, Issue #396): imagen del runner utilizada para ejecutar la corrección, pineada por digest sha256 (`.+@sha256:[0-9a-f]{64}`). Permite que jobs históricos conserven la imagen exacta con la que corrieron aunque el catálogo cambie después.
  - `tool_version` (string, opcional, HU-12.3-T2, D66): versión de la herramienta (imagen del runner) con la que se corrigió, congelada al aceptar la evaluación. Se omite en corridas aceptadas antes de `V44` y reclamadas antes de que el primer reclamo congelara el snapshot, o si el catálogo no tenía versión. Va junto a `runner_image_digest`; el evento nunca lleva límites ni otros datos internos del catálogo.
  - `executor_kind` (string enum, opcional, Issue #396): ejecutor CI/CD que procesó la corrida (`GITHUB_ACTIONS`, `JENKINS`, `LOCAL_DOCKER`).
  - `failure_cause` (string, opcional, HU-12.1-T2): código de la falla técnica, solo con `INTERNAL_ERROR`.
  - `run_number` (entero ≥ 0, HU-12.2-T3, D57): corrida que cerró; `0` la original y `N` la N-ésima re-corrida (`/regrade` o reintento automático). Una re-corrida lleva el mismo `execution_id` y un `run_number` mayor: el consumidor deduplica por `execution_id + run_number`.
  - `outcome` (string enum, opcional, HU-12.2-T3, D51): `GRADED` cuando hay `score` (con `COMPLETED`, `TIMEOUT` o `MEMORY_LIMIT`), `ERROR` con `INTERNAL_ERROR`. Se omite cuando la corrida no tiene puntaje y no falló. `NOT_APPLICABLE` está reservado y el Sandbox todavía no lo emite.
  - `organization_id` (string UUID, opcional): organización persistida de la ejecución.

  `attempt_id`, `sha` y `score` se agregaron en la versión 2.1.0 del contrato y son aditivos; `runner_image_digest` y `executor_kind` se incorporaron en el Issue #396, `run_number` y `outcome` en HU-12.2-T3, y `tool_version` en HU-12.3-T2: el evento de una ejecución histórica sale sin ellos y el `event_version` del sobre sigue en 1. El detalle por suite y por test no viaja en el evento: se consulta por `GET`.

  La versión 3.0.0 del contrato (`events.asyncapi.yaml`) es el cambio de camelCase a `snake_case` (issue 273). Cambian los nombres de las claves y no la semántica: el valor de `event_type` y el `event_version` del sobre siguen igual. Ejemplo del mensaje publicado:

  ```json
  {
    "event_id": "7d2c5e1a-9b3f-4c8d-a1e2-3f4b5c6d7e8f",
    "event_type": "EXECUTION_COMPLETED",
    "event_version": 1,
    "timestamp": "2026-10-06T18:00:01Z",
    "producer": "tema-06-sandbox-service",
    "organization_id": "11111111-1111-4111-8111-111111111111",
    "payload": {
      "execution_id": "550e8400-e29b-41d4-a716-446655440000",
      "idempotency_key": "submission-123:1",
      "student_id": "student-42",
      "course_id": "course-101",
      "run_number": 0,
      "outcome": "GRADED",
      "organization_id": "11111111-1111-4111-8111-111111111111",
      "status": "COMPLETED",
      "profile_id": "java21-junit",
      "finished_at": "2026-10-06T18:00:00Z",
      "attempt_id": "attempt-7",
      "sha": "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
      "runner_image_digest": "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d",
      "tool_version": "1.2.2",
      "executor_kind": "GITHUB_ACTIONS",
      "score": { "earned": 87.50, "max": 100 }
    }
  }
  ```

#### Formato interno de la fila de outbox (CloudEvents 1.0)

La fila de outbox que escribe la corrección terminada (`ExecutionCompletedOutboxPublisher`, en la misma transacción que el estado terminal del job) guarda el evento en formato CloudEvents 1.0 (`specversion`, `id`, `source`, `type`, `time`, `datacontenttype`, `traceparent` opcional y `data` con los campos de arriba, pero en camelCase: `executionId`, `idempotencyKey`, `studentId`, `courseId`, `profileId`, `finishedAt`, `attemptId`, `runnerImageDigest`, `executorKind`, `organizationId`). `traceparent` y `X-Request-Id` se conservan en columnas de correlación y se publican como headers Kafka; `organization_id` también se publica como header. **Este formato interno sigue en camelCase** y no cambió con el issue 273, así que las filas ya guardadas se leen sin migrar. No sale del sandbox: `OutboxRelay` lo lee y arma el sobre de plataforma al publicar, con las claves en `snake_case` (`ExecutionCompletedPayload`), lo que cubre también las filas guardadas antes del issue #122 y antes del issue 273.

El consumidor local de `users.events` actualiza la proyección `organization_status` solo para
eventos `ORGANIZATION_CREATED`, `ORGANIZATION_SUSPENDED` y `ORGANIZATION_REACTIVATED` del productor
`tema-01-users-service`, versión 1. La integración se activa con
`app.multi-org.events.enabled`. El `group.id` es fijo por despliegue
(`app.multi-org.events.group-id`, por defecto `sandbox-service-organization-status`) con
`auto.offset.reset=earliest`: las réplicas se reparten las particiones y un grupo nuevo relee el
topic desde el principio, lo que es seguro porque el upsert es idempotente. Un evento malformado se
descarta con un warning; un fallo de base se propaga y el contenedor de Kafka lo reintenta. La
invalidación de permisos `PERMISSIONS_CHANGED` queda a cargo de `authz-starter`, cuyo `group.id`
sigue siendo por instancia porque cada réplica tiene que recibir todos esos eventos.

El contrato formal normativo está definido en [`06-api.openapi.yaml`](./06-api.openapi.yaml) (sección `webhooks`), [`events.asyncapi.yaml`](./events.asyncapi.yaml) (especificación AsyncAPI 3.0) y [`events/execution-completed.v1.json`](./events/execution-completed.v1.json) (JSON Schema Draft 2020-12).

#### Estados terminales que emiten el evento

Solo transicionan hacia el evento los cuatro estados técnicos terminales (D23):
- `COMPLETED`: La herramienta del perfil concluyó su ejecución y generó salida/reportes.
- `TIMEOUT`: Excedió la cuota de CPU asignada al contenedor.
- `MEMORY_LIMIT`: Excedió la cuota de memoria RAM asignada al contenedor.
- `INTERNAL_ERROR`: Falla de infraestructura o corrida que nunca terminó (`INFRA_FAILED` o `TIMED_OUT` del job, §2.2).

Los estados transitorios `QUEUED` y `RUNNING` **nunca emiten eventos**.

#### Garantías de integración con T05
- **Cambio del wire HTTP (D29):** tras recibir `ExecutionCompleted`, T05 consulta `GET /api/sandbox/executions/{id}` (Claim-Check); esa respuesta y el request de `POST /executions` usan `snake_case` (`execution_id`, `exit_code`, `profile_id`, ...). Es un cambio incompatible: un `POST` con claves camelCase viejas, o con cualquier clave desconocida, se rechaza con `400` (hoy `BAD_REQUEST`, issue #287), y las claves camelCase de la respuesta dejan de existir. T05 migra todas las claves en la misma ventana que la `api`. El sobre y el payload de `ExecutionCompleted` también van en `snake_case` desde el issue 273 (`contratos-kafka` v8): `event_id`, `event_type`, `event_version`, `execution_id`, ... Es otro cambio incompatible, sin alias ni doble publicación; el consumidor lee solo las claves `snake_case`.
- **Entrega at-least-once:** El outbox garantiza que el aviso no se pierda por caídas del broker o de la red. Si el relay reinicia antes de confirmar en base de datos, el evento puede reenviarse. T05 **debe implementar consumo idempotente deduplicando por `event_id`**. Cada corrida de una ejecución emite un único evento terminal; una ejecución emite uno solo salvo que un docente la vuelva a correr tras un `INTERNAL_ERROR` (§2.13), caso en el que emite otro, con otro `event_id` y el mismo `execution_id`. Deduplicar solo por `execution_id` descartaría ese segundo evento, que es el resultado vigente.
- **Compatibilidad hacia adelante:** El objeto `payload` no tiene `additionalProperties: false`; los consumidores deben ignorar propiedades adicionales en revisiones menores de la versión 1.
- **Regla de versionado del evento:** agregar un campo opcional al payload es compatible (revisión menor, `event_version` del sobre no cambia); renombrar o eliminar un campo existente, o cambiar el tipo de un campo, exige subir `PLATFORM_EVENT_VERSION` y publicar doble (el nuevo y el anterior) temporalmente hasta que todos los consumidores migren.
- **Resiliencia ante caídas del bus (CA4):** Si Kafka está inaccesible o agota el timeout de confirmación (`app.kafka.publisher.confirm-timeout-ms`), el evento permanece pendiente en la tabla de outbox (`published_at IS NULL`) y se drena automáticamente cuando Kafka vuelve. Aceptar entregas no depende de Kafka.

#### Retención del broker (Kafka) vs. Purga del outbox (PostgreSQL)

Conviene distinguir expresamente dos políticas de retención independientes:
1. **Retención del topic en el broker Kafka:** La define el Tema 11, que aprovisiona y gobierna `sandbox.events` (la creación automática de topics está deshabilitada). Los 7 días acordados con Notificaciones valían para el topic anterior, `platform.sandbox.executions.completed.v1`.
2. **Política de retención y purga de la tabla outbox local (PostgreSQL):** Resuelta por el issue #398. La limpieza periódica de registros ya publicados (`status = 'PUBLISHED'` y `published_at IS NOT NULL`) la ejecuta `RetentionSweeper` mediante el puerto `OutboxCleaner` en lotes configurables (`app.retention.batch-size`, default 100) y según la ventana configurable `app.retention.outbox-duration` (default 30 días, `30d`). Filas pendientes o en cuarentena nunca se purgan. Esta purga interna no afecta la retención en Kafka ni el consumo por parte de T05.

### 2.2 `GET` del camino `repo + sha`: estados y detalle (HU-7.1)

Si la ejecución tiene un job de corrección (`grading_job`, HU-2.1), el `GET` lee de ahí; si no, lee
`execution` como siempre. El cliente no elige el camino: lo decide la existencia del job. Desde el retiro de `files[]`
(issue 205) toda ejecución nueva tiene job; la lectura de `execution` queda solo para las históricas.

**Estados públicos.** El vocabulario sigue siendo de seis estados (`QUEUED`, `RUNNING`, `COMPLETED`,
`TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`). El estado interno del job se traduce con una única tabla
(`PublicExecutionStatus`, HU-7.1-T1), la misma que usan el evento y el watchdog:

| Estado del job | Status del agente | Estado público |
|---|---|---|
| `PENDING`, `DISPATCHED` | — | `QUEUED` |
| `RUNNING` | — | `RUNNING` |
| `INFRA_FAILED`, `TIMED_OUT` | — | `INTERNAL_ERROR` |
| `COMPLETED` | `COMPLETED` | `COMPLETED` |
| `COMPLETED` | `TIMEOUT` | `TIMEOUT` |
| `COMPLETED` | `OOM` | `MEMORY_LIMIT` |
| `COMPLETED` | `INFRA_ERROR`, ausente o desconocido | `INTERNAL_ERROR` |

- `COMPLETED` del job significa "resultado aceptado", no "aprobó". El status del agente solo cuenta
  en ese estado.
- `TIMEOUT` y `OOM` son de la corrida entera. Una suite sola que vence o se queda sin memoria llega
  como `COMPLETED`, con el detalle en `suites[]`.
- Un error de compilación del alumno es `COMPLETED` con 0 puntos: es nota, no infraestructura.
- `INTERNAL_ERROR` es siempre una falla nuestra o del agente y **nunca una nota cero**.

**Detalle.** Con el resultado aceptado, el `GET` publica puntaje, suites, tests y compilación
en `snake_case`. Los jobs terminales también incluyen los metadatos disponibles (issue #388):

```json
{
  "execution_id": "550e8400-e29b-41d4-a716-446655440000",
  "status": "COMPLETED",
  "outcome": "GRADED",
  "score": { "earned": 87.50, "max": 100 },
  "score_ratio": 0.8750,
  "suites": [
    {
      "id": "basicos",
      "status": "COMPLETED",
      "visibility": "tests",
      "score": { "earned": 50.00, "max": 50.00 },
      "passed_tests": 2,
      "total_tests": 2
    },
    {
      "id": "bordes",
      "status": "TIMEOUT",
      "visibility": "tests",
      "score": { "earned": 37.50, "max": 50.00 },
      "passed_tests": 1,
      "total_tests": 2
    }
  ],
  "tests": [
    { "suite": "basicos", "class_name": "ej4.BasicTest", "method_name": "sumaPositivos", "tags": [], "status": "PASSED" },
    { "suite": "bordes", "class_name": "ej4.EdgeTest", "method_name": "nullInput", "tags": ["edge"], "status": "FAILED" },
    { "suite": "bordes", "class_name": "ej4.EdgeTest", "method_name": "emptyInput", "tags": [], "status": "NOT_RUN" }
  ],
  "compilation": { "status": "OK" },
  "created_at": "2026-10-19T10:00:00Z",
  "completed_at": "2026-10-19T10:00:12.345Z",
  "duration_ms": 2345,
  "attempt_id": "attempt-42",
  "source_sha": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "profile_id": "java21-junit",
  "tool_version": "1.2.2",
  "runner_image_digest": "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d"
}
```

| Campo | Cuándo aparece | Qué es |
|---|---|---|
| `outcome` | Job terminal con `score`, o `INTERNAL_ERROR`; si no, se omite | `GRADED` cuando hay `score` (`COMPLETED`, `TIMEOUT` o `MEMORY_LIMIT`); `ERROR` con `INTERNAL_ERROR`. `NOT_APPLICABLE` está reservado y todavía no se emite (HU-12.2-T3, D51) |
| `score` | Cuando HU-4.2 guardó el puntaje; antes se omite | Puntaje de los tests (`earned` sobre `max`, hasta 2 decimales). No necesariamente la nota final: G05 puede combinarlo con otros criterios |
| `score_ratio` | Solo con `outcome` `GRADED` | `earned / max` entre 0 y 1, redondeado a cuatro decimales (HALF_UP). No reemplaza a `score` (HU-12.2-T3, D50) |
| `suites[]` | Solo si el agente informó `COMPLETED` (vacía si no compiló) | Estado de ejecución de cada suite: `COMPLETED`, `TIMEOUT`, `OOM` o `ERROR`. Distingue "falló" de "no llegó a correr" |
| `suites[].visibility` | En cada suite de `suites[]` (camino `repo + sha`) | Política de visibilidad del feedback: `tests` (por defecto), `status` o `score` (nombres a confirmar, propuesta v3.3 §2.5). El Sandbox acepta, valida y devuelve el valor; **no filtra**: G05 filtra lo que ve el alumno (§Visibilidad del feedback) |
| `suites[].score` | En cada suite de `suites[]` cuando se recalculó a partir de `grading_config`; si no, se omite | Puntaje de la suite (`earned` sobre `max`, hasta 2 decimales) (HU-8.4-T7) |
| `suites[].passed_tests` | Igual que `suites[].score` | Cantidad de tests aprobados de la suite (HU-8.4-T7) |
| `suites[].total_tests` | Igual que `suites[].score` | Cantidad total de tests evaluados de la suite (HU-8.4-T7) |
| `tests[]` | Igual que `suites[]` | Un método de test por entrada: `suite`, `class_name`, `method_name`, `tags` y `status` (`PASSED`, `FAILED`, `ERROR`, `SKIPPED`, `NOT_RUN`). `NOT_RUN` marca un test que la suite descubrió y que nunca corrió (issue #385) |
| `compilation` | Igual que `suites[]`, y solo si el agente informó la compilación; si no, se omite | `{ "status": "OK" \| "FAILED", "reason"?: "project_too_large" \| "timed_out" \| "rejected" }`. Distingue "no compiló" de "compiló pero no hay resultados de tests", que de otro modo se ven igual (`suites[]` y `tests[]` vacíos). El campo cerrado `reason` solo se publica cuando `status` es `FAILED` (issue #386). Nunca se infiere de las listas vacías y no trae mensajes del compilador (issue #283) |
| `created_at` | Job terminal, si está disponible | Instante de creación persistido, ISO-8601 UTC |
| `completed_at` | Job terminal, si está disponible | Instante de cierre persistido, ISO-8601 UTC |
| `duration_ms` | Job terminal con `claimed_at` y `completed_at` | Diferencia entre cierre y claim en milisegundos enteros; cero es válido. No incluye espera en cola |
| `attempt_id` | Job terminal, si está disponible | Identificador del intento del job |
| `source_sha` | Job terminal, si está disponible | Commit evaluado del job |
| `profile_id` | Job terminal, si está disponible | Perfil evaluado del job |
| `tool_version` | Job terminal con snapshot de herramienta (aceptado desde `V44`, o legacy desde su primer reclamo) y con versión en el catálogo; si no, se omite | Versión de la herramienta con la que corrió, congelada al aceptar la evaluación (HU-12.3-T2, D66). No cambia si el catálogo se actualiza después ni en reintentos o recorrecciones. Una ejecución histórica sin job tampoco la trae |
| `runner_image_digest` | Job terminal con imagen fijada; si no, se omite | Imagen del runner pineada por digest `sha256`, el mismo valor que el evento `ExecutionCompleted`. Con snapshot es la del momento de aceptar; una fila legacy lo fija, junto con el snapshot, en el primer reclamo. Ni este campo ni `tool_version` exponen `cpus`, `pids` ni otros límites del catálogo |
| `failure` | Solo si `status` es `INTERNAL_ERROR` y se conoce la causa; si no, se omite | Objeto `{ "code": string, "cause": string, "retryable": boolean }` (HU-12.1-T2, HU-12.2-T3 D43). `code` es el código estable de lista cerrada (plataforma más `CauseCode` del agente) y es lo que el consumidor mapea; `cause` es una descripción técnica fija por código, para el docente y no para el alumno: nunca trae el detalle libre del agente, que sale de mensajes de excepción. P. ej. `{"code": "invalid_grading_config", "cause": "The grading configuration is invalid.", "retryable": false}` |

Los seis metadatos de la issue #388 son opcionales y se omiten (no se serializan como `null`)
en `QUEUED`, `RUNNING` y en ejecuciones históricas sin job. Terminal incluye `COMPLETED`,
`INFRA_FAILED` y `TIMED_OUT` internos, aun cuando el agente reportó error o no hay resultado.
Si el job falló antes del claim, puede informar identidad y fechas pero no `duration_ms`.
No se exponen `claimed_at` ni `dispatched_at`; en el ejemplo el claim ocurrió a las 10:00:10Z.
Los consumidores deben tolerar propiedades nuevas para conservar compatibilidad aditiva.

**Tests que nunca corrieron (issue #385):**
`tests[]` publica, además de los tests que el agente informó, los que una suite descubrió y nunca
llegó a ejecutar, con `status: NOT_RUN`. El Sandbox los agrega desde la lista de tests descubiertos
de cada suite, para las suites en `COMPLETED`, `ERROR`, `TIMEOUT` u `OOM`, y solo cuando el test no tiene
resultado. Así el alumno distingue "este test no existe" de "este test nunca corrió porque la suite
se cayó": el puntaje ya contaba esos tests como no aprobados, pero el estado no se comunicaba. Una
corrida en la que corrieron todos los tests descubiertos no publica ningún `NOT_RUN`, y una
compilación fallida (`compilation.status: FAILED`) tampoco: ahí la compilación ya explica por qué no
hay tests.

Lo que **no** viaja, a propósito:

- **Mensajes de aserción y trazas.** Un mensaje puede revelar el contenido de un test oculto. La
  respuesta se arma campo por campo, así que aunque el resultado del agente traiga uno, no sale.
- **La evidencia** (`stdout`, `stderr`) del camino nuevo: es solo para el profesor (HU-7.1-T6).
- **`job_id`**: es interno. El identificador público sigue siendo `execution_id` (HU-7.1-T5).
- **La lista de tests descubiertos** de cada suite: `suites[]` no la publica. El nombre de un test
  descubierto aparece solo cuando no corrió, y solo en las suites con visibilidad `tests` (issue #385).

Los nombres de los tests ocultos viajan a G05 detrás de la autorización M2M. Qué se le muestra al
alumno lo decide G05.

#### Visibilidad del feedback (HU-8.4)

Cada suite configurada en `grading.yml` admite el campo opcional `visibility` (nombres a confirmar,
propuesta v3.3 §2.5). Si se omite, su valor por defecto es `tests`.

| Valor | Qué ve el alumno (filtrado por G05) |
|---|---|
| `tests` | Estado de cada test (`PASSED`, `FAILED`, etc.), su nombre y sus etiquetas (por defecto). |
| `status` | Solo el estado de la prueba (aprobada o no) y su puntaje; los tests individuales quedan ocultos. |
| `score` | Solo el puntaje; los tests individuales y el estado de la prueba quedan ocultos. |

*(Nota: los nombres de los valores de visibilidad están a confirmar).*

**División de responsabilidades:**
El Sandbox acepta, valida y devuelve el valor en cada elemento de `suites[]`; **no filtra**: `tests[]`
va siempre completo en la respuesta de `GET /api/sandbox/executions/{id}` y **G05 filtra** lo que ve el alumno.
Excepción (issue #385): los tests descubiertos que nunca corrieron se publican como `NOT_RUN` solo en
las suites con visibilidad `tests`; en las suites ocultas el Sandbox no los nombra, para no revelar
un test oculto.

**Puntaje por suite y definición de suite aprobada (HU-8.4-T7):**
Cada elemento de `suites[]` incluye su puntaje desglosado (`score` con `earned` y `max`), así como los conteos de tests (`passed_tests` y `total_tests`), recalculados a partir del `grading_config` almacenado con la misma forma y regla que la consulta de dry-run (#363). Si el `grading_config` no se puede parsear o el resultado no es puntuable, estos campos se omiten (`null`).
Una suite se considera **aprobada** cuando tiene al menos un test evaluado (`total_tests > 0`), todos sus tests pasaron (`passed_tests == total_tests`) y su estado de ejecución es `COMPLETED`. Una suite sin tests evaluados informa `0/0` con puntaje 0 y **no** se considera aprobada. El Sandbox reporta los conteos y **no** agrega un booleano; G05 utiliza esta definición acordada para determinar qué expone al alumno bajo visibilidad `status`.

### 2.3 Evidencia solo para el profesor (HU-7.1-T6)

`stdout`, `stderr` y `reports` son **evidencia para el profesor**, no información para el alumno.
G05 no debe mostrárselos al alumno (pregunta 18 del desglose).

**Por qué.** La salida de una corrida mezcla lo que imprime el código del alumno con lo que imprimen
los tests: mensajes de aserción (`expected:<4> but was:<5>`), trazas con nombres de clases y métodos
de los tests ocultos, y valores de entrada de los casos. Mostrarla le permite al alumno reconstruir
los tests ocultos y ajustar la solución a ellos en lugar de resolver el ejercicio.

**Dónde está en cada camino:**

| Camino | Evidencia | ¿La expone el `GET`? |
|---|---|---|
| `files[]` (histórico, retirado) | `result.stdout`, `result.stderr`, `result.reports` | Sí, marcada como evidencia del profesor en el contrato |
| `repo + sha` | `evidence { stdout, stderr, truncated }` del agente (HU-4.4), guardada en el job | No. La respuesta trae solo `score`, `suites[]` y `tests[]` (§2.2). Al docente la entrega `GET /executions/{id}/evidence` (§2.13, issue #569) |

**Límite de esta marca.** El `GET` lo llama el backend de G05 con identidad de servicio (M2M): el
Sandbox no sabe qué usuario final está mirando, así que no puede filtrar por rol. Marcar el campo en
el contrato **no implementa** una autorización de usuario final: la restricción la aplica G05 al
decidir qué renderiza para un alumno y qué para un profesor.

### 2.4 Rutas públicas del agente (issue #220)

El `grader-agent` corre en el runner de GitHub Actions y llega a la `api` por el dominio público, a
través del Gateway, bajo el prefijo público que `sandbox-service` ya tiene publicado. En las rutas
públicas el Gateway descarta los headers `X-*` y deja pasar el `Authorization` sin decodificarlo, así
que cada ruta del agente exige el token OIDC de GitHub Actions y lo valida la propia `api`
(`security.agent`). Hasta el issue #220 estas rutas estaban asignadas a un servicio aparte, `correccion`; el
porqué del cambio está en D31.

| Ruta | Acceso |
|---|---|
| `GET /api/sandbox/public/ping` | Anónima. Verifica la conectividad por el dominio. |
| `/api/sandbox/public/grading-jobs/**` | Exige `Authorization: Bearer <token OIDC>`. Sin token responde `401 UNAUTHENTICATED`; con un token inválido, `401` (o `503` si no se pueden obtener las claves de GitHub). Todo como `problem+json` (hasta el issue #287 el `401` sin token salía sin cuerpo). |
| Otra ruta bajo `/api/sandbox/public/` | Denegada: `401` sin identidad, `403` con headers de identidad. Una ruta pública nueva se abre a mano en `SecurityConfig`. |

Las rutas concretas (manifiesto, tarballs y resultado) llegan con HU-3.1-T2 a T5, en
`grading.adapter.controller`; su contrato es el protocolo B
(`desglose-sprint-specs/E3-agente-y-modulo-correccion.md`). El issue #220 deja lista la
autenticación, sin rutas.

**Errores del token** (`AgentAuthenticationExceptionHandler`). Las respuestas nunca devuelven el
token ni el `kid`.

| `code` | Estado | Cuándo |
|---|---|---|
| `SANDBOX_INVALID_TOKEN` | `401` | Token mal formado, firma inválida o algún claim distinto del esperado |
| `SANDBOX_TOKEN_EXPIRED` | `401` | Token vencido (con 30 s de tolerancia de reloj) |
| `SANDBOX_UNKNOWN_KEY_ID` | `401` | El `kid` no está entre las claves que publica GitHub, aun después de recargarlas |
| `SERVICE_UNAVAILABLE` | `503` | No se pudieron obtener las claves de GitHub (`params.dependency: github`) |

**Configuración.** Los claims esperados están en `app.security.oidc.*` (`application.properties`): el
emisor de GitHub, el audience `sandbox-grader`, el repo y el workflow de corrección con
`refs/heads/main`. `event_name=workflow_dispatch` y `runner_environment=github-hosted` son defaults de
`OidcProperties` (`@DefaultValue`), que se pueden pisar con `app.security.oidc.expected-event-name` y
`app.security.oidc.expected-runner-environment`. Hoy el repo y el workflow apuntan
al repo de contingencia `usuario-demo/tpi-grading-pipeline`: cuando DevOps cree el repo en la
organización hay que cambiar el repo, el workflow y los dos ids.

| Variable | Qué es | Sin la variable |
|---|---|---|
| `OIDC_EXPECTED_REPOSITORY_ID` | `repository_id` numérico del repo del workflow (`gh api repos/<owner>/<repo> --jq .id`) | Vale `unconfigured`: la `api` arranca y rechaza todo token |
| `OIDC_EXPECTED_REPOSITORY_OWNER_ID` | `repository_owner_id` numérico de su dueño (`gh api repos/<owner>/<repo> --jq .owner.id`) | Ídem |

El default `unconfigured` es a propósito: sin un default, la `api` no arrancaría en los tests ni en las
corridas locales de otros equipos, y un default vacío tampoco sirve porque la validación de las
propiedades lo rechaza al arrancar. `unconfigured` nunca coincide con el `repository_id` numérico que
firma GitHub, así que la falla es cerrada (*fail closed*). El compose local no define las variables:
ahí las rutas del agente rechazan todo token. Una variable definida pero vacía (en compose,
`OIDC_EXPECTED_REPOSITORY_ID=` o `OIDC_EXPECTED_REPOSITORY_ID=${OIDC_EXPECTED_REPOSITORY_ID:-}`) hace
que la `api` no arranque: Spring aplica el default `unconfigured` solo cuando la variable no existe, y
`OidcProperties` rechaza los ids en blanco. En compose hay que omitir la variable o escribir
`${OIDC_EXPECTED_REPOSITORY_ID:-unconfigured}` (y lo mismo con `OIDC_EXPECTED_REPOSITORY_OWNER_ID`).

**Token por job (Jenkins).** Con `app.security.agent-job-token.enabled=true` las mismas rutas aceptan
además un token que firma la propia `api` (HU-5.6-T9 lo emite, T10 lo autentica). Sin el flag el
comportamiento no cambia: un token por job llega al validador OIDC y se rechaza por `alg`.

- **Formato.** JWT compacto HS256. Header `{"alg":"HS256","typ":"sandbox-job+jwt","kid":"<kid>"}`.
  Claims: `iss` (`app.security.agent-job-token.issuer`), `aud` = `sandbox-grader-job`, `sub` = `job:<id>`,
  `job_id`, `jti`, `iat`, `nbf` y `exp` (vida máxima `ttl`, 15 minutos por defecto, con `clock-skew` de 30 s).
- **Enrutamiento.** `DelegatingAgentAuthenticator` lee sin confiar el `typ` del header: `sandbox-job+jwt` va al
  autenticador del token por job y cualquier otro valor al OIDC. No es una decisión de seguridad: cada verificador
  exige su propio algoritmo, emisor y audiencia, así que un token de un tipo falla en el otro (`401 INVALID_TOKEN`).
- **Verificación**, en este orden: `Bearer` y largo máximo 1024; tres segmentos; `alg == HS256` y `typ`; `kid`
  conocido; HMAC (comparación en tiempo constante); `iss` y `aud`; `exp`, `nbf` e `iat` con la tolerancia;
  `exp - iat` no mayor al `ttl`; `sub == job:<job_id>`; `job_id` igual al `{id}` de la ruta; `jti` presente en
  `agent_job_token` para ese job y sin `revoked_at`. El detalle va al log, sin el token.
- **Identidad.** `AgentIdentity(runId, 1, jti)`. El `runId` lo da `AgentRunIdentityResolver`: con Jenkins
  habilitado es `jenkins:<job>#<build>` (`JenkinsRunIdentityResolver`, T13). Vale `jenkins:job-<id>` sin
  resolvedor y, transitoriamente, mientras el número de build todavía no se conoce. Es el valor que el caso de uso
  compara con `claimed_run_id`.
- **Uso único.** El caso de uso consume el token por job atómicamente dentro de la transacción que confirma y sirve
  el claim de `GET .../grading-jobs/{id}/manifest`. Dos solicitudes concurrentes con el mismo token producen un solo
  `200`; la perdedora responde `401 SANDBOX_TOKEN_ALREADY_USED`. Los errores de estado, incluido `409 JOB_NOT_READY`,
  revierten la transacción y no gastan el token, por lo que el agente puede reintentar con el mismo. `source.tar`,
  `tests.tar` y `result` aceptan el token ya usado mientras el job siga `RUNNING` para esa identidad (lo decide el
  caso de uso, no la autenticación).

| `code` | Estado | Cuándo (token por job) |
|---|---|---|
| `INVALID_TOKEN` | `401` | Formato, firma, `alg`, `typ`, `kid`, `iss`, `aud`, `nbf`, `iat`, vida, `job_id` distinto del `{id}`, `jti` desconocido o revocado |
| `TOKEN_EXPIRED` | `401` | `exp` vencido (con la tolerancia de `clock-skew`) |
| `SANDBOX_TOKEN_ALREADY_USED` | `401` | El token ya se consumió y se vuelve a pedir `GET /manifest` |

**OpenAPI.** Las rutas del agente quedan fuera de `springdoc.packages-to-scan` y de
`06-api.openapi.yaml` a propósito: ese contrato lo consume G05 con los headers del Gateway, y estas
rutas las llama solo el runner de CI con otro esquema de autenticación.

### 2.5 Catálogo de perfiles (HU-8.1)

El endpoint `GET /api/sandbox/grading/profiles` expone el catálogo dinámico de perfiles de corrección activos almacenados en la base de datos (HU-8.1-T4).

**Para qué sirve y quién lo consume.**
Lo consume el frontend docente (G05) a través del API Gateway para que el profesor pueda seleccionar el perfil de corrección al configurar un desafío práctico (ej. timeout, memoria y tipos de selectores de pruebas soportados). También lo consume el Motor de Desafíos como servicio para consultar el mismo catálogo.

**Autorización.**
- Requiere docente (`app.security.roles.teacher`, `PROFESSOR` por defecto) **o** un servicio con `MS` y `sandbox.executions.use` (`RoleExpressions.REQUIRES_TEACHER_OR_SERVICE`). No concede acceso a un usuario que solo tenga rol `ADMIN`.
- Un servicio sin ambos permisos, incluido uno que envíe scopes literales `ROLE_*`, recibe `403 FORBIDDEN`; esos scopes se descartan y no sustituyen el scope canónico.
- Llamadas sin headers de identidad son rechazadas con `401` y código `UNAUTHENTICATED`.
- Llamadas con identidad válida pero sin docente ni scope de servicio (ej. rol `STUDENT` o solo `ADMIN`) son rechazadas con `403` y código `FORBIDDEN`.
- Ambos errores se emiten en formato RFC 9457 (`application/problem+json`).
- El scope de servicio quedó decidido en el issue #595 (D55 y D59 del `README.md`): no hay scope propio; el único consumidor de servicio es Practical, con `MS` + `sandbox.executions.use`.

**Ejemplo de respuesta (`200 OK`):**

```json
{
  "profiles": [
    {
      "id": "java21-junit",
      "display_name": "Java 21 + JUnit 5",
      "image": "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65",
      "desktop_toolchain_image": null,
      "card_types": [
        {
          "id": "methods",
          "label": "Métodos específicos de una clase",
          "selectors": [
            {
              "field": "classes",
              "label": "Clase",
              "format": "java-binary-name",
              "min": 1,
              "max": 1
            },
            {
              "field": "methods",
              "label": "Métodos",
              "format": "java-identifier",
              "min": 1,
              "max": 100
            }
          ]
        },
        {
          "id": "class",
          "label": "Clase completa",
          "selectors": [
            {
              "field": "classes",
              "label": "Clase",
              "format": "java-binary-name",
              "min": 1,
              "max": 1
            }
          ]
        }
      ],
      "limits": {
        "default_timeout_sec": 120,
        "max_timeout_sec": 120,
        "timeout_options_sec": [10, 20, 30, 60, 120],
        "default_memory_mb": 1024,
        "max_memory_mb": 1024,
        "memory_options_mb": [256, 512, 1024]
      }
    }
  ]
}
```

**Significado de los campos:**
- `profiles[]`: lista de perfiles activos en el catálogo. Si no hay perfiles activos, devuelve un arreglo vacío `[]`.
  - `id`: identificador único del perfil (ej. `java21-junit`).
  - `display_name`: nombre legible para la interfaz docente.
  - `image`: imagen OCI del runner de corrección fijada por digest sha256.
  - `desktop_toolchain_image`: imagen opcional para el toolchain de escritorio; `null` si no aplica.
  - `card_types[]`: tipos de tarjetas de prueba que el perfil soporta (ej. tests por clase o métodos específicos).
    - `id`: identificador del tipo de tarjeta (`methods`, `class`).
    - `label`: texto descriptivo para la UI.
    - `selectors[]`: campos de selección configurables para esa tarjeta.
      - `field`: nombre del campo (ej. `classes`, `methods`).
      - `label`: etiqueta para la interfaz docente.
      - `format`: regla de formato y validación de entrada (`java-binary-name`, `java-identifier`, `vitest-test-file`, `vitest-test-name`, `dotnet-type-name`, `dotnet-method-name`). El prefijo es la familia (`java`, `vitest` o `dotnet`) y todos los selectores de un perfil son de una sola. Un perfil con algún selector `vitest-test-file` lleva `runner.kind: "vitest"` en su manifiesto y uno con selectores `dotnet-*` lleva `runner.kind: "dotnet"`; los dos se ejecutan con el agente en modo supervisado. La clave se omite para el runner Java.
      - `min`: cantidad mínima de elementos permitidos.
      - `max`: cantidad máxima de elementos permitidos.
  - `limits`: límites y opciones de recursos configurables para las ejecuciones bajo este perfil.
    - `default_timeout_sec`: tiempo límite de ejecución por defecto en segundos.
    - `max_timeout_sec`: tiempo límite de ejecución máximo permitido en segundos.
    - `timeout_options_sec`: lista de valores enteros permitidos para seleccionar el timeout.
    - `default_memory_mb`: memoria RAM por defecto asignada en megabytes.
    - `max_memory_mb`: memoria RAM máxima permitida en megabytes.
    - `memory_options_mb`: lista de valores enteros permitidos para seleccionar la memoria.

*Nota de diseño:* los campos de infraestructura interna de la base de datos como `cpus`, `pids` o la bandera `active` no forman parte del contrato público del endpoint y no se exponen al docente.

**Cambio del campo `image` en `grading.yml` (HU-8.1-T5):**
El campo `image` dentro de `grading.yml` pasa a ser opcional y queda deprecado. Si un repositorio de pruebas aún lo incluye, el servicio lo acepta e ignora registrando un `WARN`, garantizando que la imagen del runner provenga siempre de forma autoritativa del perfil registrado en el catálogo (HU-8.2-T2).

### 2.6 Administración del catálogo de perfiles (HU-8.2)

La administración del catálogo es una API sin interfaz gráfica, diseñada para que los operadores del Sandbox puedan gestionar íntegramente los perfiles de corrección (altas, modificaciones, activaciones, desactivaciones y rotación de imágenes de ejecución) directamente a través de HTTP (HU-8.2-T1).

#### Contexto y autorización

- **Ruta base:** `${app.api.private-path}/admin/grading/profiles` (resuelve a `/api/sandbox/admin/grading/profiles`).
- **Control de acceso:** Todas las rutas administrativas exigen rol de administrador (`@PreAuthorize(RoleExpressions.REQUIRES_ADMIN)`). El nombre del rol se configura en la propiedad `app.security.roles.admin` (por defecto `ADMIN`). La autorización evalúa el encabezado `X-User-Roles` que inyecta el API Gateway mediante `@roleAccess.isAdmin(authentication)`.
- **Rechazos de seguridad:**
  - Peticiones sin cabeceras de autenticación: `401 UNAUTHENTICATED`.
  - Peticiones con identidad pero sin el rol administrador (ej. docentes con `PROFESSOR`, alumnos con `STUDENT` o identidades de servicio con rol `MS`): `403 FORBIDDEN`.
  - Ser administrador no implica ser docente ni viceversa; si se desea autorizar a un administrador en las rutas docentes, debe incluirse explícitamente en la lista `app.security.roles.teacher=PROFESSOR,ADMIN` (HU-8.1-T3).

#### Endpoints de administración

| Método | Ruta | Descripción | Respuestas |
|---|---|---|---|
| `GET` | `/api/sandbox/admin/grading/profiles` | Lista todos los perfiles del catálogo (tanto activos como inactivos) ordenados por `id` ascendente. | `200` (`GradingProfilesAdminResponse`), `401`, `403` |
| `GET` | `/api/sandbox/admin/grading/profiles/{id}` | Recupera la representación administrativa completa de un perfil por su identificador. | `200` (`GradingProfileAdminResponse`), `401`, `403`, `404 SANDBOX_PROFILE_NOT_FOUND` |
| `POST` | `/api/sandbox/admin/grading/profiles` | Da de alta un nuevo perfil de corrección. Responde `201 Created` con encabezado `Location: /api/sandbox/admin/grading/profiles/{id}`. | `201`, `400 VALIDATION_ERROR`/`BAD_REQUEST`, `401`, `403`, `409 SANDBOX_PROFILE_ALREADY_EXISTS`, `422 SANDBOX_PROFILE_INVALID` |
| `PUT` | `/api/sandbox/admin/grading/profiles/{id}` | Actualiza los atributos del perfil (salvo `id` y `active`). Devuelve el perfil actualizado. | `200`, `400 VALIDATION_ERROR`/`BAD_REQUEST`, `401`, `403`, `404 SANDBOX_PROFILE_NOT_FOUND`, `409 SANDBOX_PROFILE_IN_USE`, `422 SANDBOX_PROFILE_INVALID` |
| `POST` | `/api/sandbox/admin/grading/profiles/{id}/activate` | Activa un perfil para que quede disponible en el catálogo docente. Idempotente. | `200`, `401`, `403`, `404 SANDBOX_PROFILE_NOT_FOUND` |
| `POST` | `/api/sandbox/admin/grading/profiles/{id}/deactivate` | Desactiva un perfil impidiendo su uso en nuevas ejecuciones. Idempotente; sujeto a guardia de concurrencia. | `200`, `401`, `403`, `404 SANDBOX_PROFILE_NOT_FOUND`, `409 SANDBOX_PROFILE_IN_USE` |

*Regla de persistencia (nunca se borra):* No existe operación `DELETE`. Los perfiles nunca se eliminan físicamente de la base de datos para preservar la trazabilidad e integridad lógica con las tablas históricas de `grading_job` y `executions` (las cuales almacenan el `profile_id` como texto sin clave foránea física).

#### Reglas del ciclo de vida

1. **Un perfil nace inactivo:** En la creación (`POST`), el campo `active` es opcional y adopta por defecto `false` (`Boolean.TRUE.equals(active)`). Esto permite al operador verificar la configuración técnica y ejecutar pruebas antes de habilitarlo para el cuerpo docente.
2. **Idempotencia de estado:** Invocar `POST /{id}/activate` sobre un perfil ya activo, o `POST /{id}/deactivate` sobre uno ya inactivo, no produce error ni reescritura innecesaria: devuelve de inmediato `200 OK` con el perfil en su estado actual.
3. **Inmutabilidad del identificador:** La operación `PUT /{id}` actualiza todos los datos configurables pero no admite el cambio de `id` (viene fijado en el path) ni altera la bandera `active` (conserva el estado previo). Si el cliente incluye `id` o propiedades desconocidas en el cuerpo JSON, el deserializador de Jackson falla con `400 BAD_REQUEST` debido a `spring.jackson.deserialization.fail-on-unknown-properties=true`.

#### Cuerpo del request y formato de respuesta

Los cuerpos se transmiten en `snake_case` con anotaciones `@JsonProperty` explícitas:

- **Alta (`CreateGradingProfileRequest`):**
  - `id`: identificador canónico (`^[a-z0-9][a-z0-9-]*$`, hasta 50 caracteres).
  - `display_name`: nombre descriptivo legible (hasta 100 caracteres).
  - `image`: imagen OCI del runner de corrección fijada obligatoriamente por digest SHA-256 (`^.+@sha256:[0-9a-f]{64}$`, hasta 300 caracteres).
  - `desktop_toolchain_image`: imagen opcional de la toolchain de escritorio del alumno (hasta 300 caracteres; si no es nula, exige fijación por digest SHA-256).
  - `cpus`: cuota de CPU asignada (`BigDecimal`, `0 < cpus <= 1024`).
  - `pids`: límite de procesos concurrentes (`Integer`, `1 <= pids <= 1048576`).
  - `default_timeout_sec`: timeout por defecto en segundos (`1 <= default <= max <= 3600`).
  - `default_memory_mb`: memoria por defecto en MB (`256 <= default <= max <= 65536`).
  - `max_timeout_sec`: timeout máximo permitido en segundos (`max <= 3600`).
  - `max_memory_mb`: memoria máxima permitida en MB (`256 <= max <= 65536`).
  - `timeout_options_sec`: arreglo de opciones de timeout en segundos, no vacío, estrictamente ascendente, acotado a `max_timeout_sec` y conteniendo obligatoriamente `default_timeout_sec`.
  - `memory_options_mb`: arreglo de opciones de memoria en MB, no vacío, estrictamente ascendente, con valores desde 256, acotado a `max_memory_mb` y conteniendo obligatoriamente `default_memory_mb`.
  - `card_types`: arreglo de tipos de tarjeta no vacío. Cada tipo contiene `id`, `label` y una lista de selectores (`field`, `label`, `format`, `min`, `max`), exigiendo siempre el selector `classes` y respetando topes de `GradingSelect`.
  - `active`: booleano opcional (por defecto `false`).
  - `tool_version`: versión de la herramienta que trae la imagen (el `VERSION` de la imagen, p. ej. `1.2.2`), opcional (HU-12.3-T2). Hasta 50 caracteres y no puede ser vacía ni solo espacios; un valor inválido responde `400 VALIDATION_ERROR`. El perfil `java21-junit` se siembra con `1.2.2`. El catálogo la guarda y cada evaluación aceptada la congela con la imagen y los límites (D66).
- **Modificación (`UpdateGradingProfileRequest`):** Mismos campos que el alta, omitiendo `id` y `active`. En `tool_version`, omitir el campo conserva la versión guardada mientras la `image` no cambie; si el `PUT` cambia la `image` y no envía `tool_version`, la versión guardada pasa a `null` (una versión vieja no puede describir una imagen nueva). Una `tool_version` enviada explícitamente siempre se guarda.
- **Respuesta (`GradingProfileAdminResponse`):** Estructura equivalente a la respuesta docente `GradingProfileResponse` (§2.5), expandida con los atributos de infraestructura que el docente no ve: `cpus`, `pids`, el booleano `active` y `tool_version` (`null` si el perfil no la declara). `activate` y `deactivate` no la modifican.

#### Errores de las invariantes del perfil

Una violación de dominio al crear o modificar un perfil responde
`422 SANDBOX_PROFILE_INVALID` con `application/problem+json`. `params.field`
identifica el campo del request de forma explícita y estable; no se deduce
ni debe deducirse del texto de `detail`, que puede cambiar sin alterar ese campo.
Sus valores posibles son:

- `id`, `display_name`, `image`, `desktop_toolchain_image`;
- `cpus`, `pids`;
- `default_timeout_sec`, `max_timeout_sec`, `timeout_options_sec`;
- `default_memory_mb`, `max_memory_mb`, `memory_options_mb`;
- `card_types` (incluye las invariantes de las tarjetas y sus selectores).

Los errores de formato o Bean Validation conservan su respuesta `400` descrita
arriba. Un fallo interno ajeno a las invariantes no se presenta como perfil
inválido: pasa al manejo global de errores; una excepción inesperada produce
`500 INTERNAL_ERROR` sin exponer el detalle interno.

**Ejemplo de respuesta administrativa (`200 OK` / `201 Created`):**

```json
{
  "id": "java21-junit",
  "display_name": "Java 21 + JUnit 5",
  "active": true,
  "image": "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65",
  "desktop_toolchain_image": null,
  "cpus": 2.0,
  "pids": 512,
  "card_types": [
    {
      "id": "methods",
      "label": "Métodos específicos de una clase",
      "selectors": [
        {
          "field": "classes",
          "label": "Clase",
          "format": "java-binary-name",
          "min": 1,
          "max": 1
        },
        {
          "field": "methods",
          "label": "Métodos",
          "format": "java-identifier",
          "min": 1,
          "max": 100
        }
      ]
    },
    {
      "id": "class",
      "label": "Clase completa",
      "selectors": [
        {
          "field": "classes",
          "label": "Clase",
          "format": "java-binary-name",
          "min": 1,
          "max": 1
        }
      ]
    }
  ],
  "limits": {
    "default_timeout_sec": 120,
    "max_timeout_sec": 120,
    "timeout_options_sec": [10, 20, 30, 60, 120],
    "default_memory_mb": 1024,
    "max_memory_mb": 1024,
    "memory_options_mb": [256, 512, 1024]
  }
}
```

#### Guardia de concurrencia `SANDBOX_PROFILE_IN_USE` (409 Conflict)

Para garantizar la estabilidad operativa de los jobs en ejecución, la API impone una guardia de seguridad transaccional:
- **Cuándo se activa:**
  1. Al intentar desactivar un perfil activo (`POST /{id}/deactivate`).
  2. Al realizar un `PUT /{id}` que reduce el límite máximo de timeout (`max_timeout_sec < existing.max_timeout_sec`) o el límite máximo de memoria (`max_memory_mb < existing.max_memory_mb`).
- **Condición de rechazo:** Si existen correcciones en curso para ese perfil en estado `DISPATCHED` o `RUNNING` (`countByProfileIdAndStateIn(id, ["DISPATCHED", "RUNNING"]) > 0`). En tal caso, el servicio rechaza la petición con `409 Conflict` y código `SANDBOX_PROFILE_IN_USE` (incluyendo `params: { "profileId": "<id>" }`).
- **Motivación técnica:** Desde la issue #298, la lectura de manifiesto (`BuildGradingManifest`) y la recepción de resultados (`ReceiveGradingResult`) utilizan `parseStored`, por lo que los topes ya persistidos en el job no se rompen si se bajan los máximos del catálogo. Desde D66 (HU-12.3-T2) los jobs aceptados además llevan congelados imagen, límites y topes (`tool_snapshot`) y no consultan el catálogo al despachar ni al reclamar. Sin embargo, la guardia se preserva como un invariante de negocio estricto: no debe alterarse el contexto de ejecución de un perfil ni retirarse de servicio mientras haya ejecuciones en curso.
- **Evaluaciones ya aceptadas (D66):** desactivar, quitar o modificar un perfil no altera una evaluación ya aceptada (normal o dry-run): imagen, versión, límites y topes viajan congelados en `grading_job.tool_snapshot`, y el despacho, el reclamo, el reintento, el re-despacho y la recorrección no consultan el catálogo. Un job con snapshot corre aunque su perfil esté inactivo. Una fila anterior a `V44` sin snapshot lee el catálogo vivo hasta su primer reclamo, cuando se congelan juntas la imagen y el snapshot completo; desde entonces se comporta como un job con snapshot.
- **Operaciones no bloqueadas:** Cambiar el digest de la imagen (`image`), incrementar los topes máximos, modificar las opciones intermedias o activar un perfil siempre se admiten, incluso con jobs en curso.

#### Auditoría de mutaciones

Cada mutación sobre el catálogo (`create`, `update`, `activate`, `deactivate`) emite un registro de auditoría a nivel `INFO` en el log de la aplicación:
```text
Admin <usuario> performed <accion> on profile <id>: changed fields [<campos>]
```
El nombre del administrador se extrae de `Authentication.getName()` en el `SecurityContextHolder`. Por motivos de seguridad, nunca se vuelca el cuerpo completo del request al log.

#### Procedimientos operativos

1. **Cómo rotar un digest de runner:**
   - Realizar un `PUT /api/sandbox/admin/grading/profiles/{id}` enviando el JSON completo con el nuevo digest SHA-256 en el campo `image`.
   - La nueva imagen rige para las evaluaciones que se acepten desde ese momento, sin necesidad de reiniciar ni redesplegar el servicio (HU-8.2-T2). Una evaluación ya aceptada conserva la imagen, la versión y los límites con los que se aceptó, aunque todavía no se haya reclamado (D66, HU-12.3-T2). Solo las filas anteriores a V44 (sin `tool_snapshot`) leen el catálogo vivo, hasta su primer reclamo: ahí se congelan juntos la imagen y el snapshot completo (D66).
2. **Cómo desactivar un perfil:**
   - Ejecutar `POST /api/sandbox/admin/grading/profiles/{id}/deactivate`.
   - Si la llamada responde `409 SANDBOX_PROFILE_IN_USE`, significa que existen entregas en procesamiento bajo ese perfil. El operador debe esperar a que los jobs pasen a estados terminales (`COMPLETED`, `INFRA_FAILED`, `TIMED_OUT`) y reintentar.
   - Una vez desactivado, el perfil deja de mostrarse en `GET /api/sandbox/grading/profiles` y cualquier intento de crear entregas en `POST /executions` con ese perfil se rechaza con `422 SANDBOX_UNSUPPORTED_LANGUAGE` (HU-8.2-T2).
3. **Cómo corregir un perfil mal cargado:**
   - Si el perfil está inactivo (`active = false`), se pueden corregir sus valores mediante `PUT /api/sandbox/admin/grading/profiles/{id}` sin riesgo de afectar el tráfico docente, o bien dejarlo inactivo y dar de alta otro perfil con un `id` diferente.
   - Si el perfil ya estaba activo y se detectan datos erróneos, se recomienda desactivarlo primero (`POST /{id}/deactivate`) si no hay jobs en vuelo, o corregirlo directamente mediante `PUT` (teniendo en cuenta que la guardia impedirá bajar los topes máximos si hay jobs en vuelo).
4. **Aviso de despliegue y migración V21 (HU-8.2-T2):**
   - Las variables de entorno históricas como `GRADING_JAVA21_RUNNER_IMAGE` y la configuración `app.grading.profiles.*` fueron eliminadas en HU-8.2-T2; la imagen, CPU, PIDs y defaults de cada perfil salen exclusivamente del catálogo.
   - La migración `V21__grading_profile_catalog.sql` siembra inicialmente la fila `java21-junit` con el digest por defecto.
   - **Al desplegar en un entorno existente (especialmente producción):** el operador debe verificar si la variable `GRADING_JAVA21_RUNNER_IMAGE` que se usaba en ese entorno difería del digest sembrado por `V21` y alineado por `V29` (`5accafed…`; V29 solo cambia la fila si todavía tiene la imagen sembrada por V21). Si difería, debe ejecutarse un `PUT /api/sandbox/admin/grading/profiles/java21-junit` inmediatamente después del despliegue para sincronizar el catálogo con la imagen real deseada.

#### Sección CON-402: Diferencia con la toolchain del desktop del alumno

- **Imagen de corrección (`image`):** Es la imagen OCI con la que el contenedor efímero del Sandbox compila con `javac` y ejecuta las suites JUnit (`ConsoleLauncher`, HU-4.0, [`09-decision-herramienta-del-runner.md`](./09-decision-herramienta-del-runner.md)).
- **Toolchain de escritorio (`desktop_toolchain_image`):** Representa la imagen que el alumno utiliza en el entorno de escritorio de Desafíos Prácticos gestionado por G05 (contrato CON-402, `propuesta-sandbox-entorno-evaluacion.md:55`).
- **Convivencia y propósito:**
  - Según la **decisión 2 de la propuesta técnica v3.3** (§1.1), se acepta formalmente que ambas imágenes difieran en el estado actual del desarrollo.
  - El campo `desktop_toolchain_image` es **puramente informativo**: el motor de corrección de Sandbox no lo descarga ni lo utiliza para ejecutar jobs.
  - En la semilla inicial y en los perfiles vigentes permanece en `null` (registrando la explicación en la columna `desktop_alignment_note`), hasta que el equipo de G05 publique y certifique los digests definitivos de su toolchain local.
  - Cita contractual: `propuesta-sandbox-entorno-evaluacion.md:55` (*"CON-402 (Alineación de imágenes) y RUN-011 (Alineación de imágenes en el runner local): Las imágenes locales deberían ser las mismas con las que corrige el Sandbox"*).

### 2.7 Destinos de ejecución (administración) (HU-10.1)

La API de destinos de ejecución permite a los administradores del Sandbox registrar, editar, consultar, promover como destino por defecto y dar de baja los pipelines remotos donde se despachan las correcciones (`pipeline_target`, HU-10.1-T2), sin exponer ni persistir credenciales en texto plano (HU-10.1-T3).

#### Contexto y autorización

- **Ruta base:** `${app.api.private-path}/admin/pipeline-targets` (resuelve a `/api/sandbox/admin/pipeline-targets`).
- **Control de acceso:** Todas las rutas exigen rol administrador (`@PreAuthorize(RoleExpressions.REQUIRES_ADMIN)`). El nombre del rol no está fijo en el código: se lee de la propiedad `app.security.roles.admin` (por defecto `ADMIN`, decisión 12, HU-8.1-T3) a partir del encabezado `X-User-Roles` inyectado por el API Gateway.
- **Rechazos de seguridad:**
  - Sin encabezados de identidad: `401 UNAUTHENTICATED`.
  - Con identidad válida pero sin rol administrador (`PROFESSOR`, `STUDENT` o un principal de servicio `MS` con `sandbox.executions.use`): `403 FORBIDDEN`.

#### Rutas de administración

| Método | Ruta | Descripción | Respuestas |
|---|---|---|---|
| `GET` | `/api/sandbox/admin/pipeline-targets` | Lista todos los destinos registrados (activos e inactivos) ordenados por `id` ascendente (`{"items": [...]}`). | `200`, `401`, `403` |
| `GET` | `/api/sandbox/admin/pipeline-targets/{id}` | Obtiene el detalle de un destino por su `id`. | `200`, `401`, `403`, `404 SANDBOX_PIPELINE_TARGET_NOT_FOUND` |
| `POST` | `/api/sandbox/admin/pipeline-targets` | Crea un nuevo destino. Siempre nace con `is_default: false`. Devuelve `201 Created` con header `Location: /api/sandbox/admin/pipeline-targets/{id}`. | `201`, `400 VALIDATION_ERROR`/`BAD_REQUEST`, `401`, `403`, `409 SANDBOX_PIPELINE_TARGET_NAME_TAKEN`, `422 SANDBOX_PIPELINE_TARGET_INVALID` / `SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED` |
| `PUT` | `/api/sandbox/admin/pipeline-targets/{id}` | Actualiza un destino existente. No admite cambiar `kind` ni `is_default`. | `200`, `400 VALIDATION_ERROR`/`BAD_REQUEST`, `401`, `403`, `404 SANDBOX_PIPELINE_TARGET_NOT_FOUND`, `409 SANDBOX_PIPELINE_TARGET_NAME_TAKEN` / `SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED`, `422 SANDBOX_PIPELINE_TARGET_INVALID` |
| `POST` | `/api/sandbox/admin/pipeline-targets/{id}/default` | Promueve un destino activo a ser el único destino por defecto (`is_default: true`), desmarcando el anterior en la misma transacción. Idempotente si ya era el por defecto. | `200`, `401`, `403`, `404 SANDBOX_PIPELINE_TARGET_NOT_FOUND`, `409 SANDBOX_PIPELINE_TARGET_CONFLICT`, `422 SANDBOX_PIPELINE_TARGET_INVALID` |
| `DELETE` | `/api/sandbox/admin/pipeline-targets/{id}` | Elimina físicamente un destino que no sea el actual por defecto ni esté referenciado. | `204`, `401`, `403`, `404 SANDBOX_PIPELINE_TARGET_NOT_FOUND`, `409 SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED` / `SANDBOX_PIPELINE_TARGET_IN_USE` |

*Nota sobre OpenAPI:* El paquete `grading.adapter.controller.target` está registrado en `springdoc.packages-to-scan` (`application.properties`, sin incluir `GradingAgentController` del paquete padre `grading.adapter.controller`); el contrato se refleja tanto en `docs/api_doc/swagger.json` como en [`06-api.openapi.yaml`](./06-api.openapi.yaml).

#### Cuerpos de ejemplo (`snake_case` con `@JsonProperty` explícito)

**Alta (`POST /api/sandbox/admin/pipeline-targets` — `PipelineTargetCreateRequest`):**

```json
{
  "name": "GitHub Actions (organización)",
  "kind": "GITHUB_ACTIONS",
  "repo": "2026-P4-BE/tpi-grading-pipeline",
  "workflow": "grade.yml",
  "ref": "main",
  "base_url": null,
  "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
  "oidc_repository_id": "123456789",
  "oidc_repository_owner_id": "987654321",
  "active": true
}
```

**Alta de un destino JENKINS (HU-5.6-T14):** `kind: "JENKINS"`, `base_url` = URL https del controlador (http solo con
`app.jenkins.allow-insecure-http`), `workflow` = nombre completo del job (`a/b`, hasta 60 caracteres), `ref` fijo `-`,
`repo` opcional (solo admite el valor `jenkins/jenkins`) y `credential_ref` obligatorio (`env:JENKINS_...`) cuyo secreto
es `<usuario>:<api-token>`. El host de `base_url` debe estar en `app.jenkins.allowed-hosts` (por defecto, el host de
`app.jenkins.base-url`). Los errores llegan como `422 SANDBOX_PIPELINE_TARGET_INVALID` con `params.errors[]`
(`JENKINS_URL_INVALID`, `JENKINS_HOST_NOT_ALLOWED`, `JENKINS_JOB_INVALID`, `CREDENTIAL_REF_REQUIRED`,
`JENKINS_REPO_NOT_ALLOWED`).

**Formato del `repo` de un destino:** el alta y la edición validan el `repo` con el patrón canónico de la plataforma
(`^(?!\.\.?/)[A-Za-z0-9._-]+/(?!\.\.?$)[A-Za-z0-9._-]+$`), el mismo que usan `source.repo`, `tests.repo` y `tests_repo`:
un `owner/repo` sin segmentos `.` ni `..`. Un `repo` con esos segmentos se rechaza con `400 VALIDATION_ERROR` y
`errors[].field = "repo"`. Es la única fuente del formato `owner/repo` del Sandbox (#492).

**Edición (`PUT /api/sandbox/admin/pipeline-targets/{id}` — `PipelineTargetUpdateRequest`):**
Lleva los mismos campos que el alta **salvo `kind`** (inmutable una vez creado el destino), y `active` es obligatorio (`true` o `false`). Cualquier propiedad desconocida (por ejemplo `kind`, `token` o claves en camelCase) se rechaza con `400 BAD_REQUEST` gracias a `spring.jackson.deserialization.fail-on-unknown-properties=true`.

**Respuesta individual (`200 OK` / `201 Created` — `PipelineTargetResponse`):**

```json
{
  "id": 2,
  "name": "GitHub Actions (organización)",
  "kind": "GITHUB_ACTIONS",
  "repo": "2026-P4-BE/tpi-grading-pipeline",
  "workflow": "grade.yml",
  "ref": "main",
  "base_url": null,
  "credential_ref": "env:GITHUB_ACTIONS_ORG_TOKEN",
  "credential_configured": true,
  "oidc_repository_id": "123456789",
  "oidc_repository_owner_id": "987654321",
  "active": true,
  "is_default": false,
  "created_at": "2026-10-17T14:00:00Z",
  "updated_at": "2026-10-17T14:00:00Z"
}
```

**Respuesta de listado (`GET /api/sandbox/admin/pipeline-targets` — `PipelineTargetListResponse`):**

```json
{
  "items": [
    {
      "id": 1,
      "name": "GitHub Actions (default)",
      "kind": "GITHUB_ACTIONS",
      "repo": "usuario-demo/tpi-grading-pipeline",
      "workflow": "grade.yml",
      "ref": "main",
      "base_url": null,
      "credential_ref": "env:GITHUB_ACTIONS_TOKEN",
      "credential_configured": true,
      "oidc_repository_id": null,
      "oidc_repository_owner_id": null,
      "active": true,
      "is_default": true,
      "created_at": "2026-10-17T12:00:00Z",
      "updated_at": "2026-10-17T12:00:00Z"
    }
  ]
}
```

#### Esquema de `credential_ref` y resolución de credenciales (HU-10.1-T3)

- **Referencia simbólica (`env:<NOMBRE>`):** La base de datos y la API nunca reciben, almacenan ni devuelven secretos en claro. El campo `credential_ref` acepta únicamente referencias a variables de entorno con el patrón `^env:[A-Z][A-Z0-9_]{2,63}$` (por ejemplo, `env:GITHUB_ACTIONS_TOKEN`). Si un cliente envía un token literal (como `ghp_...`), falla la validación de formato (`400 VALIDATION_ERROR`) con un mensaje fijo que **no repite el valor recibido**.
- **Lista blanca de prefijos (`app.pipeline-targets.allowed-credential-prefixes`):** Además del formato, tanto la validación de negocio en el alta/edición como el resolvedor en tiempo de despacho (`EnvironmentCredentialResolver`) exigen que el nombre de la variable comience con uno de los prefijos permitidos por configuración (por defecto: `GITHUB_ACTIONS_`, `JENKINS_`, `PIPELINE_TARGET_`). Esto impide referenciar variables sensibles ajenas a los pipelines (como `SPRING_DATASOURCE_PASSWORD`), aun si alguien insertara una fila manualmente por SQL.
- **Variable de la semilla inicial:** La migración `V25__create_pipeline_target.sql` siembra el destino por defecto inicial con `credential_ref = 'env:GITHUB_ACTIONS_TOKEN'`, que referencia la variable de entorno `GITHUB_ACTIONS_TOKEN` del contenedor.
- **Efecto de `credential_configured`:** En cada respuesta administrativa, `credential_configured` (`boolean`) se calcula invocando `CredentialResolver.isConfigured(credentialRef)` (que nunca lanza excepción): vale `true` si y solo si la referencia cumple el formato, tiene un prefijo permitido y la variable de entorno existe en el `Environment` del proceso con un valor no vacío. El valor secreto solo se resuelve en memoria al momento de despachar (`CredentialResolver.resolve(credentialRef)`, integrado con el grader en HU-10.2-T2) y jamás se guarda en campos, excepciones, `toString()` ni logs.

#### Tipos de destino (`kind`) y códigos de error

El esquema de base de datos (`chk_pipeline_target_kind`) admite `GITHUB_ACTIONS` y `JENKINS`, y el motor de despacho soporta ambos: cada destino se despacha con el adaptador de su `kind` (`PipelineRouter`, HU-10.2-T2). Un `kind` fuera de ese conjunto (por ejemplo `LOCAL_DOCKER` o cualquier valor desconocido) se rechaza en el alta con `422 SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED` (`PipelineTargetAdminService.SUPPORTED_KINDS`, HU-10.1-T2).

| Código | Status | Cuándo | `params` |
|---|---|---|---|
| `SANDBOX_PIPELINE_TARGET_NOT_FOUND` | `404` | El `id` indicado no existe en `pipeline_target` | `targetId` |
| `SANDBOX_PIPELINE_TARGET_NAME_TAKEN` | `409` | Ya existe otro destino con el mismo `name` (sin distinguir mayúsculas/minúsculas, `uq_pipeline_target_name`) | — |
| `SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED` | `409` | Se intenta desactivar (`PUT` con `active: false`) o eliminar (`DELETE`) el destino que tiene `is_default = true` | `targetId` |
| `SANDBOX_PIPELINE_TARGET_IN_USE` | `409` | Se intenta eliminar (`DELETE`) un destino referenciado por claves foráneas (`grading_job.pipeline_target_id` de HU-10.2-T1 o `challenge_target_assignment` de HU-10.3-T1) | `targetId` |
| `SANDBOX_PIPELINE_TARGET_CONFLICT` | `409` | Carrera concurrente al conmutar el destino por defecto (`uq_pipeline_target_default`) | — |
| `SANDBOX_PIPELINE_TARGET_INVALID` | `422` | Regla de negocio incumplida: en `GITHUB_ACTIONS`, `workflow` no termina en `.yml`/`.yaml`, `base_url` no es `null`, `ref` comienza con `refs/`, `credential_ref` no empieza con un prefijo permitido en `app.pipeline-targets.allowed-credential-prefixes`, el `repo` está ausente en un destino que no sea `JENKINS` (el error lo nombra en `errors[].field` como `repo`), o se intenta marcar como `default` un destino con `active = false` | — |
| `SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED` | `422` | El `kind` recibido (`JENKINS`, `LOCAL_DOCKER`, etc.) no pertenece al conjunto soportado actualmente (`{GITHUB_ACTIONS}`) | `kind` |

#### Auditoría y procedimiento operativo de cambio de destino (decisión 11)

- **Auditoría:** No se registran cuerpos de request en los logs. Cada mutación exitosa emite una única línea `INFO`:
  `pipeline_target created|updated|default_changed|deleted id=<id> by=<user>`
  donde `<user>` es `Authentication.getName()` (`X-User-Id`), mismo valor que se persiste en `updated_by`.
- **Restricción de edición con jobs en curso y migración de repositorio:** Editar `repo`, `workflow` o `ref` de un destino que tiene jobs de corrección en curso es rechazado por el Sandbox (guardia implementada en HU-10.2-T3). Por ello, la forma recomendada para migrar de repositorio (por ejemplo, del repo de contingencia al repo definitivo de la organización) o rotar configuración sin afectar corridas activas es el **procedimiento manual de tres pasos (decisión 11)**:
  1. **Crear un destino nuevo:** Configurar la variable de entorno del token en el despliegue y dar de alta el nuevo destino con `POST /api/sandbox/admin/pipeline-targets` (`active: true`; nace con `is_default: false`), verificando en la respuesta que `credential_configured` sea `true`.
  2. **Probar el destino nuevo:** Verificar su configuración antes de conmutar el tráfico general.
  3. **Marcarlo por defecto:** Invocar `POST /api/sandbox/admin/pipeline-targets/{id}/default`. En una única transacción, el Sandbox desmarca el destino anterior y marca el nuevo como `is_default = true`. Una vez que el destino anterior ya no sea el por defecto y no tenga jobs en vuelo, puede desactivarse (`PUT` con `active: false`) o borrarse si no tiene referencias históricas (`DELETE /{id}`).

### 2.8 Destino de corrección del desafío (docente) (HU-10.3)

Permite a los docentes (y administradores) consultar y configurar el destino de pipeline de CI/CD (`pipeline_target`, por ejemplo GitHub Actions o Jenkins) donde se ejecutarán las correcciones de un desafío específico determinado por la tupla `(tests_repo, tests_path)`.

#### Contexto y autorización

- **Ruta base:** `${app.api.private-path}/grading/targets/assignment` (resuelve a `/api/sandbox/grading/targets/assignment`).
- **Control de acceso:** Ambas operaciones (`GET` y `PUT`) exigen rol docente o administrador mediante `@PreAuthorize(RoleExpressions.REQUIRES_TEACHER_OR_ADMIN)`. La autorización evalúa el encabezado `X-User-Roles` inyectado por el API Gateway contra las propiedades configuradas:
  - `app.security.roles.teacher` (por defecto `PROFESSOR`).
  - `app.security.roles.admin` (por defecto `ADMIN`).
- **Rechazos de seguridad:**
  - Peticiones sin encabezados de autenticación: `401 UNAUTHENTICATED`.
  - Peticiones con identidad pero sin rol docente ni administrador (por ejemplo alumnos con `STUDENT`): `403 FORBIDDEN`.
- **Alcance de autorización en el Sandbox:** El Sandbox **no** valida que el docente que realiza la consulta o asignación sea dueño o creador del desafío ni del repositorio de pruebas: solo comprueba que posea rol docente o administrador.
- **Acceso desde Desafíos Prácticos (G05):** G05 puede invocar el endpoint `GET` (con identidad autorizada) para consultar la asignación vigente y los destinos disponibles al presentar la interfaz de configuración del desafío.

#### Consulta de asignación (`GET`)

La consulta recupera el estado de asignación actual para la tupla de pruebas:

`GET /api/sandbox/grading/targets/assignment?tests_repo=utn-tpi/tests&tests_path=tp1/grading.yml`

**Parámetros de consulta (`query`):**
- `tests_repo`: repositorio de tests en formato `owner/repo` (hasta 200 caracteres, expresión regular `^(?!\.\.?/)[A-Za-z0-9._-]+/(?!\.\.?$)[A-Za-z0-9._-]+$`, sin segmentos `.` ni `..`). Obligatorio. No distingue mayúsculas: se normaliza a minúsculas y la respuesta lo devuelve así (#552).
- `tests_path`: ruta relativa al archivo `grading.yml` en el repositorio de tests (hasta 256 caracteres, sin `..`, sin `.` como segmento y sin barra inicial). Obligatorio.

**Ejemplo de respuesta (`200 OK`, `TargetAssignmentResponse`):**

```json
{
  "tests_repo": "utn-tpi/tests",
  "tests_path": "tp1/grading.yml",
  "available_targets": [
    {
      "id": 1,
      "name": "Default GitHub Actions",
      "kind": "GITHUB_ACTIONS",
      "is_default": true,
      "active": true
    },
    {
      "id": 2,
      "name": "UTN Jenkins Cluster",
      "kind": "JENKINS",
      "is_default": false,
      "active": true
    }
  ],
  "assigned_target_id": 2,
  "effective_target_id": 2,
  "locked": false,
  "lock_reason": null
}
```

**Significado de los campos:**
- `tests_repo`, `tests_path`: tupla de pruebas consultada.
- `available_targets[]`: lista de destinos disponibles ordenados por `id` ascendente. Oculta deliberadamente los datos sensibles de infraestructura (`repo`, `workflow`, `base_url`, `credential_ref`). Si un desafío tenía un destino asignado que luego fue desactivado administrativamente, dicho destino se incluye en la lista con `active: false` para que la interfaz pueda mostrar la inconsistencia al docente.
- `assigned_target_id`: identificador del destino asignado explícitamente en la tabla `challenge_target_assignment`. Si no hay asignación explícita, su valor es `null`.
- `effective_target_id`: identificador del destino efectivo con el que se despachará la corrección. Si hay asignación explícita, coincide con `assigned_target_id`; si no la hay, adopta el identificador del destino por defecto (`is_default = true`).
- `locked`: booleano que indica si la asignación está bloqueada para modificaciones.
- `lock_reason`: motivo del bloqueo. Toma el valor `"EXISTING_REAL_SUBMISSIONS"` cuando `locked = true`, y `null` cuando permanece desbloqueado.

#### Asignación, cambio y desasignación (`PUT`)

Permite al docente fijar el destino de ejecución de un desafío, cambiarlo o removerlo para retornar al destino por defecto.

**Cuerpo del request (`TargetAssignmentRequest`):**

```json
{
  "tests_repo": "utn-tpi/tests",
  "tests_path": "tp1/grading.yml",
  "target_id": 2
}
```

- `tests_repo`: repositorio de tests (obligatorio, hasta 200 caracteres). No distingue mayúsculas: se guarda en minúsculas (#552).
- `tests_path`: ruta relativa de las pruebas (obligatorio, hasta 256 caracteres).
- `target_id`: identificador del destino a asignar (`Long`), o `null` para quitar la asignación. También admite el alias `pipeline_target_id`.
- *Claves desconocidas:* cualquier clave no declarada en el cuerpo es rechazada con `400 BAD_REQUEST` / `VALIDATION_ERROR` (`additionalProperties: false`).

**Remover asignación explícita (`target_id: null`):**
Al enviar `"target_id": null`, el servicio elimina la fila correspondiente en `challenge_target_assignment`, de modo que el desafío revierte inmediatamente al destino predeterminado (`effective_target_id` adopta el ID por defecto).

```json
{
  "tests_repo": "utn-tpi/tests",
  "tests_path": "tp1/grading.yml",
  "target_id": null
}
```

#### Regla de bloqueo e idempotencia

1. **Bloqueo por entregas reales (HU-9.2-T1):**
   - Una vez que un desafío registra al menos un job de corrección real (`is_dry_run = false` en `grading_job`), la asignación del destino queda estrictamente bloqueada (`locked: true`).
   - Las ejecuciones de prueba docente (*dry-run*, `is_dry_run = true`, HU-9.2-T1) **no** bloquean la asignación; únicamente las entregas de alumnos (`is_dry_run = false`) activan el bloqueo.
   - El chequeo de existencia utiliza el índice compuesto `idx_grading_job_challenge ON grading_job (tests_repo, tests_path, is_dry_run, created_at)` para evitar table scans.
2. **Rechazo por bloqueo (`409 SANDBOX_TARGET_ASSIGNMENT_LOCKED`):**
   - Si la asignación está bloqueada y el request intenta modificar o remover el destino hacia un valor distinto al actual, se rechaza inmediatamente con `409 Conflict`.
   - La comprobación de bloqueo tiene precedencia sobre la validación del destino (si el request está bloqueado y envía un destino inválido, responde 409 y no 422).
3. **Idempotencia bajo bloqueo:**
   - Si la asignación está bloqueada pero el request `PUT` envía exactamente el mismo `target_id` que ya se encuentra asignado (o `null` si no había asignación), se considera una repetición idempotente segura y responde `200 OK` con el estado actual, sin alterar la base de datos ni emitir error.

#### Códigos de error específicos

| Código | Status | Cuándo | Detalle |
|---|---|---|---|
| `SANDBOX_TARGET_ASSIGNMENT_LOCKED` | `409` | El desafío ya cuenta con entregas reales (`is_dry_run = false`) y se intentó cambiar o quitar el destino asignado. | RFC 9457 `application/problem+json` (`type: https://tpi.utn.frc/errors/pipeline-target-assignment-locked`). |
| `SANDBOX_TARGET_NOT_ASSIGNABLE` | `422` | El `target_id` solicitado no existe en `pipeline_target` o se encuentra inactivo (`active: false`). | RFC 9457 `application/problem+json` (`type: https://tpi.utn.frc/errors/pipeline-target-not-assignable`). |
| `SANDBOX_PIPELINE_TARGET_UNAVAILABLE` | `503` | El desafío no tiene destino asignado y la plataforma no cuenta con un target por defecto activo. | RFC 9457 `application/problem+json` (`type: https://tpi.utn.frc/errors/pipeline-target-unavailable`). |

#### Efecto en el despacho del coordinador

1. **Resolución dinámica al despachar:**
   - La asignación de destino no se congela en el momento de crear la entrega, sino que se resuelve dinámicamente cuando el paso del coordinador (`PendingJobStep.dispatch`) procesa el job en `PENDING` consultando `PipelineTargetResolver.resolve(testsRepo, testsPath)`.
2. **Inmutabilidad de jobs ya despachados:**
   - La asignación o reasignación de un destino aplica a los futuros despachos; no altera ni mueve jobs que ya fueron despachados a un runner (`DISPATCHED`, `RUNNING` o estados terminales).
3. **Destino inactivo estaciona el job en `PENDING` (issue #545):**
   - Si un desafío tiene asignado un destino que posteriormente es desactivado por un administrador (o si el destino por defecto configurado no está activo), `PipelineTargetResolver` lanza `NoPipelineTargetAvailableException`.
   - `PendingJobStep` captura esta excepción, **estaciona** el job (`next_retry_at = ahora + app.grading.no-target.backoff-ms`, 60 s por defecto) sin sumar un intento y registra un `WARN` (`Job <id> parked ...: no pipeline target available`). El job sigue `PENDING` pero el reclamo del coordinador no lo lista hasta que vence la espera, así que no bloquea a los jobs de otros desafíos.
   - Esto da al operador o al docente una ventana para reactivar el destino o actualizar la asignación sin perder el trabajo del alumno, y el job no se redirige silenciosamente al destino por defecto.
   - **Antigüedad máxima:** si el job lleva más de `app.grading.no-target.max-age-ms` (1 h por defecto) desde su creación sin destino, el paso lo termina en `INFRA_FAILED` (nunca nota cero), cierra la ejecución como falla de la plataforma (`INTERNAL_ERROR`) y libera el cupo del alumno y la cola global. El motivo queda en un `WARN` (`Job <id> INFRA_FAILED ...: no pipeline target available for PT1H`).

### 2.9 Prueba con la solución modelo (dry-run) (HU-9.2)

Antes de publicar la corrección de un desafío, el docente prueba su `grading.yml` borrador contra la
solución modelo para confirmar que da 100/100. El borrador todavía no tiene commit, así que viaja en el
cuerpo del request; los tests privados se descargan de `tests.repo@tests.sha` bajo `tests.path` y el
código que se corrige es la solución modelo (`source`). Como una entrega, es asincrónico: `202` y
consulta periódica.

**Por qué es otro endpoint.** Un dry-run no es una entrega: no tiene alumno, curso, intento ni perfil
(el perfil sale del borrador). Si entrara por `POST /executions` dejaría una fila en `executions`,
contaría para el tope del alumno y la profundidad de cola y, al cerrarse, escribiría
`ExecutionCompleted` en el outbox: G05 lo registraría como una nota. Con un endpoint propio ninguno de
esos caminos existe.

#### Autorización

- Las dos rutas exigen rol docente (`@PreAuthorize(RoleExpressions.REQUIRES_TEACHER)`): el rol de
  `X-User-Roles` tiene que estar en `app.security.roles.teacher` (por defecto `PROFESSOR`). El nombre
  sale de la configuración, no del código (§8.0, HU-8.1-T3).
- Ser administrador no alcanza: a diferencia de §2.8, un `ADMIN` que no figure en la lista docente
  recibe `403`.
- Sin identidad: `401 UNAUTHENTICATED`. Un alumno o un servicio (`MS`, identidad M2M de G05):
  `403 FORBIDDEN`. Probar un borrador es una acción del docente, no de otro servicio.
- El `X-User-Id` del docente se guarda en `grading_job.requested_by` para auditoría (hasta 100
  caracteres; si es más largo, `400 VALIDATION_ERROR` con `params.field = requested_by`).

#### `POST /api/sandbox/executions/dry-run`

```json
{
  "grading_config": "schemaVersion: 1\nprofile: java21-junit\nsuites:\n  - id: basicos\n    name: \"Casos basicos\"\n    points: 100\n    select: { classes: [\"ej4.BasicTest\"] }\n    scoring: proportional\n",
  "source": { "repo": "docente/solucion", "sha": "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132" },
  "tests": { "repo": "docente/tests", "sha": "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132", "path": "challenges/ej1" }
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `grading_config` | Sí | No vacío, hasta 262.144 caracteres y hasta 256 KiB en UTF-8 (el mismo tope que el despacho). Tiene que pasar la misma validación que el coordinador aplica al despachar (HU-8.3-T2), incluida la suma de puntos igual a 100 |
| `source`, `tests` | Sí | Mismo formato que en `POST /executions` (§3) |

`student_id`, `course_id`, `attempt_id`, `profile_id` y las claves camelCase son claves desconocidas:
`400 BAD_REQUEST`. No hay `Idempotency-Key`: cada `POST` crea un dry-run nuevo, aunque repita el
`source.sha` (el índice único del par solo aplica a los jobs reales, §7).

El servicio valida en este orden, dentro de una transacción. Cualquier rechazo deja la base como estaba:
no crea ningún job.

| Orden | Validación | Código |
|---|---|---|
| 1 | Cuerpo legible, sin claves desconocidas, con cada campo en su formato | `400 BAD_REQUEST` o `400 VALIDATION_ERROR` |
| 2 | `X-User-Id` de hasta 100 caracteres | `400 VALIDATION_ERROR` (`field: requested_by`) |
| 3 | `grading_config` de hasta 262.144 bytes en UTF-8 | `400 VALIDATION_ERROR` (`field: grading_config`, `max_bytes`) |
| 4 | El perfil del borrador está en el catálogo | `422 SANDBOX_UNSUPPORTED_LANGUAGE` (`field`) |
| 5 | El borrador pasa la validación del despacho; `detail` es la primera violación | `422 SANDBOX_INVALID_GRADING_CONFIG` (`field`, `suite_id`) |
| 6 | Límites por desafío: tope horario o ejecución en curso (§2.9, HU-9.4) | `429 SANDBOX_DRY_RUN_RATE_LIMITED` o `429 SANDBOX_DRY_RUN_IN_PROGRESS` (header `Retry-After`) |

Respuesta (`202`):

```json
{"dry_run_id":"0258d373-15e1-46a5-b3a2-62d766bdd3f0","status":"QUEUED","config_sha256":"9d5b182a30a394aaaf75dcd0a31165a06235ada274e9eeadeaf4b538bc9ec874"}
```

`config_sha256` es el SHA-256, en hexadecimal minúscula, de los bytes UTF-8 de `grading_config` tal
como llegó. El formulario lo compara con el del borrador que tiene en pantalla: si el docente editó
después de probar, el resultado ya no corresponde a ese borrador y no sirve para publicar (HU-9.3).

Rechazo del borrador (`422`):

```json
{"detail":"campo 'suites' es obligatorio y debe contener al menos una suite","instance":"/api/sandbox/executions/dry-run","status":422,"title":"SANDBOX_INVALID_GRADING_CONFIG","type":"https://tpi.utn.frc/errors/sandbox-invalid-grading-config","code":"SANDBOX_INVALID_GRADING_CONFIG","params":{"field":"suites"},"errors":[],"timestamp":"2026-10-17T20:50:03Z"}
```

#### Límites de tasa por desafío y respuesta 429 (HU-9.4)

Para proteger los minutos de ejecución y evitar la saturación de los destinos de ejecución (runners locales, Jenkins o GitHub Actions) sin ocultar el motivo ni forzar reintentos a ciegas, el Sandbox implementa una política de admisión específica para dry-runs (`DryRunLimitPolicy`, HU-9.4-T1):

* **Clave de agrupación y normalización:** La tupla canónica `(tests_repo, tests_path)` identifica unívocamente al desafío. Como GitHub no distingue mayúsculas en el identificador `owner/repo`, el repositorio se normaliza a minúsculas (`Locale.ROOT`) en todos los puntos de entrada (#552): `GradingInputs` (que cubre el alta de ejecuciones y de dry-runs), `ChallengeRef`, el servicio de asignación, el resolutor de destino, las estadísticas y sus adaptadores SQL; la migración V39 llevó las filas existentes de `grading_job` y `challenge_target_assignment` a esa forma. Esto asegura que variantes con distinta capitalización (p. ej. `Owner/Repo` y `owner/repo`) resuelvan a la misma clave canónica `owner/repo:tests_path`, compartan el mismo bloqueo transaccional concurrente (`acquireChallengeLock`) y computen sus límites de forma unificada.
* **Aislamiento por desafío:** El límite se calcula y aplica a nivel del desafío, **no es una cuota por alumno ni por docente**. Múltiples docentes probando el mismo desafío comparten la misma cuota; un docente probando dos desafíos distintos cuenta con presupuestos independientes y nunca queda bloqueado globalmente.
* **Discriminación estricta por dry-run:** La política solo contabiliza ejecuciones donde `is_dry_run = true`. Las entregas reales de alumnos (`is_dry_run = false`) **no consumen** este cupo ni reducen la capacidad de prueba del docente.
* **Consulta eficiente con índice y casing unificado:** El cálculo utiliza el índice compuesto `idx_grading_job_challenge ON grading_job (tests_repo, tests_path, is_dry_run, created_at)` y compara con igualdad simple (`tests_repo = :testsRepo`) porque `tests_repo` ya se guarda en minúsculas; así las variantes de capitalización comparten presupuesto y el índice sirve el filtro (un test de `EXPLAIN` fija que la condición de índice incluye `tests_repo`).
* **Coordinación concurrente:** Antes de evaluar los límites e insertar un nuevo job, el servicio adquiere un bloqueo pesimista/transaccional sobre la clave canónica normalizada del desafío (`ChallengeDryRunStorage.acquireChallengeLock`). Esto impide que dos peticiones `POST` simultáneas (incluso enviadas con distinta capitalización) compitan en carrera y superen el límite.

##### Parámetros de configuración

Los límites son modificables en tiempo de ejecución sin necesidad de redesplegar mediante `DryRunLimitProperties` (`app.grading.dry-run`):

| Propiedad Spring | Variable de Entorno | Valor por defecto | Descripción |
|---|---|---|---|
| `app.grading.dry-run.max-per-window` | `APP_GRADING_DRY_RUN_MAX_PER_WINDOW` | `10` | Cantidad máxima de dry-runs completados permitidos dentro de la ventana deslizante. |
| `app.grading.dry-run.window` | `APP_GRADING_DRY_RUN_WINDOW` | `PT1H` (1 hora) | Duración de la ventana deslizante temporal (`Duration`). |
| `app.grading.dry-run.max-in-flight` | `APP_GRADING_DRY_RUN_MAX_IN_FLIGHT` | `1` | Máxima cantidad de dry-runs simultáneos en curso (`PENDING`, `DISPATCHED`, `RUNNING`). |
| `app.grading.dry-run.in-flight-retry-after` | `APP_GRADING_DRY_RUN_IN_FLIGHT_RETRY_AFTER` | `PT30S` (30 seg) | Retraso sugerido de reintento ante un dry-run en vuelo. |

##### Contrato HTTP de rechazo (`429 Too Many Requests`) y `Retry-After`

Cuando un pedido de dry-run excede los límites configurados, el Sandbox responde `429 Too Many Requests` (RFC 9457 `application/problem+json` vía `ProblemFactory` y `DryRunExceptionHandler`, HU-9.4-T2):

1. **Cabecera `Retry-After`:**
   * Contiene un número entero positivo indicando los segundos mínimos que el cliente debe esperar antes de reintentar.
   * Se calcula de forma determinista mediante `Clock` con redondeo hacia arriba:
     $$\text{retryAfterSeconds} = \max\left(1, \left\lceil \frac{\text{waitMillis}}{1000} \right\rceil\right)$$
   * Garantiza que el cliente nunca reintente antes de que expire la ventana o concluya la ejecución en curso.
2. **Códigos de error cerrados (`ErrorCode`):**
   * `SANDBOX_DRY_RUN_RATE_LIMITED`: se superó el tope de ejecuciones por ventana configurada (10 ejecuciones por hora por defecto). El tiempo restante se calcula hasta la expiración del job más antiguo dentro de la ventana.
   * `SANDBOX_DRY_RUN_IN_PROGRESS`: ya existe una ejecución en vuelo. Sugiere reintentar tras `in-flight-retry-after` (30 segundos).
3. **Atributo `params.retryAfterSeconds`:**
   * En consonancia con el contrato de la plataforma (Issue #287), además del header HTTP `Retry-After`, el cuerpo JSON incluye `params.retryAfterSeconds`.
4. **Seguridad y Anti-Leak de información:**
   * El cuerpo de la respuesta de error **nunca** expone nombres o rutas de repositorios, IDs internos de jobs en base de datos, conteos acumulados de ejecuciones ni información perteneciente a otros docentes o desafíos.

Rechazo por ventana (`429 SANDBOX_DRY_RUN_RATE_LIMITED`):

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Retry-After: 3600

{
  "type": "https://tpi.utn.frc/errors/sandbox-dry-run-rate-limited",
  "title": "SANDBOX_DRY_RUN_RATE_LIMITED",
  "status": 429,
  "detail": "Hourly dry-run limit reached; try again later.",
  "instance": "/api/sandbox/executions/dry-run",
  "code": "SANDBOX_DRY_RUN_RATE_LIMITED",
  "params": {
    "retryAfterSeconds": 3600
  },
  "errors": [],
  "timestamp": "2026-10-17T19:00:00Z"
}
```

Rechazo por borrador demasiado grande (`400 VALIDATION_ERROR`, #407):
Tanto `POST /executions/dry-run` como `POST /grading/config/validate` rechazan con `400 VALIDATION_ERROR`
cuando el borrador supera los 256 KiB (262.144 bytes en UTF-8). Incluye `params: {"field": "grading_config", "max_bytes": 262144}`
y una violación en `errors[]` con `code: "VALIDATION_TOO_LONG"`:

```json
{"detail":"grading_config takes 262145 bytes in UTF-8 and the maximum is 262144","instance":"/api/sandbox/executions/dry-run","status":400,"title":"VALIDATION_ERROR","type":"https://tpi.utn.frc/errors/validation-error","code":"VALIDATION_ERROR","params":{"field":"grading_config","max_bytes":262144},"errors":[{"field":"grading_config","code":"VALIDATION_TOO_LONG","params":{"max":262144,"max_bytes":262144}}],"timestamp":"2026-10-17T19:00:00Z"}
```

Rechazo por dry-run en progreso (`429 SANDBOX_DRY_RUN_IN_PROGRESS`):

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Retry-After: 30

{
  "type": "https://tpi.utn.frc/errors/sandbox-dry-run-in-progress",
  "title": "SANDBOX_DRY_RUN_IN_PROGRESS",
  "status": 429,
  "detail": "A dry-run is already in progress; try again later.",
  "instance": "/api/sandbox/executions/dry-run",
  "code": "SANDBOX_DRY_RUN_IN_PROGRESS",
  "params": {
    "retryAfterSeconds": 30
  },
  "errors": [],
  "timestamp": "2026-10-17T19:00:00Z"
}
```

#### `GET /api/sandbox/executions/dry-run/{dry_run_id}`

El estado se traduce con la misma tabla que el `GET` de una ejecución (`PublicExecutionStatus`, §2.2):

| Estado del job | Status del agente | `status` | Qué trae además |
|---|---|---|---|
| `PENDING`, `DISPATCHED` | — | `QUEUED` | — |
| `RUNNING` | — | `RUNNING` | — |
| `INFRA_FAILED`, `TIMED_OUT` | — | `INTERNAL_ERROR` | `completed_at`, `failure` (si está disponible) |
| `COMPLETED` | `COMPLETED` | `COMPLETED` | `completed_at`, `score`, `compilation`, `suites[]` y `tests[]` |
| `COMPLETED` | `TIMEOUT`, `OOM` | `TIMEOUT`, `MEMORY_LIMIT` | `completed_at` y `score` |
| `COMPLETED` | `INFRA_ERROR`, ausente o desconocido | `INTERNAL_ERROR` | `completed_at`, `failure` (si está disponible) |

`dry_run_id`, `status`, `config_sha256` y `created_at` vienen siempre. Los campos que no aplican se
omiten (no viajan como `null`). Las fechas van en UTC, en segundos enteros.

Resultado aceptado (las fechas las fija el test):

```json
{
  "dry_run_id": "225a0e77-d445-47c0-8ef7-7a616e872e53",
  "status": "COMPLETED",
  "config_sha256": "9d5b182a30a394aaaf75dcd0a31165a06235ada274e9eeadeaf4b538bc9ec874",
  "created_at": "2026-10-17T20:50:03Z",
  "completed_at": "2026-10-16T14:04:02Z",
  "score": { "earned": 70.00, "max": 100.00 },
  "compilation": { "status": "OK" },
  "suites": [
    { "id": "base-tests", "status": "COMPLETED", "score": { "earned": 30.00, "max": 30.00 }, "passed_tests": 2, "total_tests": 2 },
    { "id": "complex-graphs", "status": "COMPLETED", "score": { "earned": 40.00, "max": 40.00 }, "passed_tests": 2, "total_tests": 2 },
    { "id": "stress-suite", "status": "COMPLETED", "score": { "earned": 0.00, "max": 30.00 }, "passed_tests": 0, "total_tests": 3 }
  ],
  "tests": [
    { "suite": "base-tests", "class_name": "ar.edu.utn.dijkstra.BasicDijkstraTest", "method_name": "a", "tags": [], "status": "PASSED" },
    { "suite": "base-tests", "class_name": "ar.edu.utn.dijkstra.BasicDijkstraTest", "method_name": "b", "tags": [], "status": "PASSED" },
    { "suite": "complex-graphs", "class_name": "ar.edu.utn.dijkstra.ComplexGraphTest", "method_name": "a", "tags": [], "status": "PASSED" },
    { "suite": "complex-graphs", "class_name": "ar.edu.utn.dijkstra.ComplexGraphTest", "method_name": "b", "tags": [], "status": "PASSED" },
    { "suite": "stress-suite", "class_name": "ar.edu.utn.dijkstra.StressPerformanceTest", "method_name": "a", "tags": [], "status": "FAILED" },
    { "suite": "stress-suite", "class_name": "ar.edu.utn.dijkstra.StressPerformanceTest", "method_name": "b", "tags": [], "status": "FAILED" },
    { "suite": "stress-suite", "class_name": "ar.edu.utn.dijkstra.StressPerformanceTest", "method_name": "c", "tags": [], "status": "FAILED" }
  ]
}
```

En curso y con falla de la plataforma:

```json
{"dry_run_id":"847f2e80-f20e-4c1b-a38d-672fd0347537","status":"QUEUED","config_sha256":"9d5b182a30a394aaaf75dcd0a31165a06235ada274e9eeadeaf4b538bc9ec874","created_at":"2026-10-17T20:50:03Z"}
{"dry_run_id":"3309f51d-0f71-4df3-9618-382c87a73865","status":"INTERNAL_ERROR","config_sha256":"9d5b182a30a394aaaf75dcd0a31165a06235ada274e9eeadeaf4b538bc9ec874","created_at":"2026-10-17T20:50:03Z","completed_at":"2026-10-16T14:04:02Z","failure":{"code":"invalid_grading_config","cause":"The grading configuration is invalid.","retryable":false}}
```

| Campo | Qué es |
|---|---|
| `score` | Puntaje total que guardó la aceptación del resultado (HU-4.2) |
| `suites[].score`, `passed_tests`, `total_tests` | Puntaje de cada suite. Solo se guarda el total, así que se recalcula con el `grading_config` guardado en el job. Si ese config ya no se puede leer, la suite viaja sin esos tres campos y el docente igual ve la corrida |
| `suites[].status` | `COMPLETED`, `TIMEOUT`, `OOM` o `ERROR`, como en §2.2. Sin `visibility`: el docente ve todo |
| `tests[]`, `compilation` | Igual que en §2.2 |
| `failure` | Solo en `INTERNAL_ERROR` si se determinó la causa. `{ "code": string, "cause": string, "retryable": boolean }`, igual que en `GET /executions/{id}`. Para `invalid_grading_config`, `retryable` es `false` (HU-12.1-T2, HU-12.2-T3) |

Como en §2.2, no viajan `stdout`, `stderr`, la evidencia, el `job_id` ni los mensajes de aserción.

**La regla "100/100".** El Sandbox no aprueba ni rechaza el borrador: informa el puntaje. "Listo para
publicar" es `status: COMPLETED` con `score.earned` igual a `score.max`, y lo decide el formulario
(HU-9.3). `INTERNAL_ERROR` es una falla de la plataforma, nunca un borrador mal hecho ni un cero.

Un id mal formado, desconocido, de una entrega real o perteneciente a otro docente (cuando el
llamador no es administrador) responde lo mismo (`404 SANDBOX_DRY_RUN_NOT_FOUND`), así no se puede usar esta
ruta para averiguar qué ejecuciones existen:

```json
{"detail":"No dry run exists with that identifier.","instance":"/api/sandbox/executions/dry-run/cdd5edc8-d0c8-4d3d-9c7d-628c06116d3f","status":404,"title":"SANDBOX_DRY_RUN_NOT_FOUND","type":"https://tpi.utn.frc/errors/sandbox-dry-run-not-found","code":"SANDBOX_DRY_RUN_NOT_FOUND","params":{"dryRunId":"cdd5edc8-d0c8-4d3d-9c7d-628c06116d3f"},"errors":[],"timestamp":"2026-10-17T20:50:03Z"}
```

#### Garantías

| Garantía | Cómo se cumple |
|---|---|
| Sin fila en `executions` | El dry-run es una fila de `grading_job` con `is_dry_run = true`; `dry_run_id` es su `execution_id`, un UUID que genera el servicio (§7) |
| Sin outbox ni Kafka por ninguno de los 4 cierres | `ExecutionCloserAdapter.closeByJob` devuelve 0 si el job es un dry-run, sin tocar `executions` ni el outbox. Por ahí pasan `acceptResult` y los tres cierres de falla (`PENDING`, `DISPATCHED`, `RUNNING`). Lo prueba `DryRunLeavesNoTraceIntegrationTest` (HU-9.2-T9) |
| No se ve en `GET /executions/{id}` | La lectura del job filtra `is_dry_run = false`: el `dry_run_id` da `404 SANDBOX_EXECUTION_NOT_FOUND` |
| Fuera del tope por alumno y de la profundidad de cola | Los dos cuentan filas de `executions`, y el dry-run no pasa por `SourceAdmissionGuard` |
| No bloquea el destino del desafío | El bloqueo de §2.8 cuenta solo jobs con `is_dry_run = false` |

"Fuera de la cola" se refiere a `SANDBOX_QUEUE_FULL`: el coordinador sí toma el dry-run como a
cualquier job `PENDING`, así que comparte con las entregas los lotes de despacho y la capacidad del CI.
Sus propios límites son de HU-9.4.

#### El coordinador corre el borrador

Al despachar, `PendingJobStep` arma el manifiesto con `draft_config`, **no** con el `grading.yml` que
haya en `tests.path` del repo de tests: ese archivo puede no existir todavía, o ser una versión vieja.
Del repo de tests salen solo los tests.

El coordinador está **apagado por defecto** (`app.grading.coordinator.enabled=false`), y los watchdogs
cuelgan de la misma propiedad. Con el coordinador apagado, un dry-run queda en `QUEUED` para siempre;
el despliegue tiene que encenderlo.

#### Tiempos esperados

- El coordinador despacha cada 5 s (`app.grading.coordinator.fixed-delay-ms=5000`).
- Una corrida en GitHub Actions tardó 59 s con cola y arranque (27 a 44 s las siguientes).
- Si el CI no responde, los watchdogs cierran el job y el dry-run pasa a `INTERNAL_ERROR`:
  - `DISPATCHED` a los 15 min (`app.grading.coordinator.dispatched-timeout-minutes`, issue #564). Con 3 min se
    fallaban corridas que seguían en la cola de GitHub Actions: en `DISPATCHED` no se distingue "en cola" de
    "perdida", así que el tope tiene que cubrir la cola. El costo es que una corrida perdida también tarda
    15 min en redespacharse. Un job de Jenkins pasa a `DISPATCHED` recién cuando salió de su cola, así que
    esa espera no cuenta acá (la gobierna `app.jenkins.max-queue-age`).
  - `RUNNING` a timeout + 120 s (`app.grading.coordinator.running-timeout-margin-seconds`). El timeout es
    el `limits.timeoutSec` del borrador; si no lo tiene, el del perfil; si tampoco, 120 s.
  - Los dos barridos corren cada 60 s, así que el cierre puede llegar hasta un minuto después.
- La historia propone que el formulario consulte cada 3 s y ofrezca "Seguir esperando" a los 5 min (a
  confirmar con el front).

### 2.10 Validación de la configuración de corrección (HU-8.3)

El formulario de configuración del desafío arma el `grading.yml` a partir de las tarjetas y, antes de
publicarlo o de probarlo con la solución modelo (§2.9), le pregunta al Sandbox si el despacho lo
aceptaría. La validación es en seco y sincrónica: responde en el mismo request, sin crear nada.

**Por qué el mismo camino que el despacho.** `ValidateGradingConfig` corre el tope de tamaño,
`GradingYamlParser` y `GradingConfigValidator`, los mismos que aplica `PendingJobStep` al despachar
(HU-8.3-T2). Lo que pasa acá pasa también el despacho, y lo que acá se rechaza el despacho también lo
rechazaría. El éxito lo decide siempre ese camino; el listado de errores (HU-8.3-T3) solo explica un
rechazo.

#### Quién puede llamarla

`@PreAuthorize(RoleExpressions.REQUIRES_TEACHER_OR_SERVICE)` (HU-9.3-T1): rol docente
(`app.security.roles.teacher`, por defecto `PROFESSOR`) **o** un servicio con rol `MS` y el scope
`sandbox.executions.use`. Son el rol y el scope que ya usan `POST /executions` y el diagnóstico del
Gateway; no hay scope nuevo. Los scopes de servicio con prefijo `ROLE_` son descartados por
`IdentityHeaderAuthenticationFilter`, impidiendo que un servicio obtenga acceso docente (issue #299, §8.0).

Cada fila tiene su prueba en `ConfigValidateServiceAccessIntegrationTest`. Todas llevan el id del
principal (`X-Service-Id` o `X-User-Id`): sin él, el filtro de identidad no autentica y la respuesta es
`401`, no `403`.

| Principal | Headers | Resultado |
|---|---|---|
| Servicio con `MS` y el scope | `X-Principal-Type: service`, `X-Service-Id`, `X-Service-Scopes: MS,sandbox.executions.use` | `200` (o `422` si el borrador no pasa) |
| Servicio con `MS` sin el scope | `X-Principal-Type: service`, `X-Service-Id`, `X-Service-Scopes: MS` | `403 FORBIDDEN` |
| Servicio con el scope sin `MS` | `X-Principal-Type: service`, `X-Service-Id`, `X-Service-Scopes: sandbox.executions.use` | `403 FORBIDDEN` |
| Usuario docente | `X-Principal-Type: user`, `X-User-Id`, `X-User-Roles: PROFESSOR` | `200` (o `422`) |
| Usuario alumno | `X-Principal-Type: user`, `X-User-Id`, `X-User-Roles: STUDENT` | `403 FORBIDDEN` |
| Usuario que dice tener rol `MS` | `X-Principal-Type: user`, `X-User-Id`, `X-User-Roles: MS` | `403 FORBIDDEN` |
| Sin identidad | ninguno | `401 UNAUTHENTICATED` |

- **Un usuario no pasa como servicio**, con los headers que limpia y reinyecta el Gateway. Los roles de
  usuario siempre llevan el prefijo `ROLE_`, así que un usuario con rol `MS` tiene `ROLE_MS` pero nunca
  la autoridad `sandbox.executions.use`. En `X-Service-Scopes`, `MS` se vuelve `ROLE_MS`, los scopes que
  comiencen con `ROLE_` son descartados (issue #299) y cualquier otro scope queda como autoridad tal cual.
- **El servicio no manda `X-User-Id`.** La validación no registra a nadie como autor y responde igual
  sin él.
- **Mismo resultado para los dos.** Con el mismo borrador, el servicio y el docente reciben el mismo
  status, `code` y `errors[]` (el `timestamp` del `422` puede diferir): el principal decide si se
  valida, no cómo.

**Por qué G05 puede volver a validar.** El `200` que recibió el front en el formulario no es una
garantía: cualquiera con acceso puede llamar directo a G05 con otro `grading.yml`. Con este acceso, G05
puede mandar el borrador acá como servicio antes de guardarlo, en lugar de confiar en lo que le dijo el
front (`11-frontend-configuracion-desafios.md`, cambios de la v3.2, punto 3). En ese mismo documento,
el flujo de guardado de §3.1 (paso 3) todavía guarda el archivo por `template/sync` sin esa segunda
validación: que G05 la sume es decisión de G05.

**El despacho valida otra vez, pero tarde.** `PendingJobStep` corre `parser.validateAndParse` sobre el
`grading.yml` de cada job antes de despacharlo (defensa en profundidad), así que un config inválido
nunca llega al runner. Pero en una entrega real ese `grading.yml` sale del repo de tests: si se guardó
uno inválido, el error aparece recién en la primera entrega, como `INFRA_FAILED` en el job de un
alumno. Es una red de último momento y no reemplaza validar al publicar.

**Hoy sin límite de uso.** Por ahora el endpoint no tiene rate limit ni para docentes ni para
servicios: no escribe nada y responde en el mismo request. Los límites de HU-9.4 son del dry-run
(§2.9), no de esta validación. Sumar uno más adelante no cambia el contrato de la respuesta.

#### `POST /api/sandbox/grading/config/validate`

```json
{
  "grading_config": "schemaVersion: 1\nprofile: java21-junit\nlimits:\n  timeoutSec: 60\n  memoryMb: 512\nsuites:\n  - id: basicos\n    name: \"Casos basicos\"\n    points: 40\n    select: { classes: [\"ar.edu.utn.dijkstra.BasicDijkstraTest\"] }\n    scoring: proportional\n  - id: bordes\n    name: \"Casos borde\"\n    points: 60\n    select: { classes: [\"ar.edu.utn.dijkstra.EdgeCasesTest\"] }\n    scoring: all_or_nothing\n"
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `grading_config` | Sí | No vacío ni en blanco y hasta 262.144 caracteres (`400 VALIDATION_ERROR`, con `VALIDATION_REQUIRED` o `VALIDATION_TOO_LONG`; acá `max` cuenta caracteres). Además, hasta 256 KiB en UTF-8, el tope del despacho: un texto que entra en caracteres pero no en bytes es `422` con `TOO_LONG` en `grading_config`, y ahí `max` cuenta bytes. El status dice cuál de los dos topes se pasó |

Otra clave en el cuerpo es `400 BAD_REQUEST` (§2, claves desconocidas).

Respuesta (`200`) de un borrador que el despacho acepta:

```json
{"valid":true,"warnings":[]}
```

`warnings` lista las claves que el Sandbox acepta pero no usa. Hoy hay una: `image`, retirada con
HU-8.1-T5 (la imagen sale del perfil del catálogo).

```json
{"valid":true,"warnings":[{"field":"image","code":"DEPRECATED_IGNORED"}]}
```

Rechazo por borrador demasiado grande (`400 VALIDATION_ERROR`, #407):
Si el borrador supera los 256 KiB (262.144 bytes en UTF-8), el endpoint no entra a parsear el YAML ni responde 422:
rechaza con `400 Bad Request` (`VALIDATION_ERROR`), `params.field: "grading_config"`, `params.max_bytes: 262144`
y `errors[0]` con `code: "VALIDATION_TOO_LONG"`, unificando su contrato con `POST /executions/dry-run`.

> **Coordinación con consumidores:** G05 y el frontend docente que esperaban `422` para cualquier borrador inválido
> deben notar que un borrador que exceda los 256 KiB ahora responde `400 VALIDATION_ERROR`.

Rechazo del borrador (`422`). `detail` es fijo y no repite ningún valor del YAML; `params.errorCount`
es el total de errores y `errors[]` trae hasta 50, con la forma de `FieldViolation` (§4):

```json
{"detail":"The grading configuration has errors.","instance":"/api/sandbox/grading/config/validate","status":422,"title":"SANDBOX_INVALID_GRADING_CONFIG","type":"https://tpi.utn.frc/errors/sandbox-invalid-grading-config","code":"SANDBOX_INVALID_GRADING_CONFIG","params":{"errorCount":3},"errors":[{"field":"suites[0].scoring","code":"VALIDATION_INVALID_VALUE","params":{"rule":"UNKNOWN_SCORING","allowed":["proportional","all_or_nothing"]}},{"field":"suites[1].points","code":"VALIDATION_INVALID_VALUE","params":{"min":1,"rule":"NON_POSITIVE"}},{"field":"suites[2].id","code":"VALIDATION_INVALID_FORMAT","params":{"rule":"INVALID_FORMAT"}}],"timestamp":"2026-10-17T23:28:08Z"}
```

Un YAML que no se puede leer da un solo error, con la posición que informa SnakeYAML (de base 1):

```json
{"field":"grading_config","code":"VALIDATION_INVALID_FORMAT","params":{"column":18,"rule":"YAML_SYNTAX","line":2}}
```

#### Los errores de `errors[]`

- **`field`** es la ruta en el YAML. El índice de `suites[i]` es de base 0 y sigue el orden de la lista,
  el mismo con el que el formulario compila las tarjetas: `grading_config` (el texto entero),
  `schemaVersion`, `profile`, `image`, `limits`, `limits.timeoutSec`, `limits.memoryMb`, `retiredIds`, `retiredIds[i]`, `suites` (la
  lista entera), `suites[i]`, `suites[i].id`, `.name`, `.points`, `.scoring`, `.visibility`, `.select`,
  `.select.classes`, `.select.methods`. Una clave desconocida lleva la ruta de su padre: `extra`,
  `limits.cpu`, `suites[0].tags`, `suites[0].select.tags`.
- **`code`** es el genérico de la plataforma (`FieldErrorCode`) y **`params.rule`**, siempre presente,
  la regla del Sandbox: el formulario traduce por `rule`.
- **Orden:** primero la raíz (en el orden del YAML), después cada suite por índice y, dentro de ella,
  `id`, `name`, `points`, `scoring`, `visibility`, `select`, `select.classes`, `select.methods`; al
  final las reglas de toda la lista. Hay una sola entrada por par (`field`, `rule`).
- **Respaldo:** si el despacho rechaza el borrador y ninguna regla lo explica, `errors[]` trae un único
  `UNSPECIFIED` en el campo del rechazo y la `api` deja un `WARN` (`grading.yml checker drift`). Así un
  `422` nunca llega sin errores.

| `rule` | `code` | `field` | `params` además de `rule` | Cuándo |
|---|---|---|---|---|
| `YAML_SYNTAX` | `VALIDATION_INVALID_FORMAT` | `grading_config` | `line`, `column` si SnakeYAML los informa | El texto no es YAML, o la raíz no es un mapa |
| `REQUIRED` | `VALIDATION_REQUIRED` | El campo | — | Falta o está vacío: `schemaVersion`, `profile`, `suites`, `id`, `name`, `points`, `scoring`, `select`, `select.classes`, o un nombre de clase o método vacío |
| `INVALID_FORMAT` | `VALIDATION_INVALID_FORMAT` | El campo | — | Tipo equivocado (por ejemplo `profile: 5`), id fuera del patrón, nombre de clase o de método inválido |
| `TOO_LONG` | `VALIDATION_TOO_LONG` | `grading_config`, `suites[i].id`, `suites[i].name`, `suites[i].select.classes` o `.methods`, `suites`, `retiredIds` | `max`, con la unidad según el campo: 262144 bytes en UTF-8 en `grading_config` (responde `400 VALIDATION_ERROR` en ambos endpoints, #407), 64 caracteres en `suites[i].id`, 100 caracteres Unicode (puntos de código) en `suites[i].name`, solo en un borrador o config nueva (una guardada no se rechaza), 100 elementos en `select.classes` o `.methods`, y en `suites` 500 clases o métodos en total, con `actual` y `scope` (`total_classes` o `total_methods`) | Pasa su tope |
| `UNKNOWN_KEY` | `VALIDATION_INVALID_VALUE` | La clave | — | La clave no es del esquema v1 |
| `UNSUPPORTED_SCHEMA_VERSION` | `VALIDATION_INVALID_VALUE` | `schemaVersion` | `supported: 1` | Otra versión |
| `UNSUPPORTED_PROFILE` | `VALIDATION_INVALID_VALUE` | `profile` | — | El perfil no está en el catálogo o está inactivo |
| `NON_POSITIVE` | `VALIDATION_INVALID_VALUE` | `suites[i].points`, `limits.timeoutSec`, `limits.memoryMb` | `min: 1` | Cero o negativo |
| `LIMIT_EXCEEDED` | `VALIDATION_INVALID_VALUE` | `limits.timeoutSec`, `limits.memoryMb` | `max` (el tope del perfil) | Pasa el tope del perfil |
| `LIMIT_BELOW_MINIMUM` | `VALIDATION_INVALID_VALUE` | `limits.timeoutSec`, `limits.memoryMb` | `min` (el mínimo del perfil) | Baja del mínimo del perfil (`min_timeout_sec`, `min_memory_mb`) |
| `UNKNOWN_SCORING` | `VALIDATION_INVALID_VALUE` | `suites[i].scoring` | `allowed: [proportional, all_or_nothing]` | Otro modelo de puntaje |
| `UNKNOWN_VISIBILITY` | `VALIDATION_INVALID_VALUE` | `suites[i].visibility` | `allowed: [tests, status, score]` | Otra visibilidad (HU-8.4) |
| `DUPLICATE_ID` | `VALIDATION_INVALID_VALUE` | `suites[i].id` | `otherSuiteIndex` | Una suite anterior tiene el mismo id, sin distinguir mayúsculas |
| `ID_RETIRED` | `VALIDATION_INVALID_VALUE` | `suites[i].id` | — | El id está en `retiredIds` (reservado por una suite eliminada), sin distinguir mayúsculas. `retiredIds` es una clave opcional de la raíz: lista de hasta 1000 ids con el formato del id de suite, sin repetidos; los errores de la lista se informan en `retiredIds` o `retiredIds[i]` con `INVALID_FORMAT`, `DUPLICATE_ENTRY` o `TOO_LONG` |
| `DUPLICATE_ENTRY` | `VALIDATION_INVALID_VALUE` | `suites[i].select.classes` o `.methods` | — | La misma clase o el mismo método dos veces en la suite |
| `OVERLAP` | `VALIDATION_INVALID_VALUE` | `suites[i].select.classes` o `.methods` (la suite que repite) | `otherSuiteIndex` | Una suite anterior ya selecciona el test |
| `METHODS_NEED_ONE_CLASS` | `VALIDATION_INVALID_VALUE` | `suites[i].select.methods` | — | Hay métodos y no hay exactamente una clase |
| `POINTS_SUM` | `VALIDATION_INVALID_VALUE` | `suites` | `expected: 100`, `actual` | **Deprecada, ya no se emite desde #722.** Los `points` son pesos relativos que el Sandbox normaliza a 100 al calcular el puntaje. Se conserva en el contrato por compatibilidad |
| `UNSPECIFIED` | `VALIDATION_INVALID_VALUE` | El del rechazo | — | Respaldo: el despacho rechaza y ninguna regla lo explica |

Los solapamientos se buscan solo si los totales de clases y de métodos están dentro de sus topes, como
en el despacho.

#### Las reglas del `grading.yml` v1

Las aplica el mismo código al despachar y al validar (`GradingYamlParser` y `GradingConfigValidator`):

- Claves de la raíz: `schemaVersion` (1), `profile`, `limits` opcional (`timeoutSec`, `memoryMb`), `retiredIds` opcional (hasta 1000 ids reservados) y
  `suites`; `image` se acepta y se ignora. El perfil tiene que estar activo en el catálogo, y los
  límites ser mayores que 0 y no pasar los del perfil.
- Cada suite: `id` (hasta 64 caracteres, único sin distinguir mayúsculas), `name`, `points` (número
  mayor que 0, hasta centésimas; entero o decimal), `scoring` (`proportional` o `all_or_nothing`),
  `visibility` opcional (`tests`, `status` o `score`) y `select` con `classes` (hasta 100) y `methods`
  opcional (hasta 100, con una sola clase).
- En total, hasta 500 clases y 500 métodos, y ningún test seleccionado por dos suites.
- **Los `points` son pesos relativos** (#722): no hace falta que sumen 100. Cada `points` es obligatorio y mayor que 0.
  Al calcular el puntaje, el Sandbox normaliza los pesos a 100: el máximo de una suite es
  `points / sum(points) * 100`. Con N suites de igual peso, todas valen exactamente lo mismo, para cualquier N.
  El **total** (`max` = 100,00 cuando hay al menos una suite) es la fuente de verdad: se calcula con los valores sin
  redondear y se redondea una sola vez a 2 decimales. El detalle por suite también se redondea a 2 decimales y, sumado a
  mano, puede dar 99,99 (por ejemplo 3 suites de 33,33).

Un `grading.yml` ya publicado que no cumple alguna regla, por ejemplo con un `points` que no es mayor que 0, deja de
despacharse: `PendingJobStep` marca el job `INFRA_FAILED`, nunca un cero. Por eso el formulario valida
antes de publicar.

**Tests y análisis no se mezclan (HU-12.3-T3).** Un `grading.yml` describe una sola evaluación de
tests, con un solo `profile`. No hay esquema v2 ni bloque de herramienta: una opción de análisis, en la
raíz (`analysis`, `tool`, `pmd`, `rules`, ...) o dentro de una suite (`tool`, `ruleset`, ...), es una
clave desconocida. Esta ruta responde `422 SANDBOX_INVALID_GRADING_CONFIG` con la clave en `field` y
`params.rule: UNKNOWN_KEY`; al despachar, el job termina `INFRA_FAILED` con `failure_cause`
`invalid_grading_config`, sin reintento ni nota. `image` sigue aceptada e ignorada con
`DEPRECATED_IGNORED` (decisión 14 de la propuesta v3.3): no puede cambiar la imagen, que define el
perfil. El análisis se pide como otra evaluación de la misma entrega: otro `POST /executions` con su
`evaluation_ref`, su `profile_id` y su `tests.path` (§5).

#### Garantías

- No escribe en la base ni en `outbox_messages` y no despacha: `ValidateGradingConfig` no recibe
  ningún puerto de escritura.
- No tiene límite de uso: los límites de HU-9.4 son del dry-run (§2.9), no de esta ruta.
- Cada llamada lee el catálogo de perfiles: un perfil desactivado se rechaza en la llamada siguiente.

---

### 2.11 Listado de ejecuciones de un intento (issue #401)

`GET /api/sandbox/executions?attempt_id=att-1&page=0&size=20` permite recuperar
los IDs, estados, puntajes y fechas de las ejecuciones del camino `repo + sha`
sin haber guardado cada respuesta del POST. T05 puede consultar después el GET
por ID para obtener el detalle de una ejecución.

Exige la misma identidad de servicio que `GET /executions/{id}`: rol `MS` y
scope `sandbox.executions.use`, enviados por el gateway. No habilita consultas
por alumno ni por desafío. No incluye filas históricas de `executions` ni los
dry-runs del docente (`is_dry_run = true`).

| Parámetro | Regla | Valor por defecto |
|---|---|---|
| `attempt_id` | Obligatorio, no blanco, máximo 100 caracteres; coincidencia exacta | — |
| `page` | Entero no negativo, desde cero | `0` |
| `size` | Entero entre 1 y 100 | `20` |

La respuesta es HTTP 200, en `snake_case`:

```json
{
  "items": [
    {
      "execution_id": "550e8400-e29b-41d4-a716-446655440000",
      "status": "COMPLETED",
      "score": { "earned": 7.25, "max": 10 },
      "created_at": "2026-10-19T12:00:00Z",
      "completed_at": "2026-10-19T12:00:30Z",
      "source_sha": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
      "profile_id": "java21-junit"
    }
  ],
  "page": 0,
  "size": 20,
  "total_elements": 1,
  "total_pages": 1
}
```

`total_elements` cuenta únicamente las ejecuciones normales de ese intento;
`total_pages` es su división por `size`, redondeada hacia arriba. Un intento
inexistente o con solo dry-runs devuelve `items: []`, `total_elements: 0` y
`total_pages: 0`. Una página fuera del rango devuelve `items: []` conservando
los totales y los parámetros solicitados.

El orden es `created_at DESC, job_id DESC`: primero la creación más reciente,
y ante fechas iguales primero el mayor ID interno. Ese ID solo desempata y
no se expone. La paginación es por offset: cada petición tiene una vista
consistente de contenido y conteo; entre peticiones pueden aparecer nuevas
ejecuciones, desplazando las páginas.

Los estados públicos y el score siguen la traducción del GET por ID (§2.2).
`created_at` está presente también en cola; `completed_at` se omite si todavía
no fue persistido. El score se omite hasta que se acepta el resultado y también
si falta alguno de sus valores. No se devuelve el JSON del agente, tarballs,
configuración, suites, tests ni compilación en este resumen.

Los parámetros inválidos producen HTTP 400 `application/problem+json`, código
`VALIDATION_ERROR`, con `errors[]` del catálogo: `VALIDATION_REQUIRED` cuando
falta `attempt_id`, `VALIDATION_INVALID_FORMAT` para enteros no convertibles y
las violaciones de Bean Validation para blancos, largos o límites. Sin identidad
se responde 401 `UNAUTHENTICATED`; sin la autorización de servicio, 403 `FORBIDDEN`.

La lectura atraviesa `ListExecutionsQuery` → `GradingJobLookup` →
`GradingJobLookupAdapter`. La consulta SQL selecciona solo columnas de resumen
y el escalar `result ->> 'status'`, con límite y offset en PostgreSQL. Tanto
la lectura como el conteo aplican `NOT is_dry_run`; se reutiliza el índice
parcial `uq_grading_job_source_pair` de V24, cuyo primer campo es `attempt_id`.

---

### 2.12 Estadísticas por desafío para el docente (issue #402)

`GET /api/sandbox/grading/challenges/statistics?tests_repo=owner/repo&tests_path=path/grading.yml` permite a los docentes consultar métricas técnicas agregadas sobre un desafío específico. El Sandbox no decide la aprobación, la decide el Motor.

Exige rol docente (`app.security.roles.teacher`, default `PROFESSOR`, expresión `RoleExpressions.REQUIRES_TEACHER`). Un alumno u otro rol no docente recibe `403 FORBIDDEN`; peticiones sin autenticación reciben `401 UNAUTHENTICATED`.

#### Advertencia sobre horizonte de retención
Las estadísticas se calculan exclusivamente a partir de las filas presentes en la tabla `grading_job` en el momento de la consulta. La política de retención acotada (`retention_until`, E1 HU-1.2, V13) solo anula los tarballs de código y tests de las ejecuciones terminales vencidas (`RetentionSweeper`); las filas de `grading_job` se conservan y no existe una purga de filas. Por lo tanto, las estadísticas cubren todas las entregas reales registradas, con su resultado normalizado.

#### Parámetros de consulta (Query Params)
| Parámetro | Regla | Valor por defecto |
|---|---|---|
| `tests_repo` | Obligatorio, no blanco, máximo 200 caracteres; formato `owner/repo`; no distingue mayúsculas (se normaliza a minúsculas, #552) | — |
| `tests_path` | Obligatorio, no blanco, máximo 256 caracteres; ruta relativa sin `..` ni `/` inicial | — |
| `pass_threshold` | **Obsoleto**; opcional, decimal entre `0.0` y `100.0`. Se mantiene por compatibilidad y se retirará cuando se confirme que ningún servicio lo usa. | `60.0` |
| `max_failed_tests` | Opcional, entero entre `1` y `100` (límite máximo de tests en el ranking de más fallados) | `10` |

`pass_threshold`, `approved_submissions` y `approval_rate` son obsoletos: el Sandbox no decide la aprobación, la decide el Motor; se mantienen por compatibilidad y se retirarán cuando se confirme que ningún servicio los usa.

#### Formato de respuesta (HTTP 200, `snake_case`)
```json
{
  "tests_repo": "utn-tpi/challenge-tests",
  "tests_path": "tp1/grading.yml",
  "total_submissions": 30,
  "completed_submissions": 25,
  "graded_submissions": 25,
  "approved_submissions": 20,
  "approval_rate": 0.8000,
  "average_score": 82.50,
  "results_scanned": 25,
  "results_window": 1000,
  "most_failed_tests": [
    {
      "class_name": "ar.edu.utn.dijkstra.EdgeCasesTest",
      "method_name": "testCiclosNegativos",
      "suite": "bordes",
      "failure_count": 5
    }
  ]
}
```

Si el desafío no registra entregas (`total_submissions = 0`), devuelve:
```json
{
  "tests_repo": "utn-tpi/challenge-tests",
  "tests_path": "tp1/grading.yml",
  "total_submissions": 0,
  "completed_submissions": 0,
  "graded_submissions": 0,
  "approved_submissions": 0,
  "approval_rate": null,
  "average_score": null,
  "results_scanned": 0,
  "results_window": 1000,
  "most_failed_tests": []
}
```

#### Reglas de agregación y exclusión
- **Exclusión estricta de dry-runs:** Solo se consideran entregas reales (`is_dry_run = false`). Las pruebas de borrador del docente nunca afectan estas métricas.
- **Entregas completadas (`completed_submissions`):** Cantidad técnica de entregas reales cuyo job terminó en estado `COMPLETED`, independientemente de que tengan puntaje; no es un veredicto de aprobación.
- **Campos de aprobación obsoletos:** `approved_submissions`, `approval_rate` y el parámetro `pass_threshold` conservan su cálculo y significado anteriores solo por compatibilidad. El Sandbox no decide la aprobación, la decide el Motor; se retirarán cuando se confirme que ningún servicio los usa.
- **Entregas corregidas (`graded_submissions`):** Entregas reales en estado `COMPLETED` con puntaje. Es el denominador de `approval_rate`; las entregas en vuelo (`PENDING`, `DISPATCHED`, `RUNNING`) o terminadas por falla de infraestructura no lo aumentan, pero sí suman a `total_submissions` (#565).
- **Tasa de aprobación obsoleta (`approval_rate`):** Conserva el cociente `approved_submissions / graded_submissions` con escala de 4 decimales (`HALF_UP`). Si `graded_submissions == 0`, es `null`. No usar como decisión de aprobación.
- **Puntaje promedio (`average_score`):** Promedio del puntaje técnico `score_earned` entre las entregas que completaron la calificación, con escala de 2 decimales (`HALF_UP`); es un puntaje técnico, no una nota. Si ninguna entrega completó la calificación, es `null`.
- **Tests más fallados (`most_failed_tests`):** Se analizan los resultados de los tests (`result` JSONB) mediante `AgentResultReader`, contabilizando entregas donde el test falló (`FAILED` o `ERROR`); los estados `SKIPPED` y `NOT_RUN` no cuentan como falla (issue #559). Se ordenan por `failure_count DESC`, desempatando alfabéticamente por `class_name ASC, method_name ASC`, acotados a `max_failed_tests`.
- **Ventana del ranking (`results_scanned`, `results_window`):** El ranking se calcula sobre los resultados de las `results_window` entregas reales más recientes (`ORDER BY job_id DESC`, hoy 1000); `results_scanned` es la cantidad realmente leída. Si `results_scanned == results_window`, el ranking cubre solo las entregas más recientes y no todo el historial. De cada resultado solo se lee el arreglo `tests`, no la salida estándar ni los reportes (#565).
- **Uso de índice:** La consulta aprovecha el índice compuesto `idx_grading_job_challenge ON grading_job (tests_repo, tests_path, is_dry_run, created_at)` creado en V24.

### 2.13 Re-ejecución de una ejecución en `INTERNAL_ERROR` (issue #555)

Una falla de infraestructura (un hipo del daemon de Docker, una descarga fallida, una caída del CI) no es culpa
del alumno. Hay dos mecanismos para no dejar su entrega en `INTERNAL_ERROR` para siempre. En los dos el intento
del alumno se cuenta **una sola vez**: es el mismo `attempt_id`, el mismo `source_sha`, los mismos tests y la
misma corrección; lo único nuevo es el run. No hay otra ejecución, ni otro job, ni otro intento en las
estadísticas.

#### Reintento automático único

Cuando el agente entrega un `INFRA_ERROR` cuya `cause.code` es `runner_unavailable`, `download_failed`,
`result_not_delivered`, `run_folder_unavailable` o `wall_clock_exceeded` (las fallas del host, de la descarga,
de la entrega y de contención de CPU en el host, HU-12.1-T1: un segundo run puede arreglarlas), **o cuando un job
en `RUNNING` vence el timeout del watchdog (`JobRunningTimeoutStep`, HU-2.4-T2) sin haber entregado resultado**, el
job vuelve de `RUNNING` a `PENDING` en lugar de cerrarse (y el watchdog cancela el run colgado en el CI). La
ejecución sigue abierta y no se emite ningún evento. El contador compartido por ambos caminos es
`grading_job.infra_retry_count` (V38) y el tope es 1: la segunda falla es final (`COMPLETED` con `INFRA_ERROR` si la
reportó el agente, o `TIMED_OUT` con `failure_cause = 'run_timed_out'` si volvió a vencer el watchdog; en ambos casos
ejecución `INTERNAL_ERROR` y un evento). Cualquier otra causa reportada por el agente (`internal_error`,
`manifest_rejected`, `runner_failed`, un archivo rechazado, ...) es final desde la primera. La columna es propia a
propósito: `redispatch_count` (cambio de CI, HU-5.6-T8) rutearía el reintento a la otra CI. Tras el reintento el job
ya no es `RUNNING`, así que un reenvío tardío del resultado del run viejo recibe `409 SANDBOX_STALE_CLAIM`.

#### `POST /api/sandbox/admin/executions/{id}/regrade`

Vuelve a correr una ejecución cuyo **último estado es `INTERNAL_ERROR`**: el job pasa a `PENDING`, sin resultado
ni puntaje, y la ejecución a `QUEUED`. El coordinador descarga otra vez el código y los tests desde los mismos
`source_sha` y `tests_sha` y despacha un run nuevo; el `grading_config` se vuelve a leer del `grading.yml` de
ese `tests_sha` fijo. Cuando el run termina se emite un `ExecutionCompleted` nuevo para la misma `execution_id`
(§2.1). Respuesta `202` con el mismo cuerpo que `POST /executions`:

```json
{"execution_id":"cdd5edc8-d0c8-4d3d-9c7d-628c06116d3f","status":"QUEUED"}
```

- **Quién puede.** Rol docente o administrador (`app.security.roles.teacher`, default `PROFESSOR`, y
  `app.security.roles.admin`, default `ADMIN`) o servicio con `MS` y `sandbox.executions.use`
  (`RoleExpressions.REQUIRES_TEACHER_OR_ADMIN_OR_SERVICE`). Sin identidad responde `401 UNAUTHENTICATED`;
  identidad válida sin esos permisos, incluido un alumno o servicio sin el scope canónico, responde
  `403 FORBIDDEN`, en `application/problem+json`. Los scopes literales `ROLE_*` de un servicio se descartan.
  El servicio no guarda qué docente es dueño de cada desafío (los desafíos viven en Desafíos Prácticos), así que
  no hay filtro por desafío: es la misma regla que las estadísticas (§2.12) y la asignación de destino.
  El scope de servicio quedó decidido en el issue #595 (D55 y D59 del `README.md`): no hay scope propio; el
  único consumidor de servicio es Practical, con `MS` + `sandbox.executions.use`, y el Motor llega al Sandbox a
  través de Practical, que usa este endpoint para los reintentos. Si otro servicio recibe ese scope, también puede
  pedir re-runs; en ese caso hay que separar un scope para esta ruta.
- **Cuándo vale.** Solo si la ejecución está en `INTERNAL_ERROR` (un job cerrado por el agente con `INFRA_ERROR`,
  `INFRA_FAILED` o `TIMED_OUT`) y la causa de falla es reintentable. Si la falla ocurrió por una configuración de corrección inválida (`invalid_grading_config`) o rechazo permanente de descarga (`download_rejected`), la ejecución no es reintentable y responde `409 SANDBOX_EXECUTION_NOT_REGRADABLE` con el detalle explicativo de que la configuración es inválida y debe corregirse antes de reenviar ("The grading configuration is invalid and cannot be regraded; fix the configuration and resubmit."). Cualquier otro estado, incluida una ejecución que ya está en cola o corriendo por un re-run anterior, es `409 SANDBOX_EXECUTION_NOT_REGRADABLE`. Un id que no es un UUID, que no existe o que es de un dry-run es `404 SANDBOX_EXECUTION_NOT_FOUND`.
- **Idempotencia.** `Idempotency-Key` es obligatoria (`422 SANDBOX_MISSING_IDEMPOTENCY_KEY`, máximo 100 caracteres).
  La misma clave sobre la misma ejecución devuelve el mismo `202`, con el estado actual de la ejecución, sin un
  segundo run; la misma clave sobre otra ejecución es `409 SANDBOX_IDEMPOTENCY_CONFLICT`. Las claves de los
  re-runs viven en `execution_regrade` (V38), aparte de las claves de las entregas del alumno. Un lock por clave
  serializa dos pedidos simultáneos.
- **Topes.** El tope por alumno **no se aplica**: la entrega ya fue admitida y un `429` causado por las corridas
  del propio alumno dejaría al docente sin salida. Queda acotado de otra forma, porque una ejecución solo se
  vuelve a correr desde `INTERNAL_ERROR`, una vez por vez. La profundidad global de cola **sí se aplica**
  (`429 SANDBOX_QUEUE_FULL` con `Retry-After`): es transitoria y protege a los destinos de CI; un replay
  idempotente se resuelve antes. Mientras corre, la ejecución cuenta como en vuelo del alumno.
- **Lo que se reinicia.** Resultado, puntaje, reclamo, recibo del despacho, tarballs, fecha de retención y todos
  los contadores de intento del job (`retry_count`, `dispatch_retry_count`, `redispatch_count`,
  `infra_retry_count`), de modo que el run nuevo es un run completo, con su propio reintento automático.
  `grading_job.regrade_count` suma 1 y es el número de corrida del evento (`outbox_messages.run_number`).
### 2.14 Listado de ejecuciones de un desafío para docentes (issue #575)

`GET /api/sandbox/admin/executions?tests_repo=owner/repo&tests_path=path/grading.yml` permite a docentes y
administradores ver las ejecuciones procesadas de un desafío: filtrarlas por estado, fechas o intento, y saber
cuáles pueden volver a correrse. Es una ruta aparte de `GET /executions`, que sigue siendo solo de servicio
(`MS` + `sandbox.executions.use`, §2.11).

Exige rol docente o administrador (`RoleExpressions.REQUIRES_TEACHER_OR_ADMIN`: `app.security.roles.teacher`,
default `PROFESSOR`, o `app.security.roles.admin`, default `ADMIN`). Otro rol recibe `403 FORBIDDEN`; sin
identidad, `401 UNAUTHENTICATED`. Un servicio no es docente.

| Parámetro | Regla | Valor por defecto |
|---|---|---|
| `tests_repo` | Obligatorio, `owner/repo`, mismas reglas que las estadísticas (§2.12) | — |
| `tests_path` | Obligatorio, ruta relativa al `grading.yml`, mismas reglas que las estadísticas | — |
| `status` | Opcional; estado público: `QUEUED`, `RUNNING`, `COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT` o `INTERNAL_ERROR` | todos |
| `from` | Opcional; instante ISO-8601, incluido; filtra por `created_at` | — |
| `to` | Opcional; instante ISO-8601, excluido; filtra por `created_at`. `from` posterior a `to` es un `400` | — |
| `attempt_id` | Opcional; coincidencia exacta, 1 a 100 caracteres | — |
| `page` | Entero no negativo, desde cero | `0` |
| `size` | Entero entre 1 y 100 | `20` |

El desafío se identifica por `(tests_repo, tests_path)`, igual que en las estadísticas: el Sandbox no tiene
`challenge_id`. La comparación es exacta, como en `ChallengeStatisticsPersistenceAdapter`.

**Alcance de la v1:** cualquier docente puede consultar cualquier desafío. El Sandbox no sabe quién es el
dueño de cada desafío (viven en G05), igual que hoy con las estadísticas y la asignación de destino. El front
acota la lista a los desafíos del docente. El filtro por dueño es el issue #577 (consulta a G05:
`tpi-practical-challenge#252`).

La respuesta es HTTP 200, en `snake_case`, con el mismo sobre que el listado por intento (§2.11):

```json
{
  "items": [
    {
      "execution_id": "550e8400-e29b-41d4-a716-446655440000",
      "attempt_id": "att-1",
      "status": "INTERNAL_ERROR",
      "created_at": "2026-10-19T12:00:00Z",
      "completed_at": "2026-10-19T12:00:30Z",
      "duration_ms": 30000,
      "error_cause": "INFRA_FAILED",
      "regrade_count": 0,
      "rerunnable": true
    }
  ],
  "page": 0,
  "size": 20,
  "total_elements": 1,
  "total_pages": 1
}
```

- **Exclusión de dry-runs:** solo se listan entregas reales (`is_dry_run = false`).
- **Orden:** `created_at DESC, job_id DESC`; el ID interno solo desempata y no se expone. La paginación es por
  offset, como en §2.11.
- **Estado público:** sigue la traducción del GET por ID (§2.2, `PublicExecutionStatus`). El filtro `status` es
  su gemelo en SQL; un test de integración los compara para todos los estados del job.
- **`completed_at` y `duration_ms`:** se omiten mientras la ejecución no terminó. `duration_ms` es la diferencia
  entre `created_at` y `completed_at`.
- **`regrade_count`:** cuántas veces un docente pidió volver a corregir la ejecución (`POST /admin/executions/{id}/regrade`); `0` si nunca. Siempre está presente.
- **`rerunnable`:** `true` solo si el estado público es `INTERNAL_ERROR`; es la pista para el docente de que la
  ejecución puede volver a correrse. No cambia nada por sí mismo.
- **`error_cause`:** solo con `INTERNAL_ERROR`. `INFRA_FAILED` (el job falló por infraestructura),
  `TIMED_OUT` (el coordinador cerró un job que superó su ventana) o `AGENT_ERROR` (el job se completó pero el
  agente informó un estado que la tabla E7 traduce a `INTERNAL_ERROR`). Se deriva del estado del job; no hay
  una columna con el detalle de la causa.
- **Errores `400`:** `VALIDATION_ERROR` cuando falta `tests_repo` o `tests_path`, tienen formato inválido, `status`
  no es un valor conocido, una fecha no es ISO-8601, `from > to`, o `page`/`size` están fuera de rango.
- **Horizonte de retención:** igual que las estadísticas (§2.12), solo se ven las filas que todavía no purgó el
  coordinador.
- **Capas e índice:** `TeacherExecutionsController` → `ListTeacherExecutionsQuery` → `ExecutionSearch` →
  `ExecutionSearchPersistenceAdapter`. El filtro del desafío usa `idx_grading_job_challenge (tests_repo,
  tests_path, is_dry_run, created_at)` (V24); no se agrega una migración.

---

#### `GET /api/sandbox/executions/{id}/evidence`

Devuelve la evidencia de la corrida de una ejecución del camino `repo + sha`: la `evidence` que el agente entregó
junto con el resultado (HU-4.4) y que el job guarda en `grading_job.result`. Hasta el issue #569 se guardaba y
ningún endpoint la exponía. Respuesta `200`:

```json
{"stdout":"expected:<4> but was:<5>","stderr":"","truncated":false}
```

- `stdout` y `stderr`: la salida estándar y de error de la corrida, que el agente puede haber recortado por el
  principio para entrar en su tope. `truncated` es `true` si recortó alguno de los dos. Un stream vacío es `""`.
- **Quién puede.** Rol docente o administrador, o servicio con identidad `MS` y scope
  `sandbox.executions.use` (`REQUIRES_TEACHER_OR_ADMIN_OR_SERVICE`). Alumno y servicio sin ese scope reciben
  `403 FORBIDDEN`; sin identidad es `401 UNAUTHENTICATED`. Esto cierra el límite de §2.3: la evidencia nunca sale
  por el `GET /executions/{id}` que consulta G05 con identidad de servicio, solo por esta ruta, con rol o scope
  explícitamente autorizado.
- **Cuándo es `404 SANDBOX_EXECUTION_NOT_FOUND`.** Un id que no es un UUID o que no existe; una ejecución histórica
  creada con `files[]` o de un dry-run (no tienen job de este camino); y un job que todavía no entregó resultado o
  cuyo resultado no trae `evidence`.
- La respuesta trae solo los tres campos: el resto del resultado (suites, tests, estado) se consulta en
  `GET /executions/{id}`.

### 2.15 Catálogo de herramientas y validación sin ejecución (HU-12.3-T4)

Para permitir que el Motor de Desafíos y la UI configuren herramientas de análisis estático y dinámico
sin acoplarse a detalles técnicos internos del corrector (imágenes Docker, digests, rulesets, etc.),
el Sandbox expone su catálogo predefinido con nombres legibles y parámetros configurables (D58, D61).

#### Autorización

Ambas operaciones exigen rol docente o servicio autorizado (`RoleExpressions.REQUIRES_TEACHER_OR_SERVICE`):
- Docente: `X-User-Roles` contiene un rol habilitado en `app.security.roles.teacher` (por defecto `PROFESSOR`).
- Servicio: `X-Service-Scopes` incluye `MS` y la autoridad canónica `sandbox.executions.use`.
- Alumnos (`STUDENT`) o servicios sin scope reciben `403 FORBIDDEN`.
- Peticiones sin identidad reciben `401 UNAUTHENTICATED`.

#### `GET /api/sandbox/grading/tools`

Devuelve la lista de herramientas predefinidas conocidas por el Sandbox.

```json
{
  "tools": [
    {
      "id": "pmd",
      "version": "2.0.0",
      "name": "Clases sobrecargadas",
      "description": "Evalúa si las clases tienen demasiadas responsabilidades midiendo la cantidad de métodos y líneas de código.",
      "supported_languages": [
        "java"
      ],
      "parameters": [
        {
          "name": "max_methods",
          "display_name": "Límite de métodos",
          "type": "integer",
          "description": "Cantidad máxima de métodos permitidos por clase",
          "min": 1,
          "max": 1000,
          "default_value": 20
        },
        {
          "name": "max_class_lines",
          "display_name": "Límite de líneas de clase",
          "type": "integer",
          "description": "Cantidad máxima de líneas de código permitidas en el cuerpo de una clase",
          "min": 1,
          "max": 100000,
          "default_value": 300
        }
      ]
    }
  ]
}
```

#### `POST /api/sandbox/grading/tools/validate`

Permite validar en seco la combinación de herramienta, versión, lenguaje y parámetros sin ejecutar contenedores,
descargar código ni consumir cupo (D56). Siempre responde HTTP `200` indicando `valid: true/false` y los mensajes
descriptivos en `errors[]`.

Request de ejemplo:
```json
{
  "tool": "pmd",
  "version": "2.0.0",
  "language": "java",
  "parameters": {
    "max_methods": 25,
    "max_class_lines": 400
  }
}
```

Resultados de validación:
1. **Configuración válida:** `{"valid": true, "errors": []}`.
2. **Herramienta desconocida:** `{"valid": false, "errors": ["La herramienta 'xyz' no existe en el catálogo."]}`.
3. **Lenguaje no aplicable:** `{"valid": false, "errors": ["La herramienta 'pmd' no aplica al lenguaje 'python'."]}`.
4. **Parámetro fuera de rango:** `{"valid": false, "errors": ["El parámetro 'max_methods' debe estar entre 1 y 1000."]}`.

#### Desenlace en ejecución: `NOT_APPLICABLE` (D51, HU-12.3-T4)

Cuando una entrega se ejecuta con una herramienta válida pero la entrega carece del código aplicable (por ejemplo,
una entrega sin archivos `.java` evaluada con la herramienta Java `pmd`), el corrector no genera un fallo técnico
ni una falla de infraestructura (`INTERNAL_ERROR`), sino que reporta `outcome = "NOT_APPLICABLE"`.
En este estado, `score_ratio` es `null`, no hay objeto `failure` de error técnico, y el evento `ExecutionCompleted`
se publica con dicho desenlace para que el Motor de Desafíos pueda redistribuir el puntaje de la evaluación.

## 3. La entrada: `repo + sha`

El request indica **dónde está** el código y los tests, no los trae: el código del alumno como
`source` (`repo + sha`) y los tests privados como `tests` (`repo + sha + path`). La `api` los guarda
en un `grading_job` y el coordinador (HU-2.3) los descarga de GitHub al despachar. Mismo `repo + sha`,
mismo resultado.

```json
{
  "profile_id": "java21-junit",
  "student_id": "s-123",
  "course_id": "c-45",
  "attempt_id": "att-1",
  "source": { "repo": "tpi-org/alumno-123-ej4", "sha": "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132" },
  "tests": { "repo": "tpi-org/private-tests", "sha": "8b7d1a2e3f4c5b6a7988976655443322110ffeed", "path": "challenges/ej4" }
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `profile_id` | Sí | No vacío. Identificador de un perfil activo del catálogo (§2.5 y §2.6, ej. `java21-junit`; un perfil inexistente o inactivo da `422 SANDBOX_UNSUPPORTED_LANGUAGE`, §4) |
| `student_id`, `course_id` | Sí | No vacíos; correlación opaca: la `api` los persiste y los indexa, no valida su dominio |
| `attempt_id` | Sí | No vacío, hasta 100 caracteres (esquema V13). Junto con `source.sha` es la clave de idempotencia (§5) |
| `evaluation_ref` | No | Texto opaco que genera quien pide la evaluación (D34, D49): 1 a 100 caracteres, solo letras, dígitos, `.`, `_`, `:` y `-`; único por entrega. Una misma entrega admite un job por referencia (§5). Sin el header `Idempotency-Key`, hace de clave. No se devuelve en la respuesta |
| `publication_id` | No | `publication_id` de la publicación congelada de Practical que se corrige: UUID en minúscula. Va junto con `publication_revision` o no va (uno solo es `400 VALIDATION_ERROR`). Se guarda en `grading_job.publication_id` (V51) y no se devuelve en la respuesta. Un pedido sin estos campos se comporta como siempre |
| `publication_revision` | No | `publication_revision` de esa publicación: SHA-256 en hexadecimal minúscula (64 caracteres). Va junto con `publication_id`; se guarda en `grading_job.publication_revision` (V51) |
| `source.repo`, `tests.repo` | Sí | `owner/nombre`, sin esquema ni espacios, hasta 200 caracteres |
| `source.sha`, `tests.sha` | Sí | 40 hexadecimales en minúscula |
| `tests.path` | Sí | Ruta relativa, hasta 256 caracteres (tope del agente y del runner, issue 240), solo letras, dígitos, `.`, `_`, `-` y `/` como separador; sin `..`, sin segmentos `.` (como `./tests` o `a/./b`), sin barra inicial ni metacaracteres de shell (lista blanca, revisión del PR 175) |

El request no propone límites de recursos: CPU, memoria y timeouts viven en el perfil elegido, no
en el request (D18, [`03-aislamiento.md`](./03-aislamiento.md) §4). Pedir un perfil es elegir de un
catálogo cerrado, no llenar un formulario de recursos.

`student_id` cumple además un segundo rol: es la clave con la que se cuenta el tope de entregas
simultáneas en vuelo del alumno (§4). El header `Idempotency-Key` es obligatorio en todo `POST`, salvo que el cuerpo traiga `evaluation_ref` (§5).

---

## 4. Validaciones y errores

La `api` valida antes de escribir en la base. Cada paso previene un costo concreto y corta el
request tan pronto como algo falla:

| Orden | Validación | Qué previene | Código |
|---|---|---|---|
| 1 | El cuerpo es JSON válido, sin claves desconocidas (incluida la retirada `files`), cada campo cumple su formato (§3, incluido `evaluation_ref`) y el header `Idempotency-Key`, cuando viene, no supera los 100 caracteres del esquema (varchar(100)) | Persistir una entrega que el coordinador nunca podría descargar o una clave que la base no puede guardar | `400 VALIDATION_ERROR` (`400 BAD_REQUEST` si el cuerpo no se puede leer) |
| 2 | Viene el header `Idempotency-Key` o, en su defecto, `evaluation_ref` | Aceptar una entrega que después no se puede reintentar de forma segura | `422 SANDBOX_MISSING_IDEMPOTENCY_KEY` |
| 3 | Si la `Idempotency-Key` ya existe: mismo contenido devuelve la ejecución original, contenido distinto es conflicto (§5). Se resuelve antes de los topes, para que un reintento siempre tenga respuesta | Que un reintento consuma otro intento del alumno | `202` original o `409 SANDBOX_IDEMPOTENCY_CONFLICT` |
| 4 | Si el par `(attempt_id, source.sha)` (con `evaluation_ref`, la terna `(attempt_id, source.sha, evaluation_ref)`) ya tiene job: mismo alumno y mismo contenido devuelve la ejecución original; otro alumno u otro contenido es conflicto (§5). Se resuelve antes de los topes: el reintento de un par ya aceptado nunca se bloquea por un límite (issue #214, pt. 3) | Que un reintento cree un segundo job, y que un alumno lea la ejecución de otro | `202` original o `409 SANDBOX_IDEMPOTENCY_CONFLICT` |
| 5 | El `profile_id` pertenece al catálogo (`ProfileCatalog`) | Aceptar una entrega que ninguna imagen puede correr | `422 SANDBOX_UNSUPPORTED_LANGUAGE` |
| 6 | El alumno no supera su tope de entregas distintas en vuelo (pares `(attempt_id, source_sha)` con jobs en `PENDING`, `DISPATCHED` o `RUNNING` y `NOT is_dry_run`) (`StudentExecutionLimitPolicy`, configurable, default **3**, T-01-14, HU-12.1-T3) | Que un alumno acapare la capacidad mandando múltiples entregas a la vez. Evaluaciones adicionales de una entrega ya en vuelo no consumen cupo adicional | `429 SANDBOX_STUDENT_LIMIT_EXCEEDED` + `Retry-After` |
| 7 | La cantidad de ejecuciones en `QUEUED` no alcanzó la profundidad máxima de cola (`QueueDepthPolicy`) | Aceptar trabajo que no se va a poder atender | `429 SANDBOX_QUEUE_FULL` + `Retry-After` |

Los pasos 5, 6 y 7 los aplica `SourceAdmissionGuard` (HU-1.1-T3, PR 213, HU-12.1-T3). El conteo del paso 6 corre
bajo un lock transaccional por alumno (PR 216, issue 214): sin él, varios pedidos concurrentes del
mismo alumno con claves distintas leían el mismo conteo y pasaban todos.

**Consecuencia del orden (issue #214, pt. 3).** Un reintento del mismo par con una `Idempotency-Key`
nueva no pasa por los topes: el replay por par (paso 4) corre antes de la admisión (pasos 5, 6 y 7),
así que devuelve la ejecución original aun con el alumno en su tope o la cola llena.

Estos pasos son los de `POST /executions`. El dry-run tiene los suyos (§2.9): no lleva
`Idempotency-Key` ni pasa por los topes del alumno y de la cola.

Los pasos de bundle (estructura, base64, tamaño, rutas, contenido mínimo, paquete reservado) se
retiraron con el camino `files[]`: ya no hay contenido que validar en el request, el código se
descarga de GitHub después.

El catálogo de códigos es cerrado y coincide con el enum `ErrorCode` y con `06-api.openapi.yaml`
(`ErrorCatalogContractTest` falla si se separan). Sigue el contrato común de errores de la plataforma
(issue #287): prefijo `SANDBOX_` en los códigos de negocio, genéricos compartidos (los mismos en los
13 servicios) para la capa HTTP. Un código nunca se renombra ni se reutiliza.

| Código | Status | Cuándo | `params` |
|---|---|---|---|
| `SANDBOX_UNSUPPORTED_LANGUAGE` | `422` | El perfil no pertenece al catálogo | `profileId`; `field` en el dry-run (§2.9) |
| `SANDBOX_MISSING_IDEMPOTENCY_KEY` | `422` | Falta el header `Idempotency-Key` | — |
| `SANDBOX_IDEMPOTENCY_CONFLICT` | `409` | Misma clave (o mismo par), contenido distinto | — |
| `SANDBOX_QUEUE_FULL` | `429` | Profundidad máxima de cola alcanzada; header `Retry-After` en segundos | `retryAfterSeconds` |
| `SANDBOX_STUDENT_LIMIT_EXCEEDED` | `429` | Tope de entregas simultáneas en vuelo del alumno alcanzado; header `Retry-After` en segundos (issue #387, HU-12.1-T3) | `in_flight`, `limit`, `retryAfterSeconds` |
| `SANDBOX_EXECUTION_NOT_FOUND` | `404` | El `execution_id` consultado no existe o no es un UUID | `executionId` |
| `SANDBOX_DRY_RUN_NOT_FOUND` | `404` | El `dry_run_id` consultado no existe, no es un UUID, es de una entrega real o pertenece a otro docente (§2.9) | `dryRunId` |
| `SANDBOX_EXECUTION_NOT_REGRADABLE` | `409` | La ejecución que se quiere volver a correr no está en `INTERNAL_ERROR` (incluye una que ya está en cola o corriendo por un re-run anterior) o falló por una causa no reintentable como `invalid_grading_config` (§2.13) | `executionId` |
| `SANDBOX_TOKEN_EXPIRED`, `SANDBOX_INVALID_TOKEN`, `SANDBOX_TOKEN_ALREADY_USED`, `SANDBOX_UNKNOWN_KEY_ID` | `401` | Rechazos del token del agente (§2.4) | — |
| `RATE_LIMITED` | `429` | Un job del agente pasó su tope de requests; header `Retry-After` | `retryAfterSeconds` |
| `SANDBOX_GRADING_JOB_NOT_FOUND` | `404` | El job de corrección no existe. Excepción: la entrega del resultado responde `409` (ver la fila siguiente) | `jobId` |
| `SANDBOX_JOB_ALREADY_CLAIMED`, `SANDBOX_JOB_NOT_SERVABLE`, `SANDBOX_STALE_CLAIM` | `409` | El job no está disponible para esta corrida, no está en un estado servible, o no corre para esta corrida. En la entrega del resultado (`POST .../grading-jobs/{id}/result`), un job inexistente también es `SANDBOX_STALE_CLAIM`, con el mismo cuerpo que un job de otra corrida: la ruta da una sola respuesta para "el job no corre para esta corrida", exista o no (HU-3.1-T5; el manifiesto sí distingue `404` de `409`). Las validaciones del sobre van antes, en orden fijo, y no tocan la base: un sobre inválido o demasiado grande da su `400`/`413` aunque el job no exista | `jobId` |
| `JOB_NOT_READY` | `409` | El job todavía no está listo; el agente reintenta. **Única excepción al prefijo**: el grader-agent compara este valor exacto | `jobId` |
| `SANDBOX_MANIFEST_UNAVAILABLE` | `500` | El job no se puede corregir (sin manifiesto utilizable) | `jobId` |
| `SANDBOX_MANIFEST_VERSION_UNSUPPORTED` | `409` | El job necesita una versión de manifiesto (`schema_version: 2` composición, o `schema_version: 3` multi-componente, ver [composition-per-component](../../docs/app_doc/composition-per-component.md)) que el agente no anunció con el header `X-Agent-Capabilities: composition-v2`/`composition-v3` o que este despliegue no corrige. El job queda sin reclamar para un agente capaz; nunca es culpa del estudiante | `jobId` |
| `SANDBOX_STORED_CONFIG_UNREADABLE` | `500` | La configuración de corrección guardada del job no se puede leer o parsear | `jobId` |
| `SANDBOX_RESULT_LENGTH_REQUIRED`, `SANDBOX_RESULT_BODY_INCOMPLETE`, `SANDBOX_RESULT_INVALID` | `400` | El resultado no declara `Content-Length`, llega incompleto o no es un objeto JSON. Un objeto JSON que no cumple el contrato de composición (v2) no es `400`: se acepta y el job cierra como `INFRA_ERROR` con causa `results_invalid` (`INTERNAL_ERROR` público, sin puntaje), nunca queda `RUNNING` | — |
| `SANDBOX_RESULT_TOO_LARGE` | `413` | El resultado supera el máximo | `max` |
| `SANDBOX_RESULT_JOB_MISMATCH` | `400` | El `job_id` del resultado no es el de la ruta | `jobId` |
| `SANDBOX_PROFILE_NOT_FOUND` | `404` | El perfil no existe en el catálogo (§2.6) | `profileId` |
| `SANDBOX_PROFILE_ALREADY_EXISTS` | `409` | Ya existe un perfil en el catálogo con ese identificador (§2.6) | `profileId` |
| `SANDBOX_PROFILE_IN_USE` | `409` | El intento de desactivar un perfil o bajar sus topes máximos entra en conflicto con jobs en curso (`DISPATCHED` o `RUNNING`) (§2.6) | `profileId` |
| `SANDBOX_PROFILE_INVALID` | `422` | El cuerpo viola una regla o invariante de dominio de `GradingProfile` (§2.6) | `field` (lista estable en §2.6) |
| `SANDBOX_INVALID_GRADING_CONFIG` | `422` | El `grading.yml` borrador no pasa la validación del despacho. En `POST /grading/config/validate` (HU-8.3-T2/T3) `detail` es fijo y `errors[]` trae hasta 50 errores, cada uno con `field` (ruta en el YAML, por ejemplo `suites[1].points`) y `params.rule`; en `POST /executions/dry-run` (HU-9.2) `detail` es la primera violación | `errorCount` (validate); `field`, `suite_id` (dry-run) |
| `SANDBOX_PIPELINE_TARGET_NOT_FOUND` | `404` | El destino de ejecución solicitado no existe (§2.7) | `targetId` |
| `SANDBOX_PIPELINE_TARGET_NAME_TAKEN` | `409` | Ya existe un destino de ejecución con ese nombre (sin distinguir mayúsculas/minúsculas) (§2.7) | — |
| `SANDBOX_PIPELINE_TARGET_DEFAULT_PROTECTED` | `409` | Se intenta desactivar (`active: false`) o eliminar (`DELETE`) el destino marcado como `is_default = true` (§2.7) | `targetId` |
| `SANDBOX_PIPELINE_TARGET_IN_USE` | `409` | El destino está referenciado y no puede eliminarse (§2.7) | `targetId` |
| `SANDBOX_PIPELINE_TARGET_CONFLICT` | `409` | Carrera concurrente al conmutar el destino por defecto (§2.7) | — |
| `SANDBOX_PIPELINE_TARGET_INVALID` | `422` | El destino viola una regla de negocio (`workflow` sin `.yml`/`.yaml`, `base_url` no nulo en `GITHUB_ACTIONS`, `ref` con `refs/`, prefijo de `credential_ref` no permitido o promoción de inactivo a default) (§2.7) | — |
| `SANDBOX_PIPELINE_TARGET_KIND_UNSUPPORTED` | `422` | El `kind` no está soportado para despacho (hoy: `{GITHUB_ACTIONS, JENKINS}`; cualquier otro valor se rechaza) (§2.7) | `kind` |
| `SANDBOX_TARGET_ASSIGNMENT_LOCKED` | `409` | El desafío ya tiene entregas reales (`is_dry_run = false`) y se intentó cambiar o quitar su destino de pipeline (§2.8, HU-10.3) | — |
| `SANDBOX_TARGET_NOT_ASSIGNABLE` | `422` | El `target_id` pedido no existe o está inactivo (§2.8, HU-10.3) | — |
| `SANDBOX_PIPELINE_TARGET_UNAVAILABLE` | `503` | No hay destino asignado ni target por defecto activo para resolver el destino efectivo (§2.8, HU-10.3) | — |
| `SANDBOX_DRY_RUN_RATE_LIMITED` | `429` | Se superó el tope de dry-runs por ventana configurada (1 hora por defecto) para el desafío; header `Retry-After` en segundos (§2.9, HU-9.4) | `retryAfterSeconds` |
| `SANDBOX_DRY_RUN_IN_PROGRESS` | `429` | Ya existe un dry-run en curso para el desafío; header `Retry-After` en segundos (§2.9, HU-9.4) | `retryAfterSeconds` |
| `VALIDATION_ERROR` | `400` | Campos, headers o parámetros inválidos o faltantes; `errors[]` dice cuáles | — |
| `BAD_REQUEST` | `400` | El cuerpo no se puede leer (JSON mal formado, clave desconocida), o cualquier otro 4xx sin código propio | — |
| `UNAUTHENTICATED` | `401` | Request sin identidad | — |
| `FORBIDDEN` | `403` | La identidad no puede hacer la acción | — |
| `ROUTE_NOT_FOUND` | `404` | Ruta inexistente | — |
| `METHOD_NOT_ALLOWED` | `405` | Verbo no soportado; header `Allow` | `method`, `allowed` |
| `NOT_ACCEPTABLE`, `UNSUPPORTED_MEDIA_TYPE`, `PAYLOAD_TOO_LARGE`, `CONFLICT`, `TIMEOUT` | `406`, `415`, `413`, `409`, `408` | Errores HTTP con solo un status | — |
| `SERVICE_UNAVAILABLE` | `503` | Una dependencia no responde (las claves OIDC de GitHub, en las rutas del agente) | `dependency` |
| `INTERNAL_ERROR` | `500` | Falla no prevista; la respuesta nunca dice por qué | — |

`LIMITS_OUT_OF_RANGE`, `UNKNOWN_SUITE_VERSION` y `EXECUTION_NOT_CANCELABLE`, reservados por HU-03,
salieron del catálogo con el issue #287: nunca se emitieron, y el contrato no admite códigos que el
servicio no emite. Si alguno se implementa, entra como `SANDBOX_*`.

Todos los errores usan `application/problem+json` conforme a RFC 9457, con los campos estándar
(`type`, `title`, `status`, `detail`, `instance`) más la extensión `code` (D25), que es el campo
que T05 usa para decidir qué mostrarle al alumno. Los mensajes de error no exponen detalle interno
de la implementación que pueda usarse para evadir una validación.

Desde el issue #287 (contrato común de errores de la plataforma) toda respuesta de error trae además:

- `params`: los datos variables del error, con nombre en camelCase, en vez de concatenarlos en el
  `detail` (la tabla de arriba dice cuáles lleva cada código). Objeto vacío si no hay datos.
- `errors`: en un `VALIDATION_ERROR`, un `{field, code, params}` por campo
  inválido, con el nombre JSON del campo (`profile_id`, `source.repo`) o del header
  (`Idempotency-Key`) y un código `VALIDATION_*` (`REQUIRED`, `TOO_LONG` con `max`, `INVALID_FORMAT`…).
  Nunca trae el valor recibido. También lo usa el `422 SANDBOX_INVALID_GRADING_CONFIG` de
  `POST /grading/config/validate`, con un elemento por error del `grading.yml` y la ruta en el YAML
  como `field` (§2.10). Vacío en cualquier otro error.
- `timestamp`: el instante del error en UTC, en segundos enteros (`2026-10-12T15:04:05Z`).

El conjunto de códigos es cerrado (`ErrorCode`): un error que solo tiene status (los de Spring, o un
`sendError` del contenedor despachado a `/error`) toma el código de su status, y uno sin código
propio cae en `BAD_REQUEST` o `INTERNAL_ERROR` según su clase. Hasta el issue #287 los códigos no
tenían prefijo y los genéricos tenían nombres propios (`NOT_AUTHENTICATED`, `ACCESS_DENIED`,
`INVALID_REQUEST_BODY`, `NOT_FOUND`, `JWKS_UNAVAILABLE`); ningún consumidor comparaba esos valores salvo
`JOB_NOT_READY`, que por eso no cambió.

---

## 5. Idempotencia

La `Idempotency-Key` es obligatoria en todo `POST /api/sandbox/executions`, con la forma natural
`submissionId:attemptNumber`. Hay dos mecanismos, que se resuelven en este orden, bajo un lock
transaccional por `(attempt_id, source.sha)` para que dos requests concurrentes del mismo par no
dupliquen el job (HU-1.1-T4). Ambos corren ANTES de los límites de admisión (§4): una entrega ya
aceptada — por clave o por par — nunca se bloquea por un tope, incluso re-subida con una clave
nueva (issue #214, pt. 3); los límites solo se aplican a pares nuevos.

| Situación | Respuesta |
|---|---|
| Header ausente y sin `evaluation_ref` | `422 SANDBOX_MISSING_IDEMPOTENCY_KEY` |
| Header ausente (o en blanco) y con `evaluation_ref` | Se usa como `Idempotency-Key` una clave derivada de la entrega y la referencia (`eval:` + SHA-256 de `attempt_id`, `source.sha` y `evaluation_ref`), así la misma referencia en otra entrega no choca (D49) |
| Clave repetida, mismo contenido | `202` con el `execution_id` de la ejecución original — reintentar es seguro |
| Clave repetida, contenido distinto | `409 SANDBOX_IDEMPOTENCY_CONFLICT` |
| Clave nueva, par `(attempt_id, source.sha)` ya registrado, mismo alumno y mismo contenido | `202` con el `execution_id` de la ejecución original |
| Clave nueva, par ya registrado, otro alumno u otro contenido | `409 SANDBOX_IDEMPOTENCY_CONFLICT` |
| Con `evaluation_ref`: terna `(attempt_id, source.sha, evaluation_ref)` ya registrada, mismo alumno y mismo contenido | `202` con el `execution_id` original, aunque cambie la `Idempotency-Key` |
| Con `evaluation_ref`: la misma terna con otro contenido | `409 SANDBOX_IDEMPOTENCY_CONFLICT` |
| Con otra `evaluation_ref` sobre la misma entrega | `202` con un job y un `execution_id` nuevos (HU-12.2-T2) |

En los dos casos de `202` la respuesta lleva el estado real de la ejecución, no siempre `QUEUED`.

Así se piden tests y análisis de una misma entrega (HU-12.3-T3): una evaluación por `evaluation_ref`
(por ejemplo `tests` y `analysis:pmd`), cada una con su `profile_id` y su `tests.path`, donde vive su
propio `grading.yml`. Cada una es un job y una ejecución, con su resultado y su evento. Un mismo
`grading.yml` nunca combina las dos (§2.10).

La búsqueda del par y el alta del job corren bajo un lock transaccional por `(attempt_id,
source.sha)`, para que dos requests concurrentes del mismo par no dupliquen el job. La migración V17
agrega además un índice único sobre ese par en `grading_job`, como última defensa. V43 lo parte en dos
parciales de jobs reales (`NOT is_dry_run`): `(attempt_id, source_sha) WHERE evaluation_ref IS NULL`, que
es el de siempre, y `(attempt_id, source_sha, evaluation_ref) WHERE evaluation_ref IS NOT NULL`
(`grading_job.evaluation_ref`, `varchar(100)`, nulo en los jobs previos y en los pedidos sin referencia).
El lock sigue siendo por entrega; un pedido sin referencia no reutiliza el job de una referencia.

"Mismo contenido" se resuelve comparando una huella SHA-256 de `profile_id`, `student_id`,
`course_id`, `attempt_id`, `source`, `tests` y, si viene, `evaluation_ref` contra la que se persistió con la clave original
(`executions.request_fingerprint`).

La restricción de unicidad sobre la clave de idempotencia en la base de datos es la última
defensa ante dos requests concurrentes con la misma clave: el `INSERT` usa `ON CONFLICT DO NOTHING`
y, si pierde la carrera, la `api` relee la fila ganadora y responde en consecuencia, sin dejar dos
filas.

La idempotencia en la entrada es la contraparte obligatoria del outbox transaccional (§6): el
outbox garantiza entrega *at-least-once*, no *exactly-once*, y sin una clave de idempotencia
un reintento de red de T05 dispararía una segunda corrección y le consumiría un intento al alumno
por un problema de transporte, no de su entrega.

---

## 6. Outbox y relay

### El problema

Terminar una corrección implica dos escrituras en dos sistemas distintos: anotar el estado terminal
en Postgres y avisar por Kafka con `ExecutionCompleted`. No existe una transacción común entre
ambos sistemas, y cualquier orden que se elija deja una ventana en la que el proceso puede morir
entre una escritura y la otra: si se anota primero, el aviso se pierde; si se avisa primero, el aviso
puede describir un estado que no llegó a existir. Ese hueco es una propiedad del problema —la doble
escritura, *dual write*— y no un descuido de implementación: tampoco lo cierra reintentar el aviso,
porque el reintento muere con el mismo proceso que se murió.

### La solución: outbox transaccional

La `api` convierte las dos escrituras en dos lugares en dos escrituras en el mismo lugar: en la
misma transacción de Postgres en la que escribe el estado terminal del job, inserta una fila más
en la tabla `outbox_messages` (`ExecutionCompletedOutboxPublisher`), que es literalmente una bandeja
de salida de mensajes pendientes de publicar. Postgres garantiza que las filas se escriben juntas o
ninguna se escribe, así que el problema de la doble escritura desaparece dentro de la base — se
traslada a una publicación posterior, que sí puede fallar y reintentarse sin perder nada, porque la
fila sigue ahí. Quien escribe la fila no publica: el caso de uso queda ignorante de que existe un
broker.

### El relay

El **relay** (`OutboxRelay`) es el proceso que lee la tabla `outbox_messages` y publica lo
pendiente. Corre solo en la `api` (D2).

El relay lee con `FOR UPDATE SKIP LOCKED`, ordena por `created_at` y marca `published_at` junto con `status = 'PUBLISHED'` solo después
de la confirmación del publicador (*publisher confirm* de Kafka, `app.kafka.publisher.confirm-timeout-ms`),
nunca al simple retorno de la llamada de envío: un envío puede volver sin garantizar que el broker
realmente lo recibió, y marcar como publicado algo que el broker pudo haber descartado rompería la
garantía.

El relay publica un solo tipo de mensaje, `ExecutionCompleted`, al bus de eventos de la plataforma
(`sandbox.events`). La consulta del repositorio filtra por ese tipo (`type = 'ExecutionCompleted'`).

**Filas históricas `WorkRequested`.** Antes del retiro de RabbitMQ (issue 205), aceptar una entrega
`files[]` escribía una fila `WorkRequested` que el relay mandaba a la cola de trabajo. Las que
hayan quedado pendientes (`published_at IS NULL`) no se publican, no se marcan y no se reintentan en
cada ciclo: la consulta no las devuelve y quedan en la tabla. Si alguna llegara al relay igual, se
omite sin romper el lote (`OutboxRelayTest`). Borrarlas es una decisión de limpieza posterior y no
requiere migración inmediata.

### Por qué no se pierde nada

El relay puede morir en cualquier punto de su ciclo (leer, publicar, recibir confirmación, marcar
publicado con fecha y estado `PUBLISHED`), y en ningún caso se pierde un mensaje: si murió antes de marcar `published_at`, el
próximo ciclo lo vuelve a publicar. La consecuencia es que un mensaje puede publicarse **más de
una vez** — el outbox garantiza entrega *at-least-once*, no *exactly-once* — y ese es exactamente
el motivo por el que los consumidores deduplican por `event_id` y la idempotencia en la entrada (§5)
no es opcional.

Con Kafka caído, la `api` sigue aceptando entregas con `202` y el outbox retiene lo pendiente;
cuando el bus vuelve, el relay publica todo lo acumulado. Ninguna notificación se pierde por una
caída del broker.

### Cuarentena persistente de filas venenosas (issue #397)

Cuando un mensaje de outbox falla de forma repetida por un problema de **contrato** (el payload no se puede deserializar o no trae `data.executionId`), cada intento incrementa el contador `attempts` y registra el mensaje de error en `last_error`. Si alcanza el límite configurado por `app.outbox.relay.max-attempts` (default 5), transiciona a `status = 'QUARANTINED'` y fija `quarantined_at`. Los fallos transitorios no cuentan para ese límite (siguiente sección).

A diferencia de la cuarentena en memoria previa (#305), este estado es persistente en PostgreSQL: sobrevive a reinicios del servicio. La consulta de pendientes del relay (`findPendingOrderedByCreatedAtSkipLocked`) filtra `status != 'QUARANTINED'` mediante el índice parcial `idx_outbox_messages_pending`, evitando que las filas en cuarentena consuman cupos del lote o retrasen a las filas sanas.

### Fallos transitorios y reintento con espera (issue #563)

El relay separa dos clases de fallo:

| Clase | Qué es | Qué hace el relay |
|---|---|---|
| **Transitoria** | `publishAndConfirm` devuelve `false` (timeout de confirmación, broker caído, red), el publicador lanza una excepción, o la base falla al marcar `published_at` | La fila sigue `PENDING`, suma `transient_failures`, guarda `last_error` y fija `next_retry_at = ahora + espera`. **No** suma `attempts` ni llega nunca a `QUARANTINED` |
| **Contrato** | Payload no deserializable, sin `data.executionId`, o que no se puede armar como sobre de plataforma | Suma `attempts`; al llegar a `app.outbox.relay.max-attempts` pasa a `QUARANTINED` |

La espera es exponencial: `retry-initial-delay-ms * 2^(n-1)` con tope `retry-max-delay-ms`, donde `n` es `transient_failures`. Con los defaults (5 s y 5 min) un corte de 20 s de Kafka se absorbe con tres reintentos (5, 10 y 20 s) y uno largo reintenta cada 5 min. La consulta de pendientes del relay suma `AND (next_retry_at IS NULL OR next_retry_at <= :now)`, donde `:now` es el instante del `Clock` de la aplicación (el mismo con que se calcula `next_retry_at`, no el `now()` de Postgres), así que una fila en espera no ocupa lugar en el lote ni vuelve a golpear al broker antes de tiempo. Al publicarse, `next_retry_at` vuelve a nulo.

| Propiedad | Default | Efecto |
|---|---|---|
| `app.outbox.relay.max-attempts` | `5` | Fallos de **contrato** antes de la cuarentena |
| `app.outbox.relay.retry-initial-delay-ms` | `5000` | Espera tras el primer fallo transitorio |
| `app.outbox.relay.retry-max-delay-ms` | `300000` | Tope de la espera entre reintentos |

El publicador de Kafka no expone la causa del fallo, así que un error permanente del lado del broker (por ejemplo un mensaje demasiado grande) también se trata como transitorio: la fila reintenta cada `retry-max-delay-ms` y queda a la vista en `outbox.messages.retrying` y `last_error`.

#### Re-drive de filas en cuarentena

`QUARANTINED` ya no es un callejón sin salida. El puerto `OutboxRedrive` (adaptador `OutboxRedriveAdapter`) devuelve filas a `PENDING` con `attempts = 0`, `transient_failures = 0`, `quarantined_at` y `next_retry_at` en nulo, y conserva `last_error` como rastro de auditoría. Solo toca filas que estén en `QUARANTINED`:

- `redriveById(UUID id)`: una fila; devuelve `false` si no existe o está en otro estado.
- `redriveQuarantinedBetween(Instant from, Instant toExclusive)`: las puestas en cuarentena en `[from, to)` según `quarantined_at`.

No hay endpoint HTTP a propósito: es una operación rara de operadores con acceso a la base y un endpoint ampliaría el contrato público (OpenAPI, `swagger.json`). Quien opere directamente sobre la base puede usar el mismo reseteo en SQL:

```sql
-- por id
UPDATE outbox_messages
   SET status = 'PENDING', attempts = 0, transient_failures = 0,
       quarantined_at = NULL, next_retry_at = NULL
 WHERE id = :id AND status = 'QUARANTINED';

-- por rango de fechas de cuarentena
UPDATE outbox_messages
   SET status = 'PENDING', attempts = 0, transient_failures = 0,
       quarantined_at = NULL, next_retry_at = NULL
 WHERE status = 'QUARANTINED'
   AND quarantined_at >= :desde AND quarantined_at < :hasta;
```

Antes de reenviar conviene mirar `last_error`: una fila con el payload realmente roto vuelve a cuarentena tras `max-attempts`. El consumidor deduplica por `event_id`, así que reenviar una fila que ya había llegado es inocuo (entrega at-least-once, arriba).

### Profundidad de cola y purga

`SANDBOX_QUEUE_FULL` se calcula contando las ejecuciones en estado `QUEUED` (`QueueDepthPolicy`), **antes** de
crear la ejecución — si el tope ya se alcanzó, el `POST` responde `429` sin persistir nada. Hoy esa
validación no está enganchada al camino `repo + sha` (§4). La purga de filas de outbox ya
publicadas por antigüedad es responsabilidad de la `api`, ejecutada periódicamente por `RetentionSweeper`
según `app.retention.outbox-duration` (default 30 días, issue #398).

---

## 7. Modelo de datos

La `api` es dueña del esquema completo, incluidas sus migraciones. Hay tres grupos de tablas: la
ejecución (`executions`), el job de corrección (`grading_job`, HU-2.1) y el outbox
(`outbox_messages`). La tabla `execution_files` y las filas históricas de `executions` se conservan
para que las ejecuciones antiguas sigan siendo legibles; nada nuevo escribe en `execution_files`.

### Flujo transaccional

1. La `api` valida el request (§4).
2. En una única transacción, `acceptSource` inserta la ejecución en `QUEUED` y su `grading_job`
   en `PENDING` (HU-1.1-T3).
3. El coordinador (HU-2.3) toma el job, descarga el código y los tests de GitHub y despacha la
   corrida a GitHub Actions.
4. Al cerrar la ejecución (`ExecutionCloserAdapter.closeByJob`, transaccional) se escribe el
   estado terminal y, en la misma transacción, la fila de outbox de `ExecutionCompleted` en estado `PENDING`.
5. El relay publica ese evento a Kafka y tras confirmación marca `published_at` y `status = 'PUBLISHED'` (§6).

### Tabla lógica `execution`

| Campo lógico | Regla |
|---|---|
| `execution_id` | Identificador único devuelto a T05 y usado para correlación interna. Tipo físico: pendiente. |
| `idempotency_key` | Obligatorio y único; representa `submissionId:attemptNumber`. |
| `request_fingerprint` | Huella del contenido usada para distinguir un reintento seguro de `SANDBOX_IDEMPOTENCY_CONFLICT`. SHA-256 sobre los campos del pedido, cada uno con su longitud como prefijo (§5). |
| `profile_id` | Identificador del perfil del catálogo (§2.5 y §2.6, ej. `java21-junit`). |
| `student_id` | Correlación opaca y clave para contar ejecuciones simultáneas en `QUEUED` o `RUNNING`. |
| `course_id` | Correlación opaca; el sandbox no valida su dominio. |
| `status` | Uno de los seis estados técnicos. |
| `stdout` | Salida estándar cruda, con tope de 65.536 bytes. Representación física pendiente. |
| `stderr` | Salida de error cruda, con tope de 65.536 bytes. Representación física pendiente. |
| `reports` | Solo en ejecuciones históricas (`files[]`). Reportes crudos de la herramienta; paquete total con tope de 8 MiB. Texto JSON: un arreglo con un objeto `{"name", "content"}` por archivo, con `content` en base64 estándar. `NULL` o `[]` si no hubo reportes. Si la columna está corrupta, la API responde `500` y registra exactamente un log `reports_column_corrupt executionId=... length=...` (nunca el contenido). Se repara por una persona con acceso a la base: pisa el valor (por ejemplo con `NULL`, que la API acepta como "sin reportes"). |
| `exit_code` | Código de salida crudo de la herramienta del perfil; nulo cuando la herramienta no llegó a correr. |
| marcas temporales | `created_at`; el job lleva las suyas (`claimed_at`, V15). |

Restricciones e índices obligatorios:

- Unicidad de `idempotency_key`, como defensa final ante solicitudes concurrentes (§5).
- Consulta eficiente por `execution_id`, para el polling de `GET /api/sandbox/executions/{id}`.
- Conteo eficiente de entregas distintas en vuelo por `student_id` sobre `grading_job` y `executions`, para `SANDBOX_STUDENT_LIMIT_EXCEEDED` (HU-12.1-T3).
- Conteo eficiente de `QUEUED`, para aplicar `SANDBOX_QUEUE_FULL` antes de persistir.
- Las transiciones del job son condicionales: un reintento nunca retrocede el estado ni pisa uno
  terminal.

### Tabla lógica `outbox`

| Campo lógico | Regla |
|---|---|
| `outbox_id` | Identificador de la fila; el relay las toma por `created_at`. |
| `execution_id` | Correlación con la ejecución (`aggregate_id`). |
| `message_type` | Hoy solo `ExecutionCompleted` (HU-10). Las filas históricas `WorkRequested` quedan sin publicar (§6). |
| `run_number` | Corrida de la ejecución que cerró: 0 la original, N el N-ésimo re-run del docente (V38, §2.13). |
| `payload` | Evento serializado (CloudEvents 1.0 interno, §2.1). |
| `status` | Estado de publicación: nace en `PENDING`, pasa a `PUBLISHED` tras la confirmación de Kafka (`markPublished`). Restringido por CHECK a `PENDING`, `PUBLISHED` y `QUARANTINED` (V30). |
| `created_at` | Momento de creación. |
| `published_at` | Nulo hasta que Kafka confirma la publicación. |
| `attempts` / `last_error` / `quarantined_at` | Fallos de contrato, último error y momento de la cuarentena (V36, issue #397). |
| `next_retry_at` / `transient_failures` | Próximo instante en que el relay puede volver a tomar la fila y fallos transitorios seguidos; no cuentan para la cuarentena (V37, issue #563). |

La purga de filas ya publicadas (`status = 'PUBLISHED'`) se realiza periódicamente por lotes mediante
`RetentionSweeper` y el puerto `OutboxCleaner` con una ventana configurable (`app.retention.outbox-duration`,
default 30 días, issue #398). Las filas pendientes y en cuarentena no se tocan.

Restricciones e índices:

- **Unicidad de `ExecutionCompleted` e idempotencia inmutable:** índice parcial único
  `uq_outbox_execution_completed_aggregate_type_run` sobre `(aggregate_id, type, run_number) WHERE type = 'ExecutionCompleted'`
  (V30 había reemplazado al de V11 para excluir la columna mutable `status`; V38 agrega la corrida, porque el
  índice de V30 sobre `(aggregate_id, type)` descartaba en silencio el evento de un re-run, §2.13). La inserción
  del evento de cierre en `ExecutionCompletedOutboxPublisher` utiliza
  `ON CONFLICT (aggregate_id, type, run_number) WHERE type = 'ExecutionCompleted' DO NOTHING`, garantizando que
  ningún reintento posterior a la publicación (`status = 'PUBLISHED'`) inserte una fila duplicada de la misma corrida.
- **Índice parcial de eventos pendientes:** `idx_outbox_messages_pending` sobre `(created_at, id) WHERE published_at IS NULL AND status != 'QUARANTINED'` (V36, issue #397). Acelera la selección ordenada por fecha de los mensajes pendientes descartando de inmediato las filas en cuarentena permanente.
- **Índice parcial de eventos publicados:** `idx_outbox_messages_published_at` sobre
  `(published_at) WHERE published_at IS NOT NULL` (V32, issue #398). Acelera la selección y purga
  por lotes de mensajes antiguos ya publicados sin penalizar las consultas del relay sobre mensajes pendientes.


### Columnas de reintento y re-ejecución (issue #555)

- `grading_job.infra_retry_count` (V38): reintentos automáticos desde `RUNNING` a `PENDING` (por un `INFRA_ERROR`
  del agente con causa reintentable o por timeout de `JobRunningTimeoutStep`); tope 1 (§2.13).
- `grading_job.regrade_count` (V38): re-runs pedidos por un docente sobre la misma fila; es el número de corrida de
  `ExecutionCompleted`. La fila no se duplica: `uq_grading_job_execution_id` y `uq_grading_job_source_pair` (V24)
  impiden un segundo job para el mismo intento y sha.
- `execution_regrade` (V38): `idempotency_key` (clave primaria), `execution_id`, `requested_by`, `created_at`.

### Columnas del dry-run en `grading_job` (HU-9.2-T1)

Un dry-run (§2.9) es una fila de `grading_job` con `is_dry_run = true` y **sin fila en
`executions`**. Así reutiliza el reclamo, el manifiesto, las rutas del agente, los watchdogs y la
retención del camino real. La migración `V24__add_dry_run_to_grading_job.sql` agrega:

| Columna | Tipo físico | Regla |
|---|---|---|
| `is_dry_run` | `BOOLEAN` | `NOT NULL DEFAULT FALSE`. Por el default, las filas que ya existían quedaron como jobs reales. |
| `draft_config` | `TEXT` | El `grading_config` del request, tal como llegó. El coordinador despacha con este borrador y no con el `grading.yml` del repo de tests. |
| `config_sha256` | `VARCHAR(64)` | SHA-256 en hexadecimal de los bytes UTF-8 de `draft_config`; el `GET` lo devuelve. |
| `requested_by` | `VARCHAR(100)` | `X-User-Id` del docente, para auditoría. |

En un dry-run, `execution_id` es el `dry_run_id` y `attempt_id` repite ese mismo valor.

Restricciones e índices:

- **`chk_grading_job_dry_run_columns`:** un dry-run exige `draft_config` y `config_sha256`; un job
  real los prohíbe, igual que `requested_by`:
  `(is_dry_run AND draft_config IS NOT NULL AND config_sha256 IS NOT NULL) OR (NOT is_dry_run AND
  draft_config IS NULL AND config_sha256 IS NULL AND requested_by IS NULL)`.
- **`uq_grading_job_source_pair` pasa a ser parcial:** V24 borra el índice único de V17 y lo recrea
  como `ON grading_job (attempt_id, source_sha) WHERE NOT is_dry_run`. Dos jobs reales no pueden
  compartir el par; dos dry-runs de la misma solución modelo sí. V43 (HU-12.2-T2) lo parte en dos
  índices parciales por `evaluation_ref` (§5).
- **`idx_grading_job_challenge`:** `ON grading_job (tests_repo, tests_path, is_dry_run, created_at)`.
  Lo usan el bloqueo de destino de HU-10.3 (§2.8) y los límites por desafío de HU-9.4.
- **Lecturas del camino real:** la lectura del job para `GET /executions/{id}` y la búsqueda de
  idempotencia por par filtran `is_dry_run = false`, así que un dry-run nunca aparece como entrega.

### Tabla lógica `pipeline_target` (HU-10.1-T1)

Creada en la migración `V25__create_pipeline_target.sql` para almacenar los destinos de ejecución remotos administrados por API (§2.7):

| Campo | Tipo físico | Regla |
|---|---|---|
| `id` | `BIGSERIAL` | `PRIMARY KEY`. Identificador numérico autogenerado. |
| `name` | `VARCHAR(100)` | `NOT NULL`. Nombre descriptivo del destino, único sin distinguir mayúsculas/minúsculas (`uq_pipeline_target_name`). |
| `kind` | `VARCHAR(20)` | `NOT NULL`. Tipo de motor de ejecución (`chk_pipeline_target_kind`: `'GITHUB_ACTIONS'` o `'JENKINS'`; `'LOCAL_DOCKER'` no es registrable). |
| `repo` | `VARCHAR(200)` | `NOT NULL`. Repositorio `owner/repo` del pipeline (en Jenkins identifica el carpeta/proyecto si aplica). |
| `workflow` | `VARCHAR(200)` | `NOT NULL`. Archivo de workflow (ej. `grade.yml` en `GITHUB_ACTIONS`, terminado en `.yml`/`.yaml`) o ruta del job. |
| `ref` | `VARCHAR(100)` | `NOT NULL DEFAULT 'main'`. Rama o referencia del workflow (ej. `main`, sin prefijo `refs/`). |
| `base_url` | `VARCHAR(300)` | `NULL`. URL base del servidor Jenkins; nulo en `GITHUB_ACTIONS` y obligatorio cuando `kind = 'JENKINS'` (`chk_pipeline_target_jenkins_url`). |
| `credential_ref` | `VARCHAR(100)` | `NOT NULL`. Referencia simbólica a la variable de entorno que contiene el secreto (`chk_pipeline_target_credential_ref`: `^env:[A-Z][A-Z0-9_]{2,63}$`). Nunca almacena el valor de la credencial. |
| `oidc_repository_id` | `VARCHAR(20)` | `NULL`. Identificador numérico `repository_id` esperado en el token OIDC de GitHub Actions (`^[0-9]{1,20}$`); `NULL` usa el fallback global `app.security.oidc.expected-repository-id` (HU-10.2-T3). |
| `oidc_repository_owner_id` | `VARCHAR(20)` | `NULL`. Identificador numérico `repository_owner_id` esperado en el token OIDC (`^[0-9]{1,20}$`); `NULL` usa `app.security.oidc.expected-repository-owner-id` (HU-10.2-T3). |
| `active` | `BOOLEAN` | `NOT NULL DEFAULT TRUE`. Indica si el destino está habilitado. |
| `is_default` | `BOOLEAN` | `NOT NULL DEFAULT FALSE`. Indica si es el destino por defecto. Un destino por defecto debe estar activo (`chk_pipeline_target_default_active`: `NOT is_default OR active`). |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | `NOT NULL DEFAULT CURRENT_TIMESTAMP`. Marca temporal de alta (solo lectura en la entidad). |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | `NOT NULL DEFAULT CURRENT_TIMESTAMP`. Marca temporal de última modificación. |
| `updated_by` | `VARCHAR(100)` | `NULL`. Identificador del administrador (`X-User-Id`) que realizó el último cambio; `NULL` en la semilla inicial. |

Restricciones e índices de `pipeline_target`:

- **Único destino por defecto (`uq_pipeline_target_default`):** índice único parcial `CREATE UNIQUE INDEX uq_pipeline_target_default ON pipeline_target (is_default) WHERE is_default`, que garantiza en el motor que a lo sumo una fila tenga `is_default = TRUE`.
- **Nombre único sin distinguir mayúsculas (`uq_pipeline_target_name`):** índice único funcional `CREATE UNIQUE INDEX uq_pipeline_target_name ON pipeline_target (lower(name))`.
- **Restricciones `CHECK`:**
  - `chk_pipeline_target_kind`: `kind IN ('GITHUB_ACTIONS', 'JENKINS')`.
  - `chk_pipeline_target_default_active`: `NOT is_default OR active`.
  - `chk_pipeline_target_jenkins_url`: `kind <> 'JENKINS' OR base_url IS NOT NULL`.
  - `chk_pipeline_target_credential_ref`: `credential_ref ~ '^env:[A-Z][A-Z0-9_]{2,63}$'`.
- **Semilla inicial (`V25__create_pipeline_target.sql`):** inserta el destino actual como única fila activa y por defecto (`name = 'GitHub Actions (default)'`, `kind = 'GITHUB_ACTIONS'`, `repo = 'usuario-demo/tpi-grading-pipeline'`, `workflow = 'grade.yml'`, `ref = 'main'`, `credential_ref = 'env:GITHUB_ACTIONS_TOKEN'`, `active = TRUE`, `is_default = TRUE`).

### Tabla lógica `challenge_target_assignment` (HU-10.3)

Almacena la asignación explícita de un destino de ejecución (`pipeline_target`) para un desafío específico determinado por la tupla `(tests_repo, tests_path)`. Si un desafío no cuenta con una fila en esta tabla, el despacho utiliza el destino predeterminado del sistema (`pipeline_target.is_default = true`).

| Campo lógico | Tipo físico | Regla |
|---|---|---|
| `tests_repo` | `VARCHAR(200)` | Repositorio de los tests privados en formato `owner/repo`, siempre en minúsculas (V39, #552). Parte de la clave primaria. |
| `tests_path` | `VARCHAR(500)` | Ruta relativa del archivo `grading.yml` dentro del repositorio de pruebas. Parte de la clave primaria. |
| `pipeline_target_id` | `BIGINT` | Identificador del destino asignado. Clave foránea referenciando `pipeline_target(id)` con regla `ON DELETE RESTRICT` para impedir la eliminación de destinos con asignaciones vigentes. |
| `assigned_by` | `VARCHAR(100)` | Nombre o identificador del actor autenticado (docente o admin) que realizó la asignación. |
| `assigned_at` | `TIMESTAMP WITH TIME ZONE` | Marca temporal UTC en la que se registró la asignación (por defecto `CURRENT_TIMESTAMP`). |

Restricciones e índices obligatorios:
- **Clave primaria compuesta:** `PRIMARY KEY (tests_repo, tests_path)`. Garantiza que cada desafío tenga a lo sumo una asignación explícita.
- **Índice referencial:** `idx_challenge_target_assignment_target ON challenge_target_assignment (pipeline_target_id)`. Optimiza las comprobaciones de integridad referencial y las búsquedas de desafíos vinculados a un destino.
- **Detección de bloqueo sobre `grading_job`:** Para evaluar la condición de bloqueo (`locked = true`), el servicio ejecuta una consulta de existencia sobre `grading_job` (`WHERE tests_repo = ? AND tests_path = ? AND is_dry_run = false`). Esta comprobación reutiliza el índice compuesto `idx_grading_job_challenge ON grading_job (tests_repo, tests_path, is_dry_run, created_at)` introducido en la migración V24 (HU-9.2-T1), garantizando una resolución en tiempo constante sin recorrer la tabla de ejecuciones.

### Transiciones

```text
QUEUED -> RUNNING -> COMPLETED
                  -> TIMEOUT
                  -> MEMORY_LIMIT
                  -> INTERNAL_ERROR

QUEUED -> INTERNAL_ERROR

INTERNAL_ERROR -> QUEUED   (re-run del docente, §2.13; vuelve a recorrer el camino de arriba)
```

No existen estados de negocio. En particular, el contenido del reporte no cambia `COMPLETED` a un
estado de éxito o fallo de la entrega: esa interpretación es de T05.

El camino `repo + sha` tiene su propia máquina de estados en `grading_job` (HU-2.1: `PENDING`,
`DISPATCHED`, `RUNNING`, `COMPLETED`, `INFRA_FAILED`, `TIMED_OUT`). Hacia afuera se traduce a estos
mismos seis estados con la tabla de §2.2.

### Roles de base de datos retirados

El rol `sandbox_worker` se retiró junto con el worker: la migración V16 revoca sus permisos y le
quita el login.

El rol `sandbox_correccion` (V13) se creó para el servicio `correccion`, con permisos por columna
sobre `grading_job`. Ese servicio se fusionó en la `api` (issue #220, D31) y el rol quedó sin uso: la
migración V19 le revoca los permisos y le quita el login, igual que V16 con `sandbox_worker`. Las
rutas del agente escriben `grading_job` con el usuario de base de la `api`.

### Ejecuciones históricas en curso

Al retirarse el worker, las ejecuciones del camino `files[]` que habían quedado en `QUEUED` o
`RUNNING` ya no tenían quién las cerrara, y seguían contando para el tope por alumno y la
profundidad de cola. La migración V18 las pasó a `INTERNAL_ERROR`. Las identifica porque no tienen
fila en `grading_job`: toda ejecución del camino `repo + sha` crea la suya en la misma transacción.
Esas ejecuciones no emiten `ExecutionCompleted`.

---

## 8. Capas internas

La `api` se organiza en capas hexagonales, con el núcleo de negocio libre de dependencias de
Spring y sin ninguna noción de que existe un broker.

**Los dos diagramas de esta sección son partes del mismo módulo `api` y del mismo proceso.** Se
dibujan separados porque corren en momentos distintos:

- **8.1, el request:** corre en el hilo HTTP de cada `POST` o `GET` y termina al responder.
- **8.2, el relay:** es una tarea programada del mismo proceso, que corre cada pocos segundos, fuera
  de cualquier request.

Los une la **tabla `outbox_messages`**: la corrección terminada escribe filas ahí y el relay las lee y
las publica (8.2). Ninguno llama al otro. Esa separación es la que permite responder `202` aunque el
broker esté caído.

### 8.0 Módulos del `api` (issue 208)

El `api` es un solo servicio partido en módulos por dominio, al estilo de `tpi-users`. Cada módulo
mantiene sus capas hexagonales (`domain`, `usecase`, `adapter`). Los paquetes cuelgan de
`ar.edu.utn.frc.tup.p4`:

| Módulo | Qué contiene | De quién depende |
|---|---|---|
| `shared` | Configuración común (`shared.config`) y errores (`shared.errors`). | De nadie. |
| `security` | Autenticación: headers de identidad del Gateway (`security`) y token OIDC del agente (`security.agent`, issue #220). Autorización por rol docente o administrador y composiciones con el scope canónico de servicio (`RoleAccess` y `RoleExpressions`, HU-8.1-T3, HU-9.3-T1 y HU-12.2-T4). | De `shared`. |
| `observability` | Correlación de pedidos en los logs. | De nadie. |
| `executions` | El pedido, su estado, el `GET` y el evento `ExecutionCompleted`. | De `shared`. |
| `grading` | El motor del `grading_job` (coordinador, descarga, despacho y métricas), el catálogo de perfiles (`grading_profile`) y los destinos de ejecución (`pipeline_target`, HU-10.1). | De `executions`. |

La única dependencia entre módulos de negocio es **`grading` → `executions`**, y solo hacia
`executions.domain` y `executions.domain.port`. Cuando `executions` necesita algo de `grading`,
declara un puerto y `grading` lo implementa:

| Puerto (en `executions.domain.port`) | Para qué | Implementación |
|---|---|---|
| `GradingJobRegistry` | Dar de alta el job de un pedido `source` y resolver la idempotencia por par. | `grading.adapter.persistence.PendingGradingJobsAdapter` |
| `GradingJobLookup` | Leer el job de una ejecución para el `GET`. | `grading.adapter.persistence.GradingJobLookupAdapter` |
| `ExecutionCloser` | Cerrar la ejecución de un job y escribir su evento en el outbox. | `executions.adapter.persistence.ExecutionCloserAdapter` (lo llama `grading`) |
| `ProfileCatalog` | Validar el `profile_id` de una ejecución contra los perfiles activos del catálogo. | `grading.adapter.persistence.GradingProfileCatalogAdapter` |
| `DryRunRegistry` | Dar de alta el job `PENDING` de un dry-run y leerlo con el puntaje de cada suite recalculado (§2.9). | `grading.adapter.persistence.DryRunJobsAdapter` |
| `DraftConfigChecker` | Validar un `grading.yml` borrador con las reglas del despacho. Devuelve el veredicto como dato, así `executions` no ve las excepciones de `grading`. | `grading.adapter.GradingDraftConfigChecker` |

Asimismo, el módulo `grading` define en `grading.domain.port` los puertos propios del catálogo dinámico de perfiles (`GradingProfileCatalog` y `GradingProfileWriter`, implementados por `grading.adapter.persistence.GradingProfileCatalogAdapter`) y los de los destinos de ejecución (`PipelineTargets`, implementado por `grading.adapter.persistence.PipelineTargetsAdapter`, y `CredentialResolver`, implementado por `grading.adapter.credentials.EnvironmentCredentialResolver`, HU-10.1).

Los tipos que cruzan la frontera viven en `executions.domain`: `ExecutionStatus`, `GradingJobView`,
`GradingJobState`, `GradingInputs` y `RepoRef`.

`ArchitectureTest` hace cumplir estas reglas con ArchUnit, y el build falla si alguna se rompe: sin
ciclos entre módulos, `executions` no depende de `grading`, `grading` no usa los adaptadores de
`executions`, el dominio y los casos de uso no dependen de adaptadores ni de Spring, los controllers
no usan persistencia, `shared` no depende de ningún otro paquete del proyecto, y `security.agent` y
las clases de headers de `security` no dependen entre sí (R6, issue #220).

HU-12.2-T4 reutiliza `MS` + `sandbox.executions.use` para `GET /grading/profiles`,
`POST /admin/executions/{id}/regrade` y `GET /executions/{id}/evidence`; no agrega un scope.
La consulta de solo lectura para validar herramientas corresponde a HU-12.3-T4; cuando exista,
esta integración solo debe dar acceso al Motor. La elección del issue #595 quedó decidida en D55 y D59 (sin scope propio para el Motor, que llega a través de Practical)
y no forma parte de esta autorización.

**Acople que el test no ve:** `ExecutionCloserAdapter` y `ExecutionCompletedOutboxPublisher` leen la
tabla `grading_job` con SQL (para ubicar la ejecución de un job y armar el evento). Es acople por
esquema dentro de la misma base, no por clases. `ExecutionCloserAdapter.closeByJob` además lee
`grading_job.is_dry_run` antes de cerrar: si el job es un dry-run devuelve 0, sin tocar `executions`
ni el outbox (HU-9.2-T5). Hoy un dry-run tampoco tiene fila en `executions`, así que el `UPDATE`
afectaría 0 filas; el guard es la defensa para el día en que exista una fila con ese id. ArchUnit no
lo ve: lo cubre `DryRunLeavesNoTraceIntegrationTest` (HU-9.2-T9).

**Dos cadenas de seguridad (issue #220).** La `api` atiende dos esquemas de autenticación en el mismo
proceso. Spring Security usa la primera cadena cuyo matcher coincide, y las dos tienen orden
explícito:

| Orden | Cadena | Rutas | Autenticación |
|---|---|---|---|
| 1 | `agentSecurityFilterChain` (`security.agent.AgentSecurityConfig`) | `/api/sandbox/public/grading-jobs/**` | Token OIDC de GitHub Actions (`AgentAuthenticationFilter`); exige `ROLE_AGENT` |
| 2 | `securityFilterChain` (`security.SecurityConfig`) | Todas las demás | Headers `X-*` del Gateway (`IdentityHeaderAuthenticationFilter`); anónimos solo `/api/sandbox/public/ping`, `/actuator/**` y Swagger |

Tres detalles sostienen la separación, y cada uno tiene su test:

- **El orden.** La cadena 2 coincide con cualquier ruta; si quedara primera, Spring no arranca
  (cadena inalcanzable). `AgentChainIsolationIntegrationTest` prueba que headers falsificados sin
  token no abren una ruta del agente.
- **El filtro de headers no corre en las rutas del agente.** `IdentityHeaderAuthenticationFilter` es
  un `@Component`, y Spring Boot lo registraría también como filtro de servlet para todas las rutas,
  donde correría después de la cadena del agente y reemplazaría la identidad de la corrida. Un
  `FilterRegistrationBean` deshabilitado lo deja solo dentro de la cadena 2.
- **El ping es la única ruta pública abierta.** El resto de `/api/sandbox/public/**` que no es del
  agente queda denegado hasta que se lo abra a mano en `SecurityConfig`
  (`PublicPathAuthorizationIntegrationTest`).

Los errores del token los responde `AgentAuthenticationExceptionHandler`, ordenado antes que
`shared.errors.GlobalExceptionHandler`, cuyo manejador genérico de `Exception` los convertiría en
`500`. Las rutas del agente irán en `grading.adapter.controller` (HU-3.1-T2 a T5), así que R4 ya les
impide usar la persistencia directamente.

**Roles docente y administrador (HU-8.1-T3).** Un controlador se protege con
`@PreAuthorize(RoleExpressions.REQUIRES_TEACHER)` o `REQUIRES_ADMIN`; los nombres de rol no se
escriben en el código sino que se leen de `app.security.roles.teacher` y `app.security.roles.admin`
(por defecto `PROFESSOR` y `ADMIN`; varios roles van separados por coma, por ejemplo
`app.security.roles.teacher=PROFESSOR,JTP`). El arranque falla si una lista queda vacía, si tiene un
elemento en blanco, si un nombre empieza con `ROLE_` (porque el filtro de identidad ya antepone ese
prefijo) o si colisiona con un rol interno reservado (`MS`, `AGENT`). Ser admin no implica ser
docente: si el equipo quiere que `ADMIN` autore, lo agrega a la lista docente por configuración
(`app.security.roles.teacher=PROFESSOR,ADMIN`); un mismo rol puede figurar en ambas listas. Los roles
aplican exclusivamente a usuarios: el filtro de identidad descarta cualquier scope de servicio que
comience con `ROLE_`, garantizando que un servicio nunca reciba autoridades de rol docente o admin (issue #299).

### 8.1 El request, por capas

```mermaid
flowchart TB
  subgraph inb["Adaptador de entrada"]
    REST["ExecutionController<br/>REST · valida la forma"]
  end

  subgraph app["Aplicación"]
    SVC["ExecutionApplicationService.acceptSource<br/>transacción · idempotencia"]
    Q["GetExecutionQuery<br/>consulta el estado"]
  end

  subgraph core["Núcleo · sin Spring"]
    AGG["Execution · agregado raíz<br/>nace en QUEUED"]
    P2(["puerto · ExecutionRepository"])
  end

  subgraph outb["Adaptadores de salida"]
    JPA["ExecutionJpaRepository"]
    PJ["PendingGradingJobsAdapter"]
  end

  subgraph db["PostgreSQL · una sola transacción en el POST"]
    TE[("tabla executions")]
    TJ[("tabla grading_job")]
  end

  REST -->|"POST"| SVC
  REST -->|"GET"| Q
  SVC --> AGG
  SVC --> P2 --> JPA --> TE
  SVC --> PJ --> TJ
  Q --> TJ
  Q --> TE
```

En el `POST`, `acceptSource` guarda la ejecución y su job en la **misma transacción**: o quedan las
dos filas, o ninguna. El `GET` lee `grading_job` y, si no hay job, la tabla `executions` histórica.

### 8.2 El relay, fuera del request

```mermaid
flowchart LR
  GC["closeByJob<br/>estado terminal"] -->|"ExecutionCompleted"| TO[("tabla outbox_messages<br/>filas pendientes")]
  TO --> RLY["OutboxRelay<br/>tarea programada de la api"]
  RLY -->|"ExecutionCompleted"| BUS{{"bus de eventos de la plataforma (Kafka)"}}
```

A la tabla escribe la `api` misma, al cerrar la ejecución (`closeByJob`), en la misma transacción.
El relay es uno solo y vive en la `api` (D2). Toma las filas pendientes de `ExecutionCompleted`, las
publica y las marca como publicadas recién con la confirmación de Kafka (§6).

Dos puntos sostienen que el patrón funcione en la implementación, y los dos son fáciles de romper
sin darse cuenta:

- **Quien escribe la fila no publica.** El caso de uso queda ignorante de que existe un broker:
  si supiera que hay un relay, el outbox estaría mal implementado.
- **La fila de outbox tiene que escribirse en la misma transacción que el estado terminal.** Es
  una condición de corrección, no de estilo: una anotación que abra una segunda transacción rompe
  el patrón entero, y ningún test que no simule una caída lo detecta (§6).

---

## 9. Salud

La distinción entre `liveness` y `readiness` es la que sostiene la diferencia entre "saturado" y
"roto": un servicio saturado que se reporta como caído provoca que el orquestador lo reinicie o lo
desregistre, y la carga se corre a los demás componentes, que se saturan a su vez — cae en cascada
todo el servicio por estar funcionando a pleno.

| Situación | `liveness` | `readiness` | Respuesta al cliente |
|---|---|---|---|
| Proceso vivo, todo bien | `UP` | `UP` | `202` |
| Cola llena | `UP` | `UP` | `429 SANDBOX_QUEUE_FULL` + `Retry-After` |
| Base de datos caída | `UP` | `DOWN` | `503` |
| Kafka caído | `UP` | `UP` | `202` — el outbox retiene los avisos y el relay los publica al volver |
| GitHub inalcanzable (claves OIDC) | `UP` | `UP` | `503 SERVICE_UNAVAILABLE` (`dependency: github`), solo en las rutas del agente |

La cola llena no es una enfermedad: se responde con `429`, que es información para el cliente, no
con `readiness: DOWN`, que es información para el orquestador. Kafka caído tampoco compromete la disponibilidad: mientras la base de datos responda, la `api` sigue
aceptando entregas, y el relay publica los avisos acumulados cuando el bus vuelve.

El chequeo básico verifica que el catálogo de perfiles no esté vacío (`profileCatalog`) y que la
base de datos responda; el catálogo vacío es la condición concreta que hace bajar `readiness` más
allá de la base.

Las claves de GitHub no entran en `readiness` a propósito: si GitHub no responde, fallan solo las
rutas del agente y el job termina `INFRA_FAILED` por vencimiento (HU-2.4), nunca con nota cero; bajar
la `api` entera cortaría también a G05. Al arrancar, la `api` intenta descargar las claves
(`app.security.oidc.warm-up-enabled`, encendido por defecto); si falla, solo lo registra y las pide en
el primer request. Los tests lo apagan para no salir a GitHub.

Una métrica vigila un silencio: un aviso `ExecutionCompleted` que nunca llega a quien lo espera.

| Métrica | Qué significa si crece |
|---|---|
| Filas de outbox pendientes de `ExecutionCompleted` | Se están terminando correcciones cuyo aviso no se publica: Kafka rechaza, o el relay dejó de correr |

La ejecución canaria periódica (T-09-08) se retiró con el worker y el ejecutor (issue 205): sondeaba
el camino `files[]` que ya no existe. ### Métricas del relay de outbox (issue #397)

El componente `OutboxRelayMetrics` expone cuatro gauges en Micrometer protegidos por una caché de 2 segundos (`CACHE_TTL`):

| Métrica | Tipo | Etiquetas | Qué mide |
|---|---|---|---|
| `outbox.messages.pending` | Gauge | — | Cantidad total de mensajes pendientes de publicación (`status != 'QUARANTINED'` y `published_at IS NULL`) |
| `outbox.messages.oldest.pending.age.seconds` | Gauge | — | Antigüedad en segundos del mensaje pendiente más viejo (0 si no hay pendientes) |
| `outbox.messages.quarantined` | Gauge | — | Cantidad total de mensajes en cuarentena persistente (`status = 'QUARANTINED'`) |
| `outbox.messages.retrying` | Gauge | — | Mensajes pendientes con un reintento programado tras un fallo transitorio (`next_retry_at IS NOT NULL`); también cuentan en `outbox.messages.pending`, que distingue "broker caído" de "backlog" (issue #563) |
| `outbox.publish.failures` | Counter | — | Fallas acumuladas en la publicación de mensajes de outbox hacia Kafka (issue #558) |

La observación de las correcciones nuevas está en las métricas
del coordinador (`GradingCoordinatorMetrics`, HU-2.3-T6, issue #404, issue #558):

| Métrica | Tipo | Etiquetas / Tags | Qué mide |
|---|---|---|---|
| `grading.jobs` | Gauge | `state` (`PENDING`, `DISPATCHED`, `RUNNING`, `COMPLETED`, `INFRA_FAILED`, `TIMED_OUT`) | Cantidad de jobs en cada estado |
| `grading.jobs.oldest.pending.age.seconds` | Gauge | — | Antigüedad en segundos del job pendiente más viejo |
| `grading.jobs.oldest.dispatched.age.seconds` | Gauge | — | Antigüedad en segundos del job `DISPATCHED` más viejo (0 si no hay; `NaN` si falla la consulta). Mide la cola real del CI para ajustar `dispatched-timeout-minutes` (issue #564) |
| `grading.download.failures` | Counter | — | Fallas acumuladas en la descarga de repositorios |
| `grading.dispatch.attempts` | Counter | `kind` (`GITHUB_ACTIONS`, `JENKINS`), `outcome` (`ok`, `transient`, `permanent`) | Intentos de despacho a runner clasificados por destino y resultado (issue #558) |
| `grading.dispatch.exhausted` | Counter | `kind` (`GITHUB_ACTIONS`, `JENKINS`) | Despachos que agotaron la cuota de reintentos en su ejecutor (issue #558) |
| `grading.redispatch` | Counter | `from` (`GITHUB_ACTIONS`, `JENKINS`), `to` (`GITHUB_ACTIONS`, `JENKINS`) | Redespachos entre ejecutores por falla transitoria / fallback (issue #558) |
| `grading.results` | Counter | `kind` (`GITHUB_ACTIONS`, `JENKINS`), `status` (`COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`), `cause` | Resultados recibidos con causa normalizada de conjunto cerrado (issue #558) |
| `grading.jobs.queue.duration` | Timer | `status` (`COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`) | Latencia de espera en cola (`claimed_at - created_at`) |
| `grading.jobs.execution.duration` | Timer | `status` (`COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`) | Duración de la corrida activa (`completed_at - claimed_at`) |

Ambos timers publican percentiles (`0.5`, `0.95`, `0.99`) e histogramas con límites SLO extendidos desde 100 ms hasta 600 s (`100ms`, `500ms`, `1s`, `2s`, `5s`, `10s`, `30s`, `60s`, `120s`, `300s`, `600s`) para análisis de latencia en Prometheus (`/actuator/prometheus`, issue #558). El tag `cause` en `grading.results` utiliza un conjunto cerrado derivado de `CauseCode` (`none` en éxito normal o códigos normativos del runner, con fallback a `unknown` para acotar la cardinalidad).

### Métricas de seguridad del agente (issue #405)

Las rutas del agente (`/grading-jobs/**`) exponen contadores de Micrometer para observar abusos y anomalías en la autenticación:

| Métrica | Tipo | Etiquetas | Qué significa si crece |
|---|---|---|---|
| `security.agent.rate_limited` | Counter | — | Peticiones del agente que superaron el rate limit por job (`429 RATE_LIMITED`). En Prometheus: `security_agent_rate_limited_total`. |
| `security.agent.token_rejected` | Counter | `cause` | Rechazos de autenticación del agente (`401` o `503`). En Prometheus: `security_agent_token_rejected_total{cause="..."}`. |

El tag `cause` utiliza un conjunto cerrado de valores sin datos personales ni identificadores de alumnos:
- `missing_token`: llamada sin encabezado de autorización en ruta protegida de agente.
- `invalid`: token con firma inválida, estructura malformada o reclamos no conformes.
- `revoked`: token de job revocado.
- `expired`: token vencido (`SANDBOX_TOKEN_EXPIRED`).
- `already_used`: token de job ya consumido previamente (`SANDBOX_TOKEN_ALREADY_USED`).
- `unknown_key`: token firmado con una clave cuyo `kid` no existe (`SANDBOX_UNKNOWN_KEY_ID`).
- `jwks_unavailable`: indisponibilidad del proveedor de claves JWKS (`SERVICE_UNAVAILABLE`).

---

## Abierto

| # | Pregunta | Quién la cierra |
|---|---|---|
| **A6** | Autenticación servicio a servicio entre T05 y el sandbox a través del Gateway, y autorización de quién puede consultar el estado de una ejecución | T05 y la plataforma |
| **A8** | Estabilidad de la clave `Idempotency-Key` entre reintentos de T05 | T05 |
| **A9** | Nombre del topic de `ExecutionCompleted`, formato del sobre, autenticación, particiones y retención del bus de eventos de la plataforma | Cerrada por T-10-01 y T-10-08, con el topic y el sobre reemplazados por el issue #122: topic `sandbox.events` (configurable), sobre de plataforma con seis campos base y `organization_id` opcional, clave `execution_id` y retención del topic definida por el Tema 11, autoridad del broker. No confundir con la política interna de purga de la tabla outbox local (§6.4), que permanece abierta. |
| **A11** | *(Retirada)* Nombres físicos de la cola de trabajo, el exchange, la routing key y la cola de mensajes fallidos | La cola RabbitMQ se retiró (issue 205) |
| — | *(Cerrada)* Profundidad máxima de cola (`QueueDepthPolicy`): `app.execution.max-queue-depth`, default 100, aplicada en el `POST` por `SourceAdmissionGuard` (§4) | Cerrada por HU-1.1-T3 (PR 213) |
| — | *(Cerrada)* Política interna de retención y purga de filas de outbox local (PostgreSQL): `RetentionSweeper` drena por lotes filas publicadas anteriores a `app.retention.outbox-duration` (default 30d) apoyado en el índice parcial `idx_outbox_messages_published_at` (V32). Filas pendientes y en cuarentena no se purgan. | Cerrada por issue #398 |

---

## En una frase

La `api` acepta, valida, anota y se olvida: no ejecuta código y responde en el orden de
milisegundos algo que puede tardar segundos en resolverse. El outbox es lo que hace que "se olvida"
no signifique "lo perdió", y la idempotencia en la entrada es lo que hace que "se manda al menos
una vez" no signifique "se corrige más de una vez".

---

**Ver también**
- [`06-api.openapi.yaml`](./06-api.openapi.yaml) — contrato HTTP normativo y webhooks de eventos.
- [`events.asyncapi.yaml`](./events.asyncapi.yaml) — especificación formal AsyncAPI 3.0 para el bus de eventos de la plataforma (Kafka).
- [`events/execution-completed.v1.json`](./events/execution-completed.v1.json) — esquema canónico JSON Schema (Draft 2020-12) de `ExecutionCompleted`.
- [`05-worker.md`](./05-worker.md) — histórico: el worker y la cola de trabajo, retirados (issue 205).
- [`03-aislamiento.md`](./03-aislamiento.md) — catálogo de perfiles y sus límites.
- [`04-ejecutor.md`](./04-ejecutor.md) — histórico: el sidecar privilegiado, retirado (issue 205).
- [`README.md`](./README.md) — tabla única de decisiones y estado de lo abierto.
