# Arquitectura de `ms-sandbox`

> **Nota (09/10/2026, issue 205):** La vía legacy de ejecución descrita en este documento (`worker`, `ejecutor`, la cola `RabbitMQ` y la forma `files[]` de `POST /executions`) fue retirada. Los diagramas y las secciones de abajo que los muestran son históricos. El flujo actual utiliza `grading_job` + `GradingCoordinator` + runner; el outbox queda solo para `ExecutionCompleted` hacia Kafka (ver `06-api.md`).
>
> Vista general con diagramas: contexto con T05, contenedores y zonas de red, secuencia de una
> ejecución, el interior del contenedor efímero, la máquina de estados y los módulos del código de la `api`.

## 1. Contexto

```mermaid
flowchart LR
  T05["T05 · Desafíos Prácticos<br/>único consumidor"]
  GW["API Gateway"]
  SBX["ms-sandbox · T06"]
  BUS{{"Bus de eventos de la plataforma (Kafka)"}}

  T05 -->|"POST /api/sandbox/executions"| GW
  T05 -->|"GET /api/sandbox/executions/{id}"| GW
  GW --> SBX
  SBX -->|"ExecutionCompleted"| BUS
  BUS --> T05
```

Toda llamada sincrónica de T05 pasa por el Gateway, incluida la de consulta de estado. El aviso de
finalización viaja por el bus de eventos de la plataforma, no por el Gateway: es el camino de lo
asincrónico (`01-contexto.md` §2). No hay ningún otro consumidor del sandbox ni ningún flujo de
veredicto hacia otro servicio: el sandbox no sabe si una entrega aprobó, y por lo tanto no hay
ninguna rama de este diagrama hacia T03 o T10. Detalle del contrato HTTP en `06-api.md` §2 y en
`06-api.openapi.yaml`.

Dos consultas conviven en este contexto y conviene no confundirlas: el `GET` es polling activo —T05
pregunta cuando le conviene—, mientras que `ExecutionCompleted` es el aviso que evita que T05 tenga
que preguntar en bucle. Las dos son necesarias porque el evento solo lleva `execution_id` y `status`
(D20): para obtener la salida completa, T05 siempre termina haciendo el `GET`.

## 2. Contenedores y zonas

```mermaid
flowchart TB
  GW["API Gateway"]

  subgraph exp["Zona expuesta"]
    API["api<br/>valida · persiste · responde 202<br/>relay de outbox<br/>sin socket de Docker"]
  end

  subgraph state["Estado"]
    PG[("PostgreSQL")]
    MQ{{"RabbitMQ · cola de trabajo interna"}}
  end

  subgraph priv["Zona privada · sin ingress · no se registra en service discovery"]
    W["worker<br/>consumers + watchdog<br/>sin socket de Docker"]
    EJ["ejecutor<br/>único con el socket de Docker"]
    EF["contenedor efímero<br/>uno por ejecución, nunca reusado"]
  end

  BUS{{"Bus de eventos de la plataforma (Kafka)"}}

  GW --> API
  API --> PG
  API -->|"relay: trabajo"| MQ
  API -->|"relay: ExecutionCompleted"| BUS
  MQ -->|"deliver · ack manual"| W
  W --> PG
  W -->|"POST /executions · socket Unix"| EJ
  EJ -->|"API de Docker"| EF
```

`api`, `worker` y `ejecutor` son tres módulos separados, cada uno con su propia imagen y su propio
ciclo de vida — no un único artefacto con perfiles conmutables (`05-worker.md` §9). La `api` es lo
único expuesto al Gateway; el worker y el ejecutor viven en una zona privada, sin ingress y sin
registrarse en el descubrimiento de servicios: nadie los llama por nombre. Los contenedores
efímeros de ejecución quedan, además, fuera de cualquier registro — es un punto de seguridad, no
un descuido (`07-patrones.md` §Service Discovery).

**La escalera de privilegios**, la tabla que resume por qué ningún componente acumula las dos
propiedades peligrosas a la vez:

| Componente | ¿Expuesto al Gateway? | ¿Tiene el socket de Docker? |
|---|---|---|
| `api` | Sí | No |
| `worker` | No — consume de la cola de trabajo | No |
| `ejecutor` | No — solo por el socket Unix compartido con el `worker` | Sí, y es el único |

La parte expuesta no tiene poder sobre Docker; la parte con poder sobre Docker no está expuesta.
Es la mitigación central del sidecar (D1, `07-patrones.md` §Sidecar). El estado vive en PostgreSQL
(base propia de `ms-sandbox`) y en RabbitMQ, que acá cumple el rol de cola de trabajo interna —
distinto del bus de eventos de la plataforma, que es Kafka (`01-contexto.md` §4). Detalle del
protocolo worker–ejecutor en `04-ejecutor.md` §2 y §3; detalle de la spec del contenedor efímero en
`03-aislamiento.md` §2.

**Por qué tres módulos y no uno con perfiles conmutables.** La consecuencia de separar `api`,
`worker` y `ejecutor` en tres imágenes independientes es de seguridad, no solo de despliegue:
cuanto más lejos del componente expuesto al Gateway está el privilegio —el socket de Docker—,
menos vías de acceso quedan para llegar a él. Un artefacto único con banderas de perfil comparte el
mismo binario entre la parte expuesta y la privilegiada, y cualquier defecto que permita ejecutar
código arbitrario en la `api` heredaría, en ese diseño, el camino más corto hacia Docker. Con tres
módulos separados, ese defecto en la `api` todavía tiene que atravesar la cola de trabajo y el
socket Unix del ejecutor antes de acercarse al socket de Docker.

El contenedor efímero no es un cuarto módulo del servicio: es el artefacto que el ejecutor crea y
destruye por cada ejecución, con la spec fija de `03-aislamiento.md` §2. No tiene ciclo de vida
propio más allá de una ejecución, y por eso no se dibuja en la misma categoría que `api`, `worker`
y `ejecutor` en el diagrama de arriba.

## 3. Secuencia de una ejecución

```mermaid
sequenceDiagram
    autonumber
    participant T05
    participant API as api
    participant DB as PostgreSQL
    participant MQ as RabbitMQ
    participant W as worker
    participant EJ as ejecutor
    participant EF as contenedor efímero
    participant BUS as Bus de eventos (Kafka)

    T05->>API: POST /api/sandbox/executions
    rect rgb(238,238,238)
    Note over API,DB: una transacción
    API->>DB: INSERT execution QUEUED
    API->>DB: INSERT outbox (mensaje de trabajo)
    end
    API-->>T05: 202 · execution_id, status QUEUED
    API->>MQ: relay publica el job (publisher confirm)
    MQ->>W: deliver · ack manual
    W->>DB: UPDATE QUEUED to RUNNING (condicional)
    W->>EJ: POST /executions · socket Unix
    EJ->>EF: create + start con la spec fija del perfil
    EJ->>EF: stdin: nonce, guion del runner, tar del bundle
    EF->>EF: supervisor valida y extrae, corre el runner, arma el sobre
    EF-->>EJ: logs demultiplexados + sobre + OOMKilled
    EJ-->>W: resultado crudo (result, exitCode, report, oomKilled)
    rect rgb(238,238,238)
    Note over W,DB: una transacción
    W->>DB: UPDATE estado terminal + salida cruda
    W->>DB: INSERT outbox (ExecutionCompleted)
    end
    W-->>MQ: ack
    API->>DB: relay lee el outbox pendiente
    API->>BUS: relay publica ExecutionCompleted
    T05->>API: GET /api/sandbox/executions/{id}
    API-->>T05: 200 · estado + salida cruda
```

Cuatro puntos de este diagrama sostienen las garantías del servicio:

- **La creación de la ejecución y el mensaje de outbox nacen en la misma transacción** (pasos 2–3):
  sin eso, un `POST` que se acepta pero no se encola es un estado alcanzable. Detalle del patrón en
  `06-api.md` §6.
- **El `ack` del worker va después de escribir el resultado** (pasos 12–15): si el worker muere
  antes, el mensaje nunca se confirmó y vuelve solo a la cola. Detalle en `05-worker.md` §6.
- **El worker llega al ejecutor por un socket Unix, nunca por TCP** (paso 7): el cierre abortivo
  del canal por TCP puede truncar `stdin` (D4). Detalle en `04-ejecutor.md` §2.
- **El evento lo publica el relay de la `api`**, no el worker (paso 18): el worker solo inserta la
  fila de outbox; publicar es responsabilidad exclusiva de quien es dueña del esquema (D2).

El diagrama muestra el camino feliz, con `COMPLETED` como resultado del contenedor efímero. Los
demás estados terminales (`TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`) entran por el mismo camino
hasta el paso 11: la diferencia está en qué mapea el worker a partir del resultado crudo que
devuelve el ejecutor, según la tabla de `05-worker.md` §5. Dos publicaciones distintas comparten el
mismo mecanismo de outbox y relay: la del mensaje de trabajo (pasos 3 y 6) y la de
`ExecutionCompleted` (pasos 16 y 18), cada una en la transacción de quien la origina — la `api` y el
worker, respectivamente — y las dos esperando confirmación del broker (*publisher confirm*) antes
de marcarse como publicadas.

## 4. Adentro del contenedor

```mermaid
flowchart TB
    IN["stdin: nonce + guion del runner + tar del bundle"] --> L1

    L1["supervisor · entrypoint<br/>valida el tar, lo extrae, invoca el runner"]
    L2["runner · guion del perfil<br/>compila, ejecuta o analiza"]
    SWEEP["Barrido de procesos<br/>cuenta sobrevivientes"]
    ENV["Sobre entre los marcadores del nonce<br/>sandbox.layer1/v3"]

    L1 --> L2 --> SWEEP --> ENV

    C1["Reloj de compilación · 20 s de pared"] -.-> L2
    C2["Reloj de tests · 10 s de CPU (suave, 15 s duro)"] -.-> L2
    C3["Respaldo de pared de tests · 30 s"] -.-> L2
    C4["ulimit cpu por proceso · freno por fase"] -.-> L2
    C5["Respaldo del supervisor · 55 s"] -.-> L1
    C6["Reloj del ejecutor · 70 s"] -.-> IN
```

Los seis relojes, de adentro hacia afuera, cada uno mayor que el que envuelve: el respaldo de
pared del supervisor (55 s) supera la suma de compilación y respaldo de tests (20 + 30 s), y el
reloj del ejecutor (70 s) supera al respaldo del supervisor. El presupuesto real del alumno es solo
el reloj de CPU de los tests; todos los demás son costo de plataforma. El detalle de por qué hacen
falta dos naturalezas de reloj (CPU y pared), la relación entre el `ulimit cpu` por proceso y el
techo agregado, y el esquema completo del sobre `sandbox.layer1/v3` están en `03-aislamiento.md`
§5 y §6.

**El supervisor es idéntico para los tres perfiles; el runner no.** El diagrama de arriba dibuja
un solo runner porque el protocolo con el que se comunica con el supervisor —variables de entorno,
directorios del contrato, código de salida— es el mismo sea cual sea el perfil elegido. Lo que
cambia entre `java21-junit`, `java21-pmd` y `java21-checkstyle` es el contenido de ese guion (salvo `java21-pmd`, que desde HU-12.3-T1 es una imagen de ejecución directa sin supervisor, ver `03-aislamiento.md` §3): uno
compila y corre tests, los otros dos corren una herramienta de análisis estático sin ejecutar
código del alumno. Los tres corren bajo el mismo aislamiento porque los tres reciben, de una forma
u otra, un archivo que no escribió el sandbox — código en un caso, reglas de configuración en los
otros dos. El detalle de los tres perfiles y sus roles de bundle está en `03-aislamiento.md` §4.

## 5. Máquina de estados

```mermaid
stateDiagram-v2
    [*] --> QUEUED: la api crea la ejecución
    QUEUED --> RUNNING: el worker toma el job
    QUEUED --> INTERNAL_ERROR: DLQ
    RUNNING --> COMPLETED: la herramienta del perfil terminó
    RUNNING --> TIMEOUT: se agotó el presupuesto de CPU o su respaldo de pared
    RUNNING --> MEMORY_LIMIT: memoria agotada, por cualquiera de los dos caminos
    RUNNING --> INTERNAL_ERROR: DLQ, watchdog o falla de plataforma
```

Los seis estados son técnicos, no de negocio: `COMPLETED` significa que la herramienta del perfil
terminó, cualquiera sea su resultado, no que la entrega aprobó (D23). Cada transición a un estado
terminal —`COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT` o `INTERNAL_ERROR`— emite el evento
`ExecutionCompleted`, incluidas las que no pasan por el camino feliz: el `INTERNAL_ERROR` que marca
el envío a la DLQ y el que marca el watchdog también publican su evento (`05-worker.md` §7). Las
transiciones son condicionales sobre el estado actual de la fila, de forma que una reentrega del
mensaje de trabajo nunca retrocede el estado ni pisa uno terminal (`05-worker.md` §6). El mapeo
completo de cada situación posible al estado que le corresponde está en `05-worker.md` §5.

Quién ejecuta cada transición:

| Transición | Quién la ejecuta |
|---|---|
| `[*] → QUEUED` | La `api`, en la misma transacción en la que inserta el mensaje de trabajo en el outbox |
| `QUEUED → RUNNING` | El worker, con una actualización condicional al tomar el job |
| `QUEUED → INTERNAL_ERROR` | El worker, cuando el mensaje termina en la DLQ sin haber llegado a ejecutarse |
| `RUNNING → COMPLETED / TIMEOUT / MEMORY_LIMIT` | El worker, mapeando el resultado crudo del ejecutor |
| `RUNNING → INTERNAL_ERROR` | El worker, por una falla de plataforma (daemon caído, sobre ilegible), por envío a la DLQ, o por el watchdog ante una ejecución estancada |

No existe una transición que la `api` ejecute después de `QUEUED`: a partir de ahí, toda escritura
de estado es del worker, directamente en la base, sin un canal de resultados de vuelta hacia la
`api` (D24, `05-worker.md` §6).

Estas cinco vistas son complementarias, no alternativas: el contexto (§1) ubica al sandbox en la
plataforma, la topología (§2) muestra la escalera de privilegios, la secuencia (§3) muestra el
orden temporal de las escrituras que sostienen las garantías de entrega, el interior del contenedor
(§4) muestra dónde vive cada reloj, y la máquina de estados (§5) resume a qué estado técnico llega
cada ejecución. Ninguna reemplaza el detalle normativo de `03-aislamiento.md`, `04-ejecutor.md`,
`05-worker.md` y `06-api.md`: esta vista general solo ordena las piezas y apunta a dónde profundizar
cada una.

**A9** (topic, sobre, clave y retención de `ExecutionCompleted`) quedó cerrada por **D20**, **T-10-01** y **T-10-08**, con el topic y el sobre reemplazados por la issue #122: topic `sandbox.events` (configurable vía `app.kafka.topics.execution-completed`), sobre de plataforma de seis campos (SkillHub `contratos-kafka` v3), clave Kafka `execution_id` y retención del topic definida por el Tema 11, autoridad del broker. Ver detalle en [`06-api.md`](./06-api.md) §2.1.

## 6. Módulos del `api` (issue 208)

Las secciones anteriores miran el sistema desde afuera. Esta mira el código de la `api` por dentro:
un solo servicio, partido en módulos por dominio al estilo de `tpi-users`. Los paquetes cuelgan de
`ar.edu.utn.frc.tup.p4`.

```mermaid
flowchart TD
  GR["grading<br/>motor del grading_job: coordinador, descarga,<br/>despacho, métricas, perfiles y destinos de ejecución"]
  EX["executions<br/>pedido, estado, GET<br/>y evento ExecutionCompleted"]
  SH["shared<br/>configuración común y errores"]
  SE["security<br/>headers del Gateway y OIDC del agente"]
  OB["observability"]

  GR -->|"solo dominio y puertos"| EX
  EX --> SH
  SE --> SH
```

- **Una sola dirección entre los módulos de negocio:** `grading` depende de `executions`, nunca al
  revés. Cuando `executions` necesita algo de `grading`, declara un puerto y `grading` lo implementa.
- **Puertos de frontera**, declarados en `executions.domain.port`: `GradingJobRegistry` (alta
  del job de un pedido), `GradingJobLookup` (lectura del job para el `GET`), `ExecutionCloser`
  (cierre de la ejecución y su evento), `ProfileCatalog` (validación de perfiles activos soportados en
  admisión de ejecuciones, implementado en `grading` por `GradingProfileCatalogAdapter`), y los dos del
  dry-run del docente (HU-9.2): `DryRunRegistry` (alta y lectura del job de prueba, implementado por
  `DryRunJobsAdapter`) y `DraftConfigChecker` (validación del `grading.yml` borrador con las reglas del
  despacho, implementado por `GradingDraftConfigChecker`). Ver [`06-api.md`](./06-api.md) §2.9.
- **Catálogos propios de `grading`:** además del motor de corrección, `grading` administra el catálogo de perfiles (`grading_profile`, HU-8.1/HU-8.2) y los **destinos de ejecución** (`pipeline_target`, HU-10.1: dominio `grading.domain.target`, puertos `PipelineTargets` y `CredentialResolver`, adaptadores `PipelineTargetsAdapter`, `EnvironmentCredentialResolver` y API administrativa en `grading.adapter.controller.target`; ver [`06-api.md`](./06-api.md) §2.7 y §7).
- **Reglas de arquitectura automatizadas (ArchUnit):** cada módulo de código cuenta con salvaguardas mediante suites de ArchUnit en scope test que hacen cumplir sus límites y fallan el build si se introduce una violación (issue #408):
  - **`api` (`ArchitectureTest`):** fronteras hexagonales, paquetes de alto nivel sin ciclos, aislamiento de dominios (`executions` no depende de `grading`), puertos declarados como interfaces, controladores sin persistencia directa, y desacoplamiento estricto entre cadenas de seguridad (`security.agent` y headers de gateway).
  - **`runner` (`RunnerArchitectureTest`):** ausencia de ciclos entre sus subpaquetes (`slices().matching("..runner.(*)..").should().beFreeOfCycles()`) y desacoplamiento inverso de los subpaquetes respecto al orquestador raíz `ar.edu.utn.frc.tup.p4.runner`.
  - **`messaging-common` (`MessagingCommonArchitectureTest`):** pureza estricta de los contratos de eventos de plataforma (`ExecutionCompletedEvent`, `PlatformEventEnvelope`, etc.). Las clases de producción únicamente pueden depender de la biblioteca estándar de Java (`java.*`), anotaciones de Jackson (`com.fasterxml.jackson.annotation.*`) y tipos internos del paquete, prohibiendo dependencias de frameworks (Spring, JPA, servlets) o componentes internos de `api` o `runner`.

El detalle de los módulos, los puertos, los tipos que cruzan la frontera y las reglas está en
[`06-api.md`](./06-api.md) §8.0. Las rutas del `grader-agent` también viven en la `api` (issue #220,
D31): su autenticación OIDC está en `security.agent` y sus rutas irán en
`grading.adapter.controller`.

**Despacho a Jenkins y token por job.** Dos paquetes más sostienen el destino Jenkins. `grading.adapter.jenkins`
(`JenkinsGrader`, activo con `app.jenkins.enabled`) implementa `GradingPipeline`: registra el despacho en
`jenkins_dispatches` (idempotencia por job), pide un token a `security.agent.jobtoken` y dispara el job `grade` con
`GRADER_JOB_ID` y `GRADER_JOB_TOKEN`. `security.agent.jobtoken` emite el token (JWT HS256 de 15 minutos, atado a un
`job_id`, registrado en `agent_job_token`) y lo autentica en las rutas del agente, donde se consume en el primer
`GET .../manifest` que responde `200`. La operación del lado de Jenkins está en `.compose/jenkins/README.md`.

```mermaid
sequenceDiagram
  participant GR as grading (coordinador)
  participant JG as grading.adapter.jenkins
  participant JT as security.agent.jobtoken
  participant JK as Jenkins (build)
  participant AG as grader-agent
  GR->>JG: dispatch(job)
  JG->>JT: issue(job_id)
  JT-->>JG: token (15 min, un solo uso)
  JG->>JK: buildWithParameters(GRADER_JOB_ID, GRADER_JOB_TOKEN)
  JK->>AG: build en un agente efímero
  AG->>JT: GET manifest con el token
  JT-->>AG: 200 y el token queda consumido
  AG->>JT: source.tar, tests.tar, result
```

### Catálogo de perfiles

El catálogo define los entornos de ejecución y corrección disponibles para los desafíos prácticos. Centraliza en una única fuente de verdad (la tabla `grading_profile`) la configuración que antes divergía entre `ProfileCatalogImpl`, `GradingProfileLimitPolicy` y `application.properties` (unificada en HU-8.2-T2).

#### 1. Módulo dueño y puertos de arquitectura

- **Módulo responsable:** `grading` es el dueño del catálogo en base de datos (tabla `grading_profile`), con el paquete `grading.domain.profile` (registro de dominio `GradingProfile`), los puertos `GradingProfileCatalog` (lectura) y `GradingProfileWriter` (escritura/mutaciones administrativas de HU-8.2-T1) en `grading.domain.port`, y el adaptador `grading.adapter.persistence.GradingProfileCatalogAdapter`.
- **Frontera hexagonal:** El puerto `executions.domain.port.ProfileCatalog` se mantiene sin cambios en su paquete original para no alterar el dominio de `executions` (`SourceAdmissionGuard`), y su implementación vive en `grading` (`GradingProfileCatalogAdapter`), tras retirar `executions.adapter.ProfileCatalogImpl` en HU-8.2-T2 (análogo a `GradingJobLookup` documentado en [`06-api.md`](./06-api.md) §8.0).
- **Reglas ArchUnit:** `ArchitectureTest` (reglas R2a y R2b) valida que `executions` no dependa de `grading` (R2a) y que `grading` no acceda a `executions.adapter..` ni a `executions.usecase..` (`ar.edu.utn.frc.tup.p4.executions.adapter..` y `ar.edu.utn.frc.tup.p4.executions.usecase..`), prohibiendo explícitamente el acceso a adaptadores o casos de uso (R2b, `gradingReachesExecutionsOnlyThroughItsDomain`). La implementación de `ProfileCatalog` por parte de `grading` respeta estas fronteras.

#### 2. Tabla `grading_profile`

Creada en la migración de base de datos (HU-8.1-T2):

| Columna | Tipo físico | Restricciones / Reglas |
|---|---|---|
| `id` | `VARCHAR(50)` | `PRIMARY KEY`. Identificador canónico del perfil (mismo `profile_id` utilizado en `executions` y `grading_job`). Expresión regular: `^[a-z0-9][a-z0-9-]*$`, longitud máxima 50 caracteres. |
| `display_name` | `VARCHAR(100)` | `NOT NULL`. Nombre amigable para mostrar en interfaces docentes (longitud máxima 100 caracteres). |
| `active` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` (un perfil nuevo no se ofrece hasta activarlo). Habilitación del perfil para nuevas configuraciones y corridas. |
| `image` | `VARCHAR(300)` | `NOT NULL`. Referencia completa de la imagen del runner fijada por digest SHA-256 (`^.+@sha256:[0-9a-f]{64}$`, regla canónica de `RunnerSpec.PINNED_IMAGE`). |
| `desktop_toolchain_image` | `VARCHAR(300)` | `NULL`. Referencia de la imagen toolchain del alumno en el entorno desktop (CON-402 de G05). Misma regla de fijación por digest (`^.+@sha256:[0-9a-f]{64}$`) si no es nulo. |
| `desktop_alignment_note` | `TEXT` | `NULL`. Nota explicativa de la discrepancia temporal entre la imagen de corrección y la toolchain del desktop del alumno (propuesta v3.3, decisión 2). |
| `cpus` | `NUMERIC(6,2)` | `NOT NULL`. Cuota de CPU asignada al contenedor del runner. Restricción: `CHECK (cpus > 0 AND cpus <= 1024)` (tope de `ManifestLimits.MAX_CPUS`). |
| `pids` | `INTEGER` | `NOT NULL`. Límite de procesos concurrentes. Restricción: `CHECK (pids >= 1 AND pids <= 1048576)` (tope de `ManifestLimits.MAX_PIDS`). |
| `default_timeout_sec` | `INTEGER` | `NOT NULL`. Timeout por defecto en segundos si `grading.yml` lo omite. Restricción: `CHECK (default_timeout_sec >= 1 AND default_timeout_sec <= max_timeout_sec)`. |
| `default_memory_mb` | `INTEGER` | `NOT NULL`. Memoria por defecto en megabytes si `grading.yml` la omite. Restricción: `CHECK (default_memory_mb >= 1 AND default_memory_mb <= max_memory_mb)`. |
| `max_timeout_sec` | `INTEGER` | `NOT NULL`. Timeout máximo permitido para el perfil. Restricción: `CHECK (max_timeout_sec >= 1 AND max_timeout_sec <= 3600)`. Causa del tope: el agente fija un tope agregado de 86400 s (`RunnerLimits.MAX_TIMEOUT_SEC`), pero cada suite individual está acotada a 3600 s por `ManifestSuite.MAX_TIMEOUT_SECONDS`; se conserva 3600 s como la cota estricta y segura para el perfil. |
| `max_memory_mb` | `INTEGER` | `NOT NULL`. Memoria máxima permitida en megabytes para el perfil. Restricción: `CHECK (max_memory_mb >= 1 AND max_memory_mb <= 65536)` (tope de `RunnerLimits.MAX_MEMORY_MB = 65536`). |
| `timeout_options_sec` | `JSONB` | `NOT NULL`. Arreglo JSON de enteros. Opciones de timeout ofrecidas en el selector de la interfaz docente (ej. `[10, 20, 30, 60, 120]`). |
| `memory_options_mb` | `JSONB` | `NOT NULL`. Arreglo JSON de enteros. Opciones de memoria ofrecidas en el selector de la interfaz docente (ej. `[256, 512, 1024]`). |
| `card_types` | `JSONB` | `NOT NULL`. JSON con los tipos de tarjetas soportados por el perfil y las reglas de sus selectores (sección 4). En PostgreSQL es `JSONB`; en H2 (perfiles `dev` y `test`, sin Flyway) lo crea Hibernate como `JSON` desde la entidad. |
| `tool_version` | `VARCHAR(50)` | `NULL`. Versión de la herramienta que trae la imagen (el `VERSION` de la imagen, p. ej. `images/java21-junit/VERSION`). `CHECK` de no vacío. La agrega `V44` (HU-12.3-T2); `java21-junit` se siembra con `1.2.2`. Se congela en `grading_job.tool_snapshot` al aceptar cada evaluación (D66). |
| `created_at` | `TIMESTAMP WITH TIME ZONE` | `NOT NULL DEFAULT CURRENT_TIMESTAMP`, solo lectura para Hibernate (mismo estilo que `grading_job`). |
| `updated_at` | `TIMESTAMP WITH TIME ZONE` | `NOT NULL DEFAULT CURRENT_TIMESTAMP`. La escribe el adaptador con el `Clock` de la aplicación. |

#### 3. Invariantes del modelo

1. **Límites de tiempo:** `1 <= default_timeout_sec <= max_timeout_sec <= 3600`.
2. **Límites de memoria:** `256 <= default_memory_mb <= max_memory_mb <= 65536`. El piso de 256 (#549) se valida en el dominio (`GradingProfile.MIN_MEMORY_MB`) y en la base: la migración `V41` lleva a 256 las filas existentes por debajo y sube el `CHECK` `chk_grading_profile_memory` a `>= 256`. Ver `03-aislamiento.md` §9.
3. **Lista de opciones de timeout (`timeout_options_sec`):** Colección no vacía, con enteros en orden estrictamente ascendente, contenidos en el rango `1..max_timeout_sec`, y que contiene obligatoriamente el valor `default_timeout_sec`.
4. **Lista de opciones de memoria (`memory_options_mb`):** Colección no vacía, con enteros en orden estrictamente ascendente, contenidos en el rango `256..max_memory_mb`, y que contiene obligatoriamente el valor `default_memory_mb`.
5. **Tipos de tarjeta (`card_types`):** Colección no vacía que define al menos un tipo de tarjeta de prueba.

**Dónde se valida cada regla.** Son `CHECK` de base de datos: el formato de `id`, el digest de `image` y de `desktop_toolchain_image`, los rangos de `cpus` y `pids`, los límites de tiempo y de memoria (invariantes 1 y 2, con `max_timeout_sec <= 3600` y `max_memory_mb <= 65536`) y que los tres campos JSON sean arreglos y `card_types` no esté vacío. Se validan solo en el dominio (`GradingProfile`), porque no se pueden expresar como `CHECK` portable entre PostgreSQL y H2: el orden ascendente de las opciones, que contengan el valor por defecto y que estén dentro de `1..max` (invariantes 3 y 4), y el contenido de `card_types` (selector `classes`, `format` conocido, `max` hasta 100). `display_name` no es único y `active` no lleva índice: la tabla tiene decenas de filas como máximo.

#### 4. Especificación JSON de `card_types`

Cada perfil define dinámicamente qué modalidades de prueba admite el builder docente. El esquema de `card_types` consiste en una lista de objetos `{id, label, selectors[]}`:
- `id`: Identificador del tipo de tarjeta (`methods`, `class`).
- `label`: Etiqueta visible en español por defecto ("Métodos específicos de una clase", "Clase completa"). El Front-End puede traducirla o localizarla a partir del `id`.
- `selectors[]`: Arreglo de selectores `{field, label, format, min, max}`:
  - `field`: Clave admitida en el manifiesto (`classes` o `methods`, según `GradingYamlParser.ALLOWED_SELECT_KEYS`).
  - `label`: Nombre de visualización del campo ("Clase", "Métodos").
  - `format`: Regla sintáctica de validación: `java-binary-name` (verificado vía `GradingSelect.isValidBinaryClassName`), `java-identifier` (`GradingSelect.isValidJavaIdentifier`), `vitest-test-file` (`GradingSelect.isValidVitestTestFile`: archivo de test, `class_name` del reporte de Vitest) o `vitest-test-name` (`GradingSelect.isValidVitestTestName`: ruta `describe > it`, `method_name`). Los dos últimos son los de un perfil Vitest (`node22-vitest`): el `grading.yml` de ese perfil se valida con ellos y su manifiesto lleva `runner.kind: "vitest"`.
  - `min`: Cardinalidad mínima requerida de elementos.
  - `max`: Cardinalidad máxima permitida de elementos (`max <= 100`, respetando `GradingSelect.MAX_CLASSES_PER_SUITE` y `MAX_METHODS_PER_SUITE`).
  - **Invariante de tarjetas:** Todo tipo de tarjeta debe declarar obligatoriamente el selector `classes`. Para el tipo `methods`, se requiere exactamente 1 clase (`min: 1, max: 1`) y de 1 a 100 métodos (`min: 1, max: 100`). Para el tipo `class`, se requiere exactamente 1 clase (`min: 1, max: 1`).

Ejemplo completo de configuración para `java21-junit`:

```json
[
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
]
```

#### 5. Imagen de ejecución vs. toolchain de escritorio

- **Imagen del runner (`image`):** Es la imagen con la que el Sandbox compila y evalúa las soluciones dentro del contenedor efímero.
- **Imagen del desktop (`desktop_toolchain_image`):** Es la imagen toolchain del entorno del alumno provista por G05 (contrato CON-402, `propuesta-sandbox-entorno-evaluacion.md` §3 línea 55). Tiene propósito meramente informativo para la UI y el docente; el motor del Sandbox no la descarga ni la ejecuta. En la semilla inicial se establece en `NULL` hasta que G05 certifique y publique sus digests.
- **Convivencia y registry:** La discrepancia temporal entre ambas imágenes se acepta formalmente y queda documentada en el catálogo en la columna `desktop_alignment_note` (propuesta v3.3, decisión 2). Respecto al registry, la decisión está tomada: se adoptará un único registry centralizado para todas las imágenes de la plataforma, quedando a definir cuál utilizar (propuesta v3.3, decisión 3).

#### 6. Semilla inicial (Seed) `java21-junit`

La migración siembra una sola fila, la del perfil inicial `java21-junit` descrito abajo. `java21-pmd` y `java21-checkstyle` no se siembran en V21. El plan del sprint (`doc-sandbox/historias-usuario/sprint-3-2026-10-15.md`, parte 2, historia «HU-8.1 Catálogo de perfiles en base de datos», tarea de datos iniciales) dice que «quedan deshabilitados hasta tener límites y manifiesto». Esta implementación los deja fuera de la migración en lugar de sembrarlos con `active = false`: una fila exige una imagen fijada por digest (el `CHECK` de `image`) y esos perfiles aún no la tienen. Para el usuario el efecto es el mismo (el perfil se rechaza como no soportado). Cuando se incorporen, entrarán con `active = false` hasta contar con runner probado, límites definitivos y soporte de manifiesto. Es una decisión a validar con el equipo.
- `id`: `java21-junit`
- `display_name`: `Java 21 + JUnit 5`
- `active`: `TRUE`
- `image`: `ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65` (V21 sembró `ebc3624f…`; V29 lo alinea con el digest que descarga el pipeline en su variable `RUNNER_IMAGE`: el agente crea el contenedor con la imagen del perfil y no hace pull, así que ambos deben coincidir)
- `desktop_toolchain_image`: `NULL`
- `desktop_alignment_note`: `'The grading image and the desktop toolchain differ; see decision 2 in doc-sandbox/arquitectura/02-arquitectura.md.'` (el texto exacto que siembra V21; la explicación completa está en la sección 5 y en la decisión 2 de la propuesta v3.3)
- `cpus`: `2`
- `pids`: `512`
- `default_timeout_sec`: `120`
- `default_memory_mb`: `1024`
- `max_timeout_sec`: `120`
- `max_memory_mb`: `1024`
- `timeout_options_sec`: `[10, 20, 30, 60, 120]`
- `memory_options_mb`: `[256, 512, 1024]`
- `tool_version`: `1.2.2` (V44; es el `VERSION` de `images/java21-junit`)
- `card_types`: JSON especificado en la sección 4.

#### 7. Semántica del estado `active` y administración (HU-8.2)

Estado actual: el campo `active` (migración `V21`, HU-8.1-T2), el endpoint docente `GET /grading/profiles` (HU-8.1-T4) y los endpoints de administración en `${app.api.private-path}/admin/grading/profiles` (HU-8.2-T1) ya existen. El campo booleano `active` controla el ciclo de vida del perfil sin recurrir al borrado físico:
- **Un perfil nace inactivo por defecto:** En la creación por API (`POST`), el atributo `active` toma por defecto `false` si no se envía explícitamente, asegurando que un nuevo perfil no sea visible para los profesores hasta que el operador complete su validación.
- **`active = false`:** El perfil no se ofrece en el endpoint público docente `GET /grading/profiles`. Cualquier solicitud de corrida en `POST /executions` que especifique dicho perfil es rechazada de inmediato con `SANDBOX_UNSUPPORTED_LANGUAGE`. Igualmente, la validación de cualquier manifiesto `grading.yml` nuevo que lo referencie falla preventivamente.
- **Persistencia inmutable:** Las filas de perfiles nunca se eliminan de la base de datos (`DELETE` prohibido), dado que las filas históricas de `grading_job` y `executions` guardan el `profile_id` como texto. Hoy no hay clave foránea (ni V1 ni V13 la declaran) y HU-8.1-T2 no la agrega: la integridad es lógica y se garantiza no borrando nunca un perfil.
- **Evaluaciones ya aceptadas (D66):** `active = false`, un cambio de imagen o de límites, o incluso la baja de un perfil no alteran una evaluación ya aceptada: lleva su `tool_snapshot` y ni el despacho ni el reclamo consultan el catálogo. Solo las filas anteriores a `V44` lo leen, hasta su primer reclamo: ahí se congelan juntas la imagen y el snapshot.
- **Endpoints de administración (`GradingProfileAdminController`):** Bajo `${app.api.private-path}/admin/grading/profiles` y protegidos por `@PreAuthorize(RoleExpressions.REQUIRES_ADMIN)` (rol `ADMIN` configurable vía `app.security.roles.admin`), un operador puede listar todos los perfiles (`GET`), consultar uno por id (`GET /{id}`), crear (`POST`), modificar atributos preservando `id` y `active` (`PUT /{id}`), y alternar el estado con operaciones idempotentes (`POST /{id}/activate` y `POST /{id}/deactivate`).
- **Guardia de concurrencia `SANDBOX_PROFILE_IN_USE` (409):** Desactivar un perfil o reducir sus topes máximos (`max_timeout_sec`, `max_memory_mb`) mediante `PUT` se rechaza si existen jobs en vuelo en estado `DISPATCHED` o `RUNNING` (`countByProfileIdAndStateIn(id, ["DISPATCHED", "RUNNING"]) > 0`), previniendo alterar el contexto de ejecuciones activas.
- **Auditoría de operaciones:** Cada mutación exitosa emite un log a nivel `INFO` con el nombre del administrador autenticado (`Authentication.getName()`), la acción realizada y la lista de campos alterados.

#### 8. Decisiones arquitectónicas registradas

Decisiones de la propuesta v3.3 ([`11-frontend-configuracion-desafios.md`](./11-frontend-configuracion-desafios.md), §1.1). Ese documento ya está en `develop`. Su numeración es propia de la propuesta y no corresponde a los D1 a D32 del registro de `README.md` (por ejemplo, D14 del registro es "Un único documento para la API"):
- **Propuesta v3.3, decisión 1 (Catálogo de imágenes editable):** La configuración de los perfiles de ejecución vive en una tabla editable de la base de datos (`grading_profile`). Dar de alta perfiles o rotar un digest de corrección no requiere volver a compilar ni desplegar el servicio (HU-8.2-T2). El cambio rige para las evaluaciones que se acepten desde entonces: HU-8.2 hacía que un job despachado y no reclamado viera el digest nuevo, y eso ya no es así. Desde `V44` cada evaluación congela imagen, versión y límites al aceptarse (`grading_job.tool_snapshot`, D66); solo las filas anteriores a `V44` (snapshot nulo) leen el catálogo vivo hasta su primer reclamo, cuando se congelan juntos `runner_image` y el snapshot completo (`V33`, #396; D66).
- **Propuesta v3.3, decisión 2 (Alineación con el desktop CON-402 de G05):** Se acepta formalmente que la imagen de corrección del runner (`image`) difiera de la toolchain del alumno en el desktop (`desktop_toolchain_image`), documentando la diferencia en el catálogo mediante la columna `desktop_alignment_note`. El campo es meramente informativo y contractual (`propuesta-sandbox-entorno-evaluacion.md:55`), el Sandbox no lo ejecuta ni lo descarga, y permanece en `null` hasta que G05 certifique y publique sus digests.
- **Propuesta v3.3, decisión 3 (Registry de imágenes):** Decisión tomada: se adoptará un único registry centralizado para todas las imágenes de la plataforma; cuál utilizar queda a definir.
- **Propuesta v3.3, decisión 14 (Campo `image` del `grading.yml`):** El campo `image` se elimina del manifiesto y queda deprecado y opcional (se ignora con log de advertencia para preservar compatibilidad con entregas existentes). La imagen de corrección la define exclusivamente el perfil activo en el catálogo. HU-12.3-T3 la mantiene (acordado con el equipo el 24/10/2026): `image` no se rechaza; lo que impide mezclar tests y análisis en un `grading.yml` son las claves cerradas del formato y un perfil por evaluación (`06-api.md` §2.10 y §5).

**Nota del modelo (H2).** En los entornos de prueba y desarrollo con base en memoria H2 (sin Flyway), la inicialización del catálogo se hace con `data.sql`, que carga la misma fila que V21; `GradingProfileSeedConsistencyTest` verifica que coincidan. Esta nota no es una decisión de la propuesta v3.3: es una consecuencia de usar H2 en esos perfiles. La tarea de datos iniciales es HU-8.1-T2 en la numeración de Taiga (ver la sección 10).

#### 9. Preguntas abiertas y decisiones pendientes

| Tema | Estado / Definición | Responsable |
|---|---|---|
| Registry centralizado de imágenes (propuesta v3.3, decisión 3) | Decisión tomada (único registry para todas las imágenes). Pendiente de acordar el host del registry definitivo de la cátedra/plataforma. | Equipo de Infraestructura / G08 |
| Toolchain de desktop G05 (`desktop_toolchain_image`) | Pendiente de publicación de los digests certificados por parte de G05. En el seed permanece en `NULL` (con nota explicativa en `desktop_alignment_note`). | G05 (Desafíos Prácticos) |
| Perfiles `java21-pmd` y `java21-checkstyle` | No se siembran en V21 (el plan del sprint dice «quedan deshabilitados»; ver la sección 8): una fila exige imagen por digest y aún no la tienen. Entrarán con `active = false` en una migración futura. Decisión a validar. | G08 (Sandbox) |
| Decisiones C1, C2, C3 y C8 | Decisiones pendientes de registrar: fuente no encontrada en `develop`, incluida la propuesta v3.3 ([`11-frontend-configuracion-desafios.md`](./11-frontend-configuracion-desafios.md)); consultar a Bautista Chamorro (creador de la tarea). | Bautista Chamorro / Coordinador |

#### 10. Nota sobre numeración de tareas (Taiga vs. plan de sprint)

Existe una discrepancia de numeración entre el borrador preliminar del plan de sprint (`doc-sandbox/historias-usuario/sprint-3-2026-10-15.md`, parte 2, historia «HU-8.1 Catálogo de perfiles en base de datos») y la asignación autoritativa en Taiga:
- En el plan de sprint, T1 figuraba como "Migración", T2 como "Datos iniciales" y T4 como "Manifiesto dinámico".
- En Taiga (y en este documento de arquitectura), la numeración autoritativa es:
  - **HU-8.1-T1:** Modelo del catálogo (este documento de arquitectura, tarea Taiga #9912).
  - **HU-8.1-T2:** Migración de base de datos (`grading_profile` en V21) y semilla inicial (`data.sql` en H2).
  - **HU-8.1-T3:** Autorización docente y roles (`X-User-Roles`).
  - **HU-8.1-T4:** Endpoint `GET /grading/profiles`.
  - **HU-8.1-T5:** Validador de perfiles e imagen deprecada.

#### 11. Auditoría persistente de mutaciones de perfiles (Issue #403)

Cada mutación administrativa sobre el catálogo (`create`, `update`, `activate`, `deactivate`) se registra de forma persistente y atómica en la tabla `grading_profile_audit` (migración `V35__create_grading_profile_audit_table.sql`):

| Columna | Tipo | Descripción |
|---|---|---|
| `id` | `BIGSERIAL PRIMARY KEY` | Identificador único de auditoría. |
| `profile_id` | `VARCHAR(50) NOT NULL` | Identificador del perfil afectado. |
| `action` | `VARCHAR(50) NOT NULL` | Acción ejecutada (`CREATE`, `UPDATE`, `ACTIVATE`, `DEACTIVATE`). |
| `author` | `VARCHAR(100) NOT NULL` | Identificador autenticado del operador (`X-User-Id` o `anonymous`). |
| `before_state` | `JSONB` | Snapshot acotado del perfil antes de la mutación (`null` en `CREATE`). |
| `after_state` | `JSONB` | Snapshot acotado del perfil tras la mutación (`null` en borrados). |
| `created_at` | `TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP` | Fecha y hora UTC del registro. |

Índice: `idx_grading_profile_audit_profile_created` sobre `(profile_id, created_at)`.

**Garantías y principios de seguridad:**
1. **Atomicidad:** La auditoría se escribe dentro de la misma transacción de base de datos que la mutación del perfil (`GradingProfileAdminService`). Si la mutación o la auditoría fallan, la transacción completa se revierte.
2. **Idempotencia:** Operaciones no mutantes (como activar un perfil que ya está activo o desactivar uno ya inactivo) no insertan registros adicionales en la auditoría.
3. **Ausencia de secretos:** El snapshot (`ProfileAuditSnapshot`) únicamente captura atributos públicos y estructurales del catálogo de perfiles (nombre, imagen runner, límites de CPU/memoria/pids, timeouts y card types). Nunca contiene credenciales, contraseñas ni tokens de autenticación.
4. **Inventario de mutaciones:** En el Sandbox actual únicamente existen las operaciones de alta, edición, activación y desactivación. No existen endpoints ni caminos de borrado, clonación ni sincronización de perfiles.

### Versión de PostgreSQL en los tests

Los tests de integración corren contra `postgres:16-alpine`, la versión de producción (`sandbox-db`). El `db` de `.compose/docker-compose.yml` sigue en `postgres:15-alpine` a propósito: subirlo rompe los volúmenes locales ya creados con la 15. La imagen y el contenedor viven solo en `AbstractPostgresTest` (`api/src/test`): se levanta un único contenedor por JVM de tests y cada clase recibe una base de datos vacía propia; `AbstractPostgresMigrationTest` extiende esa base y es el único lugar con el `migrate()` de Flyway. Las clases con migraciones por etapas (`Flyway.target`) o con Flyway de Spring extienden la base sin migrar y conservan su propio flujo. Solo dos clases mantienen un contenedor independiente: `ReadinessBehaviorIntegrationTest` (detiene su contenedor) y `DryRunChallengeLimitIntegrationTest` (base y credenciales propias). `PostgresTestConventionsTest` hace cumplir la regla y lista esas excepciones con su motivo.

## Abierto

| # | Pregunta | Quién la cierra |
|---|---|---|
| **A11** | *(Retirada)* Nombres físicos de la cola de trabajo, el exchange, la routing key y la DLQ | La cola RabbitMQ se retiró (issue 205) |
