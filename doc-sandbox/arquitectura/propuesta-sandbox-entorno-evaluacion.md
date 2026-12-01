# Rol del Sandbox en el nuevo entorno de evaluación (app de escritorio)

> **Estado:** borrador interno de G08 (Tema 06, Sandbox). No está revisado con G05 (T05, desafíos prácticos), DP ni la cátedra.
> **Fecha:** 04/10/2026 (primera versión: 03/10/2026).
> **Fuentes:** notas de la reunión con la cátedra; specs de G05 en `specs desafios practicos/` (README, `toolchain-runner`, `git-proxy`, `assessment-session`, `desktop-app`, `shared-contracts`, `timeline-evidence`); código de `tpi-sandbox` (`develop`); prototipo `gha-grading-lab`; documentación de Classroom 50. Material de estudio de los CI en `guia-jenkins-github-actions.md`. Lo que no está verificado se marca **[a confirmar]**.
> **Alcance:** qué cambia para el Sandbox. La app de escritorio, el proxy de git, la telemetría y la IA son de otros grupos y solo aparecen como contexto.
> **Antes y después:** todo lo decidido antes del 03/10/2026 está pendiente de reevaluación. Lo que se apoya en acuerdos anteriores se marca **[pre-pivot]**.

## Resumen

- **Seguimos siendo el motor de corrección en el servidor.** **Decidido:** la nota oficial sale de una corrida en el servidor (el CI, disparado por el Sandbox), nunca de la PC del alumno, y se calcula **fuera del CI**, cuando llega el resultado, a partir del archivo de configuración del profesor (`grading.yml`). Las specs de G05 ya lo plantean así: *"the grade stays anchored to the Sandbox"*.
- **El contrato con G05 cambia.** Proponemos que G05 deje de mandarnos el código y nos mande **dónde está** (`repo + sha`), y que nosotros lo descarguemos de GitHub junto con los tests ocultos (opción B).
- **La corrección pasa a ejecutarse en un CI.** **Decidido:** abordamos los dos. **GitHub Actions es el principal y Jenkins es el respaldo** para cuando no quedan minutos de Actions. Ya hay un prototipo de Actions que corre JUnit aislado. La ejecución actual en nuestros servidores queda **solo como transición**.
- **Un contrato común para cualquier CI:** el CI solo arranca un agente nuestro con un `job_id`; el agente pide el material al Sandbox, ejecuta aislado y devuelve el resultado. Cambiar de CI es cambiar un adaptador.
- **Trabajo nuevo:** publicar las imágenes de runner por digest para la app de escritorio, cerrar dos diferencias entre local y corrección (red y servicios) y definir cómo configura el profesor la corrección (`grading.yml`).
- **Pendiente:** quién aplica el puntaje, el Sandbox o G05.

## 1. Contexto: la propuesta

Para bajar el consumo de CPU de la plataforma al compilar y correr Java, la cátedra propuso una **app de escritorio (Electron)** que el alumno descarga e instala. Es una propuesta, todavía no es definitiva.

| Pieza | Qué hace | Grupo |
|---|---|---|
| App de escritorio | Valida Docker y WSL, levanta un IDE aislado (tipo VS Code) en contenedores | DP |
| Proxy de git | El alumno nunca habla con GitHub; el backend pushea por él con una GitHub App | G05 |
| AI gateway | Toda interacción con la IA pasa por un proxy y queda registrada | G05 + T07 (LLM) |
| Telemetría | Registra cambios de archivos, git, terminal, builds e IA para que el profesor evalúe el proceso | G05 |
| Corrección | Corre los tests (visibles y ocultos) sobre lo entregado | **G08 (nosotros)** |

A nosotros se nos pidió investigar **Jenkins y GitHub Actions** como forma de configurar cómo se corren los tests, con puntaje por suite. La cátedra tomó como modelo a GitHub Classroom, que **GitHub discontinuó el 28/08/2026**. Su reemplazo, Classroom 50, lo usamos como referencia (sección 5).

## 2. Principio: hay dos ejecuciones distintas

| | Mientras el alumno programa | Corrección de la entrega |
|---|---|---|
| Dónde corre | En la PC del alumno, dentro de la app | En un CI disparado por el Sandbox |
| Tests | Solo visibles | Visibles + ocultos |
| Si el alumno lo manipula | No importa: es su feedback | La nota deja de valer |
| Responsable | DP / G05 (componente `toolchain-runner`) | **G08** |

> **Decidido (04/10/2026). Por qué la nota no puede salir de la PC del alumno:** las notas de la reunión mencionan "un CI tipo Jenkins en la compu del alumno" para las correcciones. Eso contradice el requisito "no se debe poder vulnerar": quien es administrador de la máquina controla el contenedor, los tests y el resultado que se envía. La corrida local sirve como feedback; la nota sale del servidor.

La mayor parte del ahorro de CPU viene de mover el ciclo de desarrollo (cada build y cada test que el alumno lanza mientras programa) a su PC. La corrección queda en **una corrida por entrega**, y al moverla a un CI la plataforma deja de ejecutar código de alumnos.

## 3. Qué dicen las specs de G05 sobre nosotros

| Referencia | Qué dice | Qué implica para nosotros |
|---|---|---|
| GIT-014 (Submit congela el SHA enviado) | Al entregar se congela el último commit pusheado como `submittedSha` y *"the Sandbox MUST run that SHA"* | Corregimos un commit concreto |
| SES-015 (Congelamiento automático al vencer el plazo) | Si vence el plazo sin entregar, se congela el último push y se despacha la corrida del Sandbox | Mismo flujo, disparado por el plazo |
| GIT-012 (Separación de tests ocultos) | Los tests ocultos viven en un **repo privado separado**; *"the grading engine MUST read tests from the private repository"* | El motor de corrección (nosotros) lee los tests de ese repo |
| GIT-008 (Atestación de push) | *"Commit author metadata MUST NOT be trusted as identity; attribution comes from the session"* | Corregimos el SHA sin importar quién figura como autor |
| DSK-014 (Push periódico) | La app pushea cada 5 minutos si hay commits nuevos; lo no commiteado **no** se commitea solo | Lo no commiteado no es parte de la entrega |
| CON-400 (Esquema del `stack`) | Las imágenes de cada ejercicio se fijan **por digest**; red por defecto `ALLOWLIST` (Maven Central y npm); admite servicios (ej. postgres) y puertos | Tenemos que publicar digests y revisar la paridad |
| CON-402 (Alineación de imágenes) y RUN-011 (Alineación de imágenes en el runner local) | Las imágenes locales *deberían* ser las mismas con las que corrige el Sandbox | Lo local predice la nota |
| TML-016 (Bandera: digest de imagen no coincide) | El timeline del profesor marca `IMAGE_DIGEST_MISMATCH` si un digest no está en el `stack` | Un digest mal publicado genera falsas alertas |
| README, tabla "Cross-team asks" | Su único pedido a nosotros: *"Reuse runner images locally; no contract change"* | **No asumimos "sin cambio de contrato"** (ver sección 4.2) |

Jenkins y GitHub Actions no aparecen en ninguna spec de G05.

## 4. Propuesta

### 4.1 Lo que se mantiene

- `POST /api/sandbox/executions` con `Idempotency-Key` y la autorización M2M actual.
- El evento `ExecutionCompleted` en `sandbox.events` con el sobre de 6 campos (PR #123) **[pre-pivot]**. Se **extiende** con campos nuevos y se traducen los estados del agente (ver "Estados y evento de salida", sección 4.6).

### 4.2 Contrato nuevo con G05: `repo + sha` (opción B)

**Qué es `repo + sha`.** Cada commit de git tiene un identificador único de 40 caracteres (el SHA) que apunta a una foto exacta e inmutable del código. Antes G05 nos mandaba el código *adentro* de la request (`files[]` con `path`, `role` y `content`); esa forma se retiró de la API el 09/10/2026 (issue 205, PR B). Con la opción B nos manda **la dirección**: en qué repo y en qué commit está. Es pasar de mandar el paquete a mandar el número de seguimiento.

Usamos el SHA y no "la última versión" porque el alumno podría seguir commiteando después de entregar. Con el SHA corregimos exactamente lo entregado, y corregir dos veces el mismo SHA da el mismo código.

**Request propuesta** [a confirmar con G05]:

```json
POST /api/sandbox/executions
{
  "profileId": "java21-junit",
  "studentId": "...",
  "courseId": "...",
  "attemptId": "...",
  "source": { "repo": "tpi-org/alumno-123-ej4", "sha": "3f9a1c2e..." },
  "tests":  { "repo": "tpi-org/private-tests", "sha": "8b7d...", "path": "challenges/ej4" }
}
```

| Campo / regla | Motivo |
|---|---|
| `tests.sha` fijado | Si G05 cambia un test oculto, recorregir una entrega vieja usa los mismos tests que la original. La nota es reproducible |
| `attemptId` | La idempotencia pasa a ser por intento + SHA: la misma entrega se corrige una sola vez aunque G05 reintente |
| `ExecutionCompleted` devuelve el `sha` corregido | G05 asocia el resultado al intento sin ambigüedad |
| Regla de mezcla | Si el alumno crea un archivo en la misma ruta que un test oculto, **el test oculto lo pisa**. Si no, podría reemplazar un test por uno que siempre pasa |

**Qué tenemos que construir:**

1. **Credencial de solo lectura sobre GitHub.** Necesitamos un acceso con permiso **Contents: read** y nada más. **A definir con G05**, que mantiene la GitHub App: si usamos la suya o una propia. Los tokens de instalación duran 1 hora: se piden por corrida y no se guardan.
2. **Descarga en el Sandbox.** El Sandbox baja `source.sha` y `tests.sha` (por ejemplo con `GET /repos/{owner}/{repo}/tarball/{ref}`) y se los sirve al agente del CI como tarballs (sección 4.6). **El CI nunca toca GitHub ni tiene sus credenciales**, y el token nunca llega a donde corre el código del alumno.

   **Decidido (04/10/2026): quién descarga y dónde se guarda.** La descarga la hace el **proceso asíncrono interno del Sandbox** (el coordinador del ciclo de vida, sección 4.6), **antes de despachar el CI**. Si GitHub falla o hay límite de llamadas, el job queda pendiente con reintento y no consume minutos de Actions. La credencial de GitHub queda en un componente interno, nunca en el que está expuesto al CI. Los tarballs se guardan en **PostgreSQL** hasta que el agente los pide, con retención acotada tras el estado terminal del job. Tamaño máximo de repo **[a medir]**. Se descartó descargar en la API al recibir el pedido (ata el 202 a la latencia de GitHub, sin reintentos) y descargar cuando el agente lo pide (la credencial quedaría en el componente expuesto al CI).
3. **Manejo de errores nuevos:**

   | Caso | Resultado |
   |---|---|
   | Repo o SHA inexistente, o sin acceso | Falla de infraestructura, **no** nota cero |
   | GitHub caído o rate limit | Reintento con backoff; la ejecución queda pendiente |
   | Repo demasiado grande | Rechazo por límite de tamaño (valor **[a medir]**) |

4. **Migración.** G05 estaba integrado con `files[]`. **Decidido:** migramos a `source` lo antes posible, con las dos formas (`files` o `source`) solo mientras durara la migración. **Hecho en el código (PR B, issue 205):** `POST /executions` acepta solo `source`; `files` se rechaza como clave desconocida con `400 INVALID_REQUEST_BODY`. No se esperó la confirmación de G05: G05 rehízo su integración desde cero y la comunicación vieja con ellos ya no se mantiene (issue 205, 09/10/2026; ver la sección 4.5).

**Opción B frente a la opción A** (la A era que G05 descargue todo y nos lo mande en `files[]` como hoy):

| | Opción B |
|---|---|
| ✅ | Corregimos exactamente lo que está en GitHub; nadie en el medio puede alterar el código |
| ✅ | Requests chicas: sin problemas con el límite de tamaño de body del gateway |
| ✅ | Los tests ocultos no viajan por la API de G05 |
| ✅ | Cumple literalmente GIT-012: el motor de corrección lee el repo privado |
| ❌ | Custodiamos una credencial |
| ❌ | Dependemos de que GitHub esté disponible para corregir |
| ❌ | Si usamos la GitHub App de G05, compartimos su cupo de llamadas con el proxy de git (lo tienen como punto abierto 2 de `git-proxy`). Con una App propia no: el cupo es por instalación ([docs de GitHub](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api)) |
| ❌ | Más trabajo nuestro: descarga, mezcla, errores nuevos y transición |

**GitHub App: propia o la de G05** [a definir con G05, que mantiene la App]. Insumo para la conversación:

*App propia (solo lectura, instalada en la organización de los repos):*

| | Detalle |
|---|---|
| ✅ Mínimo privilegio | La App de G05 tiene permisos de escritura (crea repos y pushea por el alumno). La nuestra solo tendría Contents: read; si se filtra, nadie puede escribir |
| ✅ Cupo de llamadas propio | El cupo es por instalación ([docs de GitHub](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api)). No competimos con el proxy de git al vencer un plazo, cuando llegan todas las entregas juntas |
| ✅ Sin dependencia de G05 en tiempo de ejecución | Corregir no requiere que su backend esté disponible; caídas y rotaciones de clave quedan aisladas |
| ✅ Trazabilidad | El registro de auditoría de GitHub distingue qué hizo cada App |
| ✅ GIT-012 literal | El motor de corrección lee el repo privado con identidad propia |
| ❌ Instalación por un admin | La tiene que aprobar el dueño de la organización o G05 (una sola vez) |
| ❌ Alcance amplio en la práctica | Como los repos de alumnos se crean todo el tiempo, la instalación tendría que cubrir "todos los repositorios" de la organización. Leeríamos más de lo necesario, salvo que la organización se use solo para esto |
| ❌ Custodia de una clave privada | Guardarla, rotarla y responder a una filtración queda a cargo nuestro |
| ❌ Una pieza más | Dos Apps para mantener y explicar |

*Usar la App de G05:*

| Variante | Evaluación |
|---|---|
| G05 nos comparte la clave privada | Desaconsejado: tendríamos una credencial con permisos de escritura |
| G05 nos emite tokens de solo lectura (la API permite limitar el token a ciertos permisos y repos: `contents: read` sobre los dos repos de la corrida) | Seguro, pero G05 pasa a ser una dependencia en cada corrección y se comparte su cupo de llamadas |

**Postura de G08:** App propia. Si G05 prefiere mantener una sola App, la alternativa aceptable es que nos emita tokens de solo lectura por corrida.

### 4.3 Publicar las imágenes de runner por digest

- Publicar `java21-junit`, `java21-pmd` y `java21-checkstyle` en un registry del que la app de escritorio y el CI puedan descargarlas **[registry a definir]**.
- Referenciarlas por digest (`imagen@sha256:...`), como exige CON-400. Hoy las usamos por tag (`1.2.2`).
- Mantener un **catálogo perfil → digest** para que G05 y T02 armen el `stack` de cada ejercicio con el mismo digest con el que corregimos.

### 4.4 Paridad entre local y corrección

Dos diferencias verificadas en el código que harían que algo pase en local y falle al corregir:

| Diferencia | Sandbox hoy | `stack` de G05 | Consecuencia |
|---|---|---|---|
| Red | `withNetworkMode("none")` (`ejecutor/.../containers/ContainerSpec.java:114`) | `ALLOWLIST` por defecto, con Maven Central | En local Maven descarga dependencias; en la corrección no |
| Servicios | Un solo contenedor, sin servicios | Admite servicios (ej. postgres) y puertos | Un ejercicio con base de datos no se puede corregir |

Propuesta:

- **Red:** los ejercicios corregibles usan dependencias ya incluidas en la imagen, o declaran `egress: NONE` en el `stack`. No abrimos red al corregir.
- **Servicios:** fuera de la primera etapa, y dicho explícitamente. Solo ejercicios Java sin servicios.

### 4.5 Ejecución de la corrección en un CI

**Decisión (04/10/2026):** la corrección pasa a ejecutarse en un CI y se abordan los dos: **GitHub Actions como principal y Jenkins como respaldo** para cuando no quedan minutos de Actions. Las comparaciones de la tabla de abajo siguen sirviendo para dimensionar cada uno, pero ya no deciden cuál se usa. G05 no necesita un CI para su diseño (solo habla con nuestra API), pero así la plataforma deja de gastar CPU también en la corrida de cada entrega.

**Prototipo de Actions (`gha-grading-lab`):** una corrida JUnit aislada terminó bien en 59 s, con las sondas de red y de credenciales bloqueadas.

```
GradingPipeline (puerto)
 ├─ GitHubActionsGrader   → PRINCIPAL (con prototipo)
 ├─ JenkinsGrader         → RESPALDO (sin minutos de Actions)
 └─ LocalDockerGrader     → RETIRADO (09/10/2026, issue 205: worker, ejecutor, RabbitMQ y files[] retirados)
```

| Adaptador | Estado | Condición |
|---|---|---|
| `GitHubActionsGrader` | **Principal** | Tiene prototipo; falta pasar la batería de conformidad completa (sección 4.6) y medir costo |
| `JenkinsGrader` | **Respaldo** | Falta prototipo; depende de tener dónde correrlo fuera de la plataforma. Tiene que pasar la misma batería |
| `LocalDockerGrader` | **Retirado** | Retirado el 09/10/2026 (issue 205: worker y ejecutor retirados; RabbitMQ y la rama `files[]` de la API retirados en el PR B) |

**Comparación:**

| | GitHub Actions | Jenkins |
|---|---|---|
| CPU | No consume CPU propia (corre en GitHub) | Consume CPU de donde corra. Hay que ver si puede correr en una máquina separada de la plataforma (ej. servidor de la facultad) |
| Costo | Minutos con cupo mensual en repos privados (Free 2.000; Team 3.000), según el plan de la organización **[a confirmar]**. GitHub Education da Team gratis a docentes verificados | Sin cupo de minutos, pero hay que instalar y mantener el servidor y sus agentes |
| Aislamiento | VM nueva por job + `docker run --network none` (probado en el prototipo) | Control total del agente y de la red |
| Operación | Nada que instalar ni actualizar | Controller, agentes, plugins y backups a cargo nuestro |
| Latencia | Cola + VM + descarga de imagen (59 s en total en el prototipo) | Agentes encendidos e imagen en caché **[a medir]** |

**Requisitos para cualquier CI:**

| Requisito | Motivo |
|---|---|
| La receta de corrección vive en un repo **privado** de la organización (Actions) o en nuestro Jenkins, nunca en el repo del alumno | En el repo del alumno vería el pipeline, de dónde salen los tests y los logs. Es el punto débil del autograding de Classroom 50 (y antes, de GitHub Classroom) |
| El código del alumno corre en nuestra imagen con `docker run --network none` | Los runners de GitHub tienen internet. Sin esto, el código del alumno podría sacar los tests ocultos o el token |
| El CI recibe solo un `job_id` opaco | En Actions los inputs quedan visibles en el historial; nada sensible viaja por ahí |
| El agente llega a la API solo por un camino autenticado y acotado a las rutas de corrección | Ver "Conectividad y autenticación del agente" (sección 4.6) **[decidido 08/10/2026]** |

**Paso al respaldo (decidido 04/10/2026):** Actions sin minutos acepta el despacho pero el job no arranca **[a confirmar en el prototipo]**, así que el agente nunca pide el manifiesto. El ciclo de vida del job (sección 4.6) ya detecta ese caso.

| Regla | Definición |
|---|---|
| Cuándo se pasa | Si el agente no pide el manifiesto dentro de **T minutos** desde el despacho a Actions. Valor inicial: T = 3 min **[a medir]** (la corrida completa del prototipo tardó 59 s). T cubre el arranque del job en Actions; ya no incluye ninguna unión a la tailnet (sección 4.6) |
| Job de Actions abandonado | Se cancela por API. Si arrancara tarde, el reclamo único del manifiesto impide un segundo resultado. *Propuesta:* como `workflow_dispatch` responde 204 sin id de corrida y un job que nunca arrancó tampoco reclamó, el workflow usa `run-name: grade <job_id>` para encontrar la corrida al listarlas |
| Diagnóstico (*propuesta*) | Una falla de conectividad con el dominio público (dominio caído, ruta mal registrada en el Gateway, módulo caído) también se ve como "no arrancó" y pasa a Jenkins (o a `INFRA_FAILED` mientras no exista el respaldo). Para que no quede oculta detrás del corte preventivo, el Sandbox consulta el estado de la corrida por la API de GitHub y registra la causa |
| Corte preventivo | Tras un paso a Jenkins, los jobs siguientes van **directo a Jenkins** durante un período (ej. 30 min) y luego se vuelve a probar Actions. Evita que, al vencer un plazo, cada entrega espere T minutos |
| Si Jenkins tampoco arranca | `INFRA_FAILED`: la entrega queda pendiente de reintento, **nunca** con nota cero |
| Caída de GitHub | Mismo tratamiento que la falta de minutos; la regla no distingue la causa |

Como el respaldo se usa poco, se le pasa la batería de conformidad en forma periódica para detectar si dejó de funcionar antes de necesitarlo.

**Condición para retirar el `LocalDockerGrader` (actualizada el 09/10/2026 en issue 205).** Se marca el `LocalDockerGrader` (`worker` y `ejecutor`) como retirado cuando el flujo de punta a punta funciona en el entorno desplegado (`request` -> `grading_job` -> `dispatch` -> `result` -> `ExecutionCompleted` en Kafka).

La segunda condición original, que G05 confirmara que ya no usa `files[]`, se descartó en el issue 205 (09/10/2026): G05 rehízo su integración desde cero y la comunicación vieja con ellos no se mantiene, así que no hacía falta esperarla.

Jenkins y el paso forzado quedan como una mejora posterior. RabbitMQ y la rama `files[]` de la API se retiraron en el PR B (issue 205): la `api` ya no depende de RabbitMQ, el compose no lo levanta y el outbox queda solo para `ExecutionCompleted`. Una vez retirado, el código se conserva hasta el final del cuatrimestre por si hay que volver atrás.

**Entregable:** la batería de conformidad de la sección 4.6 aprobada por los dos adaptadores y la comparación de costo, latencia y operación para dimensionar cada uno. Detalle técnico de cada CI en `guia-jenkins-github-actions.md`.

### 4.6 Contrato común para cualquier CI

La clave es **no hacer un contrato con cada CI, sino con un único agente nuestro que corre adentro de cualquiera de ellos**. El CI queda reducido a "una máquina que arranca nuestro contenedor".

```
G05 ──► POST /executions ──► GradingJob ──► GradingPipeline (puerto)
                                                 │
                         ┌───────────────────────┼───────────────────┐
                         ▼                       ▼                   ▼
                 GitHubActionsGrader       JenkinsGrader     LocalDockerGrader
                         │ "corré el job X"      │                   │
                         ▼                       ▼                   ▼
                ┌───────────────────────────────────────────────────────┐
                │ grader-agent (imagen nuestra, por digest): MISMO       │
                │ programa en todos                                      │
                │ 1. GET  manifiesto del job X                           │
                │ 2. GET  código + tests (tarballs servidos por el Sandbox)│
                │ 3. docker run --network none <runner>                  │
                │ 4. POST resultado del job X                            │
                └───────────────────────────────────────────────────────┘
```

Hay dos contratos, y ninguno depende del CI:

| Contrato | Entre | Qué define |
|---|---|---|
| **A. Puerto interno** (`GradingPipeline`) | El núcleo del Sandbox y cada adaptador | Cómo se pide "arrancá este job" |
| **B. Protocolo del agente** | La API del Sandbox y el `grader-agent` | Manifiesto, descarga de material y formato del resultado (HTTP, versionado) |

#### Contrato A: el puerto

```java
public interface GradingPipeline {
    /** Arranca el job. Idempotente por jobId: reintentar no duplica corridas. */
    DispatchReceipt dispatch(GradingJob job);

    /** Mejor esfuerzo: si el CI no soporta cancelar, el job vence por timeout. */
    void cancel(GradingJobId jobId);

    ExecutorKind kind();   // GITHUB_ACTIONS | JENKINS | LOCAL_DOCKER
}
```

No hay `getResult()`: el resultado no se consulta al CI, llega por el contrato B. Así ningún adaptador tiene que saber leer los logs ni la API de resultados de su CI.

| Adaptador | `dispatch` |
|---|---|
| GitHub Actions | `POST /repos/{owner}/{repo}/actions/workflows/grade.yml/dispatches` con `inputs: { job_id }`. Responde `204` sin cuerpo; el id de corrida sale del token OIDC al reclamar el manifiesto (sección "Conectividad y autenticación del agente") |
| Jenkins | `POST /job/grade/buildWithParameters?JOB_ID=...` con API token |
| LocalDocker | Lanza el `grader-agent` en nuestro host |

#### Contrato B: el protocolo del agente

1. **El CI recibe solo el `job_id`.** Ni repo, ni SHA, ni tests, ni credenciales. El mismo parámetro sirve para `workflow_dispatch` y para `buildWithParameters`, y el contrato puede crecer sin tocar el workflow ni el Jenkinsfile.
2. **El agente pide el manifiesto** (`GET /grading-jobs/{jobId}/manifest`, relativo a la URL base del módulo, `https://<dominio>/api/sandbox/public`), que dice qué imagen correr (por digest), con qué límites, de dónde bajar el material y a dónde devolver el resultado:

   ```json
   {
     "schema_version": 1,
     "job_id": "gj_01J...",
     "runner": {
       "image": "ghcr.io/tpi-org/runner-java21-junit@sha256:...",
       "limits": { "cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120, "max_result_bytes": 1048576 }
     },
     "material": {
       "source": "/grading-jobs/gj_01J.../source.tar",
       "tests":  "/grading-jobs/gj_01J.../tests.tar"
     },
     "overlay": "TESTS_OVERRIDE_SOURCE",
     "suites": [ ... ],
     "result": "/grading-jobs/gj_01J.../result"
   }
   ```

   El manifiesto lo define HU-3.1-T3 (`desglose-sprint-specs/E3-agente-y-modulo-correccion.md`), donde sus claves en `snake_case` siguen como **[propuesta]**. Los valores de `limits` son ilustrativos: los defaults del perfil están **[a definir]** en E3. Para el cuerpo del resultado (punto 4), `snake_case` está decidido en el diseño de HU-4.4 (`odd/tasks/hu-4-4-normalizacion-agente.md`, D4), como el resto del wire HTTP de la plataforma.

3. **El agente ejecuta siempre igual:** `docker run --rm --network none --read-only` con los límites del manifiesto. Es lo que hoy hace `ContainerSpec`, movido al agente.
4. **El agente devuelve el resultado** (`POST /grading-jobs/{jobId}/result`):

   ```json
   {
     "schema_version": 1,
     "job_id": "gj_01J...",
     "executor": { "kind": "GITHUB_ACTIONS", "run_id": "123456789", "run_url": "https://github.com/...", "agent_image": "...@sha256:..." },
     "runner_image_digest": "sha256:...",
     "durations_ms": { "download": 1800, "run": 41000, "total": 59000 },
     "status": "COMPLETED",
     "compilation": { "status": "OK" },
     "suites": [
       { "id": "basicos", "status": "COMPLETED",
         "discovered": [ { "class_name": "ej4.BasicTest", "method_name": "sumaPositivos" } ] },
       { "id": "bordes", "status": "TIMEOUT",
         "discovered": [ { "class_name": "ej4.EdgeTest", "method_name": "nullInput" } ] }
     ],
     "tests": [
       { "suite": "basicos", "class_name": "ej4.BasicTest", "method_name": "sumaPositivos", "tags": [], "status": "PASSED" },
       { "suite": "bordes", "class_name": "ej4.EdgeTest", "method_name": "nullInput", "tags": ["edge"], "status": "FAILED" }
     ],
     "evidence": { "stdout": "...", "stderr": "...", "truncated": false }
   }
   ```

   El detalle del cuerpo (desde `status`) está en `odd/tasks/hu-4-4-normalizacion-agente.md`. El envoltorio (`schema_version`, `job_id`, `executor`, `runner_image_digest`, `durations_ms`) lo define HU-3.2-T3 y sus campos son tentativos.

   - `status` distingue el resultado del alumno de las fallas de infraestructura: `COMPLETED` (el runner terminó y lo informó por suite, aunque todas las suites hayan vencido), `TIMEOUT` (venció el tope **total** del job), `OOM` (el contenedor murió por memoria) e `INFRA_ERROR` (con `cause { code, detail }`). Solo `COMPLETED` lleva `compilation`, `suites` y `tests`. Un `INFRA_ERROR` nunca termina en nota cero.
   - **Reintentos del POST (issue #547):** ante un error de transporte, un timeout o un `502`/`503`/`504`, el agente reintenta el mismo cuerpo hasta 3 veces más (espera de 2 s, 4 s y 8 s; si llega `Retry-After` en segundos se usa el mayor, con tope de 10 s). Cada intento tiene un plazo de 15 s, así que la ventana completa dura a lo sumo unos 82 s: queda dentro del margen de 120 s que el watchdog de RUNNING suma al timeout del job. Es seguro porque la `api` toma como no-op un resultado repetido del mismo `claimed_run_id`. Un `400`, `409`, `413` o `500` no se reintenta. Recién agotados los reintentos se envía el `INFRA_ERROR` de reemplazo.
   - `runner_image_digest` permite verificar que se corrió la imagen pedida (conecta con TML-016).
   - `tests` es el **resultado normalizado por test** y es la única fuente del puntaje. El agente lo arma a partir de lo que genere el runner, así que cambiar de herramienta o de runner solo toca al agente. **Formato decidido (04/10/2026):**
     - **Un test es un método.** Si el método tiene varias invocaciones (por ejemplo, un test parametrizado), el agente las agrupa en una sola entrada: el método cuenta como aprobado solo si **todas** sus invocaciones aprobaron. Un parametrizado cortado por un timeout no aparece, porque el runner solo informa métodos que terminaron todas sus invocaciones (`10-contrato-cli-del-runner.md`), y el Sandbox lo cuenta `NOT_RUN`. En una suite `ERROR` ningún método cuenta como aprobado (contrato del runner, §7).
     - **Estados de un test:** `PASSED`, `FAILED` (falló una aserción), `ERROR` (excepción inesperada) y `SKIPPED`. Al puntuar, el Sandbox agrega `NOT_RUN` para un test seleccionado que no aparece en el resultado (por ejemplo, tras un timeout). Para el puntaje solo importa aprobado o no.
     - **Sin mensajes ni trazas de error** dentro de `tests`: un mensaje de aserción puede revelar el contenido de un test oculto. Quedan solo en `evidence`, para el profesor.
     - `tags` puede ir vacío si el runner no los informa (ver "Selección de tests", sección 4.7).
   - `compilation` dice si el código compiló. Un error de compilación es nota (`COMPLETED` sin suites), no infraestructura.
   - `suites` informa el **estado de ejecución de cada suite** (`COMPLETED`, `TIMEOUT`, `OOM`, `ERROR`), para distinguir "falló" de "no llegó a correr", y la lista de tests `discovered`, de la que sale el total de la suite. Es consecuencia de ejecutar los tests por suite (sección 4.7).
   - **Tamaño del resultado:** el cuerpo del resultado tiene un tope en bytes (`max_result_bytes` del manifiesto, nunca menor a 4096). Si lo supera, el agente primero recorta la evidencia (`stdout`, `stderr`); si lo que puntúa (`compilation`, `suites`, `tests`) no entra ni sin evidencia, se publica como `INFRA_ERROR`, nunca como nota cero. No hay tope por cantidad de tests: las entradas que no coinciden con ninguna selección del `grading.yml` se **ignoran** al puntuar, así que un resultado inflado no puede alterar la nota.
   - `evidence` lleva `stdout` y `stderr` del runner como **evidencia solo para el profesor**, no como fuente del puntaje. Los reportes crudos de la herramienta (por ejemplo JUnit XML) se suman ahí cuando el runner los genere.
   - **No trae puntaje:** el puntaje se calcula fuera del CI con el `grading.yml` (sección 4.7), así que no depende del CI elegido.

#### Contrato del runner (agente ↔ runner)

**Decidido (04/10/2026), a nivel de contrato.** El runner es el programa que corre dentro del contenedor aislado: compila el código del alumno, ejecuta los tests por suite y reporta. El agente lo lanza y recoge lo que dejó; no hay comunicación por red entre ambos (`--network none`).

```
Agente ── monta código + tests + suites.json (solo lectura) ──► Runner (contenedor)
Runner ── compila una vez, corre cada suite en secuencia ──► escribe el archivo de resultados
Agente ◄── lee el archivo, agrupa por método y arma `tests` y `suites` ──
```

| Parte | Contrato |
|---|---|
| **Entrada** | El agente arma un `suites.json` a partir del `grading.yml` (suites con su selección y su tope de tiempo) y lo monta junto con el código y los tests, todos **solo lectura**. Así el código del alumno no puede modificar los tests ni la lista de suites. El runner solo escribe en una carpeta de trabajo temporal y en la carpeta de salida |
| **Salida** | Un archivo de resultados con **un registro por invocación** (clase, método, tags, estado y suite) y el estado de ejecución de cada suite. El agrupado por método y el armado del formato final (`tests`, `suites`) lo hace el **agente**: queda en un solo lugar y no depende de la herramienta del runner |
| **Fallas** | Se informan en el archivo: etapa de compilación (`OK` o `FAILED`) y estado de cada suite. Un error de compilación del alumno es nota, no falla de infraestructura. El **código de salida** es una señal gruesa: 0 significa que el runner terminó su trabajo y escribió el archivo; distinto de 0 significa que el runner falló y se trata como `INFRA_ERROR`. El detalle no va en el código de salida porque es un solo número, no alcanza para varias suites, y el código del alumno puede falsificarlo (`System.exit`) |
| **Tags** | El resultado informa los tags de cada test desde la v1 (puede ir vacío). La **selección por tag** en el `grading.yml` queda para después |
| **Herramienta interna** | **Abierto.** Compilar con `javac` más el launcher de JUnit, o ejecutar el proyecto con Maven. El contrato no depende de eso. Antes de implementar el runner hay que saber cómo son los repos de los ejercicios de G05 (¿tienen `pom.xml`?), para no romper la paridad con su Runner local |

Límite conocido: el código del alumno corre en la misma JVM que los tests, así que puede escribir un resultado falso en el archivo. Lo mitiga correr cada suite en una JVM nueva (sección 4.7) y comparar contra los tests esperados.

**Tests ocultos y código del alumno.** Decidido (04/10/2026): **se acepta el riesgo residual en la v1**, con dos medidas baratas.

El código del alumno comparte contenedor y JVM con los tests ocultos, así que puede leerlos (aunque estén en solo lectura) o inspeccionar sus clases. No puede sacarlos por red (`--network none`), pero tiene dos caminos: filtrar su contenido por el resultado (`stdout`, `stderr` o un reporte) o usar lo leído para que los tests pasen sin resolver el ejercicio (por ejemplo, devolver los valores esperados).

| Medida | Estado |
|---|---|
| Compilar todo en una fase previa y **borrar los fuentes de los tests** antes de ejecutar el código del alumno | **Adoptada en la v1.** El alumno ya no lee los enunciados de los tests |
| `stdout`, `stderr` y los reportes crudos son **evidencia solo para el profesor**: el Sandbox los marca como sensibles y G05 decide qué ve el alumno (en `tests` ya no viajan mensajes ni trazas) | **Adoptada en la v1** |
| Cargar los tests en memoria y quitar los archivos antes de ejecutar | Mejora futura: evita que el alumno vea hasta los `.class` en disco |
| Mecanismos de restricción de lectura de la propia JVM | Descartados: están obsoletos |
| Correr tests y código del alumno en procesos separados | Descartado para la v1: los tests tienen que llamar al código del alumno |

**Riesgo residual aceptado:** aun con esas medidas, el alumno puede inspeccionar las clases cargadas y, con esfuerzo, decompilarlas. Hay que **documentarlo y que la cátedra lo acepte por escrito** (sección 8).

#### Ciclo de vida del job

```
PENDING ──dispatch──► DISPATCHED ──GET manifiesto──► RUNNING ──POST resultado──► COMPLETED
                          │                             │
                          │ sin manifiesto en N min     │ sin resultado en timeout + margen
                          ▼                             ▼
                    redespacho al respaldo (máx. K) ─► INFRA_FAILED / TIMED_OUT
```

| Regla | Para qué |
|---|---|
| El pedido del manifiesto cuenta como "arrancó" | Detectar CIs que nunca arrancaron (por ejemplo, sin minutos de Actions) |
| Manifiesto y tarballs solo se sirven en `DISPATCHED`/`RUNNING`, y después del reclamo solo a la corrida que reclamó | Una credencial válida no sirve para bajar tests de otros jobs ni de jobs terminados |
| El resultado se acepta una sola vez por `jobId` | Idempotencia ante reintentos del agente o del CI |
| Los timeouts los controla el Sandbox | Mismo comportamiento con cualquier CI |

#### Coordinador del ciclo de vida

**Decidido (04/10/2026).** El CI ejecuta la corrección, pero alguien tiene que coordinar todo lo demás. PostgreSQL guarda el estado de cada job (es la **única fuente de verdad**) y un **coordinador**, un proceso nuestro, revisa esa tabla cada pocos segundos y actúa según el estado. No hay cola de mensajes.

| Estado del job | Qué hace el coordinador |
|---|---|
| `PENDING` | Descarga `source.sha` y `tests.sha` de GitHub, guarda los tarballs en PostgreSQL (sección 4.2) y despacha el CI. Pasa a `DISPATCHED` |
| `DISPATCHED`, sin pedido de manifiesto dentro de **T** minutos | Cancela el job de Actions y redespacha a Jenkins, según la regla de paso (sección 4.5) |
| `RUNNING`, pasado el timeout más el margen | Lo marca `TIMED_OUT` |
| Resultado recibido | Calcula el puntaje con el `grading.yml`, guarda el resultado y publica `ExecutionCompleted` por el outbox |

- **Idempotencia y varias instancias:** el coordinador reclama los jobs con `FOR UPDATE SKIP LOCKED`, la técnica que ya usa el relay del outbox, así dos instancias no toman el mismo trabajo. Reintentar es dejar el estado como está y esperar la siguiente vuelta.
- **Dónde vive:** *propuesta:* el módulo del worker se **reorienta** como coordinador. Desaparecen el cliente del ejecutor, los slots y el empaquetado del tar; se reutilizan el outbox, la lógica de reclamo y la del watchdog. El nombre del módulo es un detalle.
- **RabbitMQ:** retirado junto con el `LocalDockerGrader` (PR B, issue 205): se retiraron la cola, su cola de errores y la alerta de la DLQ, y el outbox queda solo para `ExecutionCompleted`. Las filas históricas `WorkRequested` que hayan quedado pendientes no se publican ni se reintentan.
- **Cuidados:** el tamaño de los lotes en el pico del plazo (muchas entregas a la vez y límite de llamadas a GitHub) y la frecuencia de revisión **[a medir]**.
- **Transacción y retención de conexiones durante I/O (Decisión issue #306):** el reclamo (`claimPendingByJobId`) y el procesamiento (`step.process`) comparten una misma transacción intencionalmente. El bloqueo de fila tomado con `FOR UPDATE SKIP LOCKED` actúa como un *lease* distribuido implícito para prevenir un doble despacho por otra instancia o ciclo mientras se descargan los tarballs y se llama a GitHub. Liberar la transacción antes del I/O de red eliminaría esa protección y exigiría introducir un estado intermedio en vuelo o una columna de lease con su respectiva migración y mecanismo de recuperación ante caídas del coordinador. El costo de retener la conexión está estrictamente acotado: los timeouts HTTP son de 10s por descarga de tarball (`app.github.timeout-ms`, default 10s en `GitHubProperties`) y 10s para el despacho a GitHub Actions (`DEFAULT_TIMEOUT` en `GitHubActionsGrader`), totalizando un peor caso de ~30s por job; el ciclo procesa un lote acotado (`app.grading.coordinator.batch-size=10`) de forma secuencial y en un único hilo (`@Scheduled`). Por tanto, una instancia del coordinador retiene como máximo 1 conexión de base de datos a la vez del pool Hikari (`spring.datasource.hikari.maximum-pool-size=10` en `application-prod.properties`, con `connection-timeout=30000`). Se mantendrá este diseño a menos que se presenten condiciones que ameriten revisarlo: despliegue de múltiples réplicas concurrentes del coordinador, un pool de conexiones menor al número de tenedores concurrentes, o latencias/timeouts de GitHub que superen los límites tolerados.

#### Estados y evento de salida

**Decidido (04/10/2026).** El resultado del agente y el ciclo de vida del job se traducen al vocabulario público que ya conoce G05: seis estados en el `GET` y cuatro estados terminales en el evento `ExecutionCompleted`.

**Traducción de estados**

| Resultado del job (agente / ciclo de vida) | `status` del evento | Nota |
|---|---|---|
| `COMPLETED` | `COMPLETED` | Aunque alguna suite haya hecho timeout: el detalle va en `suites[]` y el puntaje es parcial |
| `TIMEOUT` (venció el tope **total** del job) | `TIMEOUT` | Un timeout de una sola suite **no** hace `TIMEOUT` al job |
| `OOM` | `MEMORY_LIMIT` | |
| `INFRA_ERROR`, `INFRA_FAILED` o `TIMED_OUT` del ciclo de vida | `INTERNAL_ERROR` | Solo después de agotar los reintentos y el paso a Jenkins. G05 **no** debe tratarlo como nota cero |
| Error de compilación del alumno | `COMPLETED` | 0 puntos: es nota, no falla de infraestructura |

Para quien consulta por `GET`, los estados del ciclo de vida se muestran así: `PENDING` y `DISPATCHED` como `QUEUED`, y `RUNNING` como `RUNNING`. El vocabulario público de seis estados (`QUEUED`, `RUNNING`, `COMPLETED`, `TIMEOUT`, `MEMORY_LIMIT`, `INTERNAL_ERROR`) no cambia.

**Contenido del evento.** Se mantiene el principio de un evento chico con el detalle por `GET`, y se agrega lo que G05 necesita para reaccionar sin otra llamada:

| Campo | Estado |
|---|---|
| `executionId`, `idempotencyKey`, `studentId`, `courseId`, `status` | Ya existen |
| `attemptId` | Nuevo |
| `sha` corregido | Nuevo |
| `score { earned, max }` | Nuevo, **opcional** hasta que G05 acepte que puntúa el Sandbox (sección 4.8) |

**`GET /api/sandbox/executions/{id}`** devuelve el resultado completo: `score`, `suites[]` y `tests`. Los nombres de los tests ocultos viajan a G05 detrás de la autorización M2M; qué se le muestra al alumno lo decide G05. El detalle por suite y por test **no** viaja en el evento.

**Identificadores.** El `executionId` sigue siendo el identificador público y la clave del evento. El `jobId` es interno: uno por ejecución, aunque tenga reintentos o redespachos.

**Contrato de eventos publicado.** Agregar campos opcionales es un cambio aditivo, pero el contrato (el AsyncAPI del repo y el PDF de eventos v2) hay que versionarlo con estos campos y avisarle a G05.

#### Conectividad y autenticación del agente [decidido 08/10/2026]

> **Estado:** el equipo de G08 eligió **A + C** para Actions: el runner llega al módulo de corrección por el **dominio público de la plataforma, a través del Gateway** (ruta pública), y se autentica con el token OIDC de GitHub. Reemplaza a la opción B + C (runner en la tailnet), elegida el 04/10/2026 y descartada porque dependía de que Identidad y Usuarios aprobara nodos efímeros, tags y una ACL de un solo puerto, y agregaba el tiempo de unión a cada entrega. La tailnet sigue siendo la red interna de la plataforma (por ejemplo, la comunicación entre servicios); lo que cambia es que el runner de CI ya no se une a ella.
>
> **Cambio del 10/10/2026 (issue #220).** Las rutas del agente ya no las atiende un módulo aparte: las sirve `sandbox-service` (la `api`) bajo `/api/sandbox/public/grading-jobs/**`, y el módulo `correccion` se eliminó. La conectividad (A + C) no cambia; cambia quién atiende las rutas (punto A.3). En esta sección, donde dice «el módulo» hay que leer `sandbox-service`.

El agente corre en un runner de GitHub (en internet) o en Jenkins, y tiene que llegar a los endpoints del contrato B. El Gateway de la plataforma se publica por un dominio público y permite rutas anónimas bajo `/api/{nombre}/public/**`, donde `{nombre}` sale del service id del servicio.

**Opciones evaluadas:**

| Opción | Qué es | Estado |
|---|---|---|
| **A + C** | Ruta pública dedicada en el Gateway (`/api/{nombre}/public/**`), con el token OIDC de GitHub validado por el módulo | **Elegida por el equipo (08/10/2026)** |
| B + C | El runner se une a la tailnet durante el job y se autentica con OIDC | Descartada: depende de Identidad y Usuarios (nodos efímeros, tags, ACL, límite de dispositivos) y suma el tiempo de unión a cada entrega |
| E. Runner dentro de nuestra red | Self-hosted | Descartada: vuelve a consumir CPU propia |
| Filtro por IP de GitHub | Aceptar solo IPs de GitHub | Descartada: los rangos cambian y no autentica |

Por qué A + C: no depende de otro grupo y la identidad la emite GitHub por cada job, sin secretos guardados. Al principio también pesaba que el módulo tuviera su propio service id, porque el breaker y el bulkhead del Gateway son por service id de destino; desde el issue #220 las rutas del agente comparten `sandbox-service` con la API de ejecuciones que consume G05, y con eso ese corte (ver A.3). La contrapartida es que los endpoints quedan alcanzables desde internet: lo que protege los tests ocultos es el token OIDC, no la red.

**A. Conectividad (Actions)**

1. **Sin efecto desde el issue #220.** `sandbox-service` ya está en el registro de servicios (segmento `sandbox`, puerto 8092, `tpi-integration.yml`), en `GATEWAY_ALLOWLIST` y publicado en `/api/sandbox/public/**`: no hace falta alta ni par de puertos nuevos.
2. El Gateway **descarta los headers de identidad (`X-*`)** en las rutas públicas y **deja pasar el `Authorization` sin decodificarlo**. Verificado en el despliegue (08/10/2026) con un `Bearer` de firma inválida contra `/public/ping`: respondió `200`. Por eso la autenticación del agente es 100 % responsabilidad del módulo. Falta probar con una ruta real que el `Authorization` llegue intacto al módulo, un `POST` con body, la descarga de un tarball dentro del timeout de 3 s del Gateway y una ráfaga (HU-3.1-T11).
3. **Revertido (10/10/2026, issue #220).** Lo decidido el 04/10/2026, y ratificado el 09/10/2026, era un módulo nuevo y chico de corrección (opción A) con service id propio, sin credenciales de GitHub y con un rol de base de datos con permisos mínimos; se había descartado un segundo puerto en la API porque comparte proceso y privilegios con la API pública. Ahora las rutas las atiende `sandbox-service`: la autenticación OIDC vive en `security.agent`, las rutas en `grading.adapter.controller`, y una cadena de Spring Security propia, ordenada antes que la de la plataforma, valida el token y no lee los headers `X-*`. **Por qué:** el servicio aparte exigía darlo de alta en el registro de servicios con su par de puertos, un Dockerfile, una entrada en compose y una imagen publicada (HU-3.1-T7 y T8), y una respuesta de Identidad y Usuarios sobre cómo un segundo servicio del equipo llega a la base del Sandbox (con `database: postgres` la plataforma crea una base nueva y vacía). `sandbox-service` ya está registrado y publicado, así que nada de eso hace falta. **Lo que se pierde:** (a) el mínimo privilegio en la base: el código expuesto a internet corre en un proceso con las credenciales del dueño del esquema (el rol `sandbox_correccion` queda sin uso y V19 le quita el login); (b) la separación por proceso de los dos esquemas de autenticación: dentro de la `api` los separan dos cadenas con orden explícito, y la regla R6 de `ArchitectureTest` impide que `security.agent` y los filtros de headers dependan entre sí; (c) el aislamiento en el Gateway: el breaker y el bulkhead son por service id de destino, así que una ráfaga del CI comparte el cupo de `sandbox-service` con G05 (según las notas del 09/10/2026, sin re-verificar contra el Gateway).
4. **Límites de la ruta pública.** El Gateway no tiene rate limit por defecto en las rutas públicas, corta a los 3 s, reintenta solo los `GET` y nginx limita el body a 2 MiB. El módulo pone sus propios límites: `GET` del manifiesto idempotente para la misma corrida, tope de body coherente con `max_result_bytes` y rate limit propio (HU-3.1-T10).

| Ruta (`sandbox-service`, bajo `/api/sandbox/public`) | Quién la llama |
|---|---|
| `GET /grading-jobs/{id}/manifest` | Agente, al arrancar |
| `GET /grading-jobs/{id}/source.tar` y `tests.tar` | Agente |
| `POST /grading-jobs/{id}/result` | Agente, al terminar |

**C. Autenticación (Actions)**

1. El workflow tiene `permissions: id-token: write`. El agente pide un token OIDC a GitHub con **audience propio** (la doc de GitHub lo permite con `core.getIDToken(audience)` o `&audience=` en la URL; a probar en el prototipo) y lo manda en cada llamada.
2. El módulo valida el JWT (emisor `https://token.actions.githubusercontent.com`, firma con las claves publicadas por GitHub) y estos claims:

   | Claim | Valor exigido |
   |---|---|
   | `aud` | Nuestro audience |
   | `repository` | El repo privado de corrección |
   | `repository_id`, `repository_owner_id` | Los ids de ese repo y de la organización: protegen contra un repo renombrado o recreado con el mismo nombre |
   | `job_workflow_ref` | El workflow de corrección, fijado a `@refs/heads/main` |
   | `ref` | `refs/heads/main` |
   | `event_name` | `workflow_dispatch` |
   | `runner_environment` | `github-hosted` |

3. **Quien pueda modificar el workflow obtiene tokens válidos.** Por eso: ramas protegidas y CODEOWNERS en el repo de corrección, y el módulo fija `ref` y `job_workflow_ref`.
4. **Vida del token:** el prototipo midió 300 s. El agente pide un token nuevo por llamada en lugar de reutilizar el primero.

> **Decisión del 08/10/2026:** se reemplazó el recorte que difería los cuatro claims de endurecimiento. `repository_id`, `repository_owner_id`, `event_name` y `runner_environment` son obligatorios y se validan con política *fail closed*; solo sigue diferido el vínculo estricto entre el job y el `run_id`.

**Vínculo del job con la corrida** (*propuesta*). El `job_id` queda visible en el historial del CI, así que **nunca es el secreto** (contrato B). En su lugar:

- El primer pedido de manifiesto **reclama** el job y registra el `run_id` y el `run_attempt` del token OIDC.
- Tarballs y resultado solo se aceptan con un token de **esa misma corrida**. Un segundo reclamo se rechaza, salvo que venga de un redespacho del Sandbox.
- Esto reemplaza al "token por job" de la versión anterior, y el `run_id` sale del token firmado, no de lo que informa el agente.

**Jenkins** (respaldo; HU-5.6, en el backlog)

- **Conectividad:** Jenkins llama a la misma ruta pública del módulo. Dónde corre Jenkins (servidor de la plataforma, nodo propio u otro) lo deciden la cátedra y DevOps (sección 8).
- **Autenticación:** OIDC es propio de Actions. Jenkins usa un **token de servicio de la plataforma** (cliente registrado en Identidad y Usuarios con el flujo `client_credentials`, `aud` el service id `sandbox-service`), guardado como credencial de Jenkins y nunca impreso. El `aud` solo **no alcanza**: todo token de servicio de la plataforma para `sandbox-service` (por ejemplo el de G05) lo lleva. Por eso el autenticador exige además que el token sea del cliente de Jenkins registrado (claim `sub`/`client_id`/`azp`, el que emita Identidad y Usuarios; id: `[a definir con Identidad y Usuarios]`) y que traiga el scope dedicado al respaldo (`[a definir con Identidad y Usuarios]`). El módulo suma una segunda implementación de `AgentAuthenticator`; un token de un tipo no vale como el del otro.
- **Concesión:** se pierde el "mismo mecanismo en los dos CI". El módulo valida dos mecanismos y el agente necesita un proveedor de credencial por CI. Es el precio de tener respaldo.

**Riesgos que quedan:**

| Riesgo | Tratamiento |
|---|---|
| Los endpoints que devuelven material quedan alcanzables desde internet | La única barrera es el token OIDC validado por el módulo (claims fijados, vida de 300 s, un token por llamada, reclamo único del job). Tests de rechazo en la batería y límites propios de la ruta (HU-3.1-T10) |
| El Gateway no valida el `Authorization` en las rutas públicas | Es lo esperado: la validación es del módulo. Una ruta del módulo sin validar sería pública de verdad; toda ruta del módulo pasa por el `AgentAuthenticator` |
| Variables `ACTIONS_ID_TOKEN_REQUEST_URL` y `..._TOKEN` en el runner | El agente nunca las pasa al contenedor del alumno; sonda en la batería |
| La API confía en los headers del Gateway sin verificar el origen (auditoría del código) | Problema existente, **fuera de esta decisión**. El Gateway descarta los `X-*` en las rutas públicas. Desde el issue #220 las rutas del agente viven en la `api`, pero en su propia cadena de seguridad, que no lee los `X-*`, y el filtro de headers no corre en esas rutas. Se registra como tarea aparte |
| Sin rate limit por defecto, timeout de 3 s del Gateway y body de hasta 2 MiB en nginx | Límites propios del módulo y prueba de descarga y de `POST` por el dominio (HU-3.1-T10 y T11) |
| Dominio público inestable o caído | El job queda `DISPATCHED` sin reclamo y pasa a `INFRA_FAILED` (HU-2.4), nunca nota cero. Requiere un dominio estable (DevOps) |

El agente necesita el socket de Docker para lanzar el runner: **el agente es confiable, el código del alumno no**. El código del alumno solo corre dentro del runner, sin red y sin socket.

#### Batería de conformidad

Cada adaptador (principal y respaldo) tiene que pasarla antes de usarse en producción:

- [ ] Un job normal llega a `COMPLETED` con el JUnit esperado.
- [ ] Un código de alumno que intenta salir a internet falla (sonda de red).
- [ ] Un código de alumno que busca credenciales o el token no encuentra nada (sonda de credenciales).
- [ ] Un bucle infinito termina en `TIMEOUT`.
- [ ] Un consumo excesivo de memoria termina en `OOM`.
- [ ] Un despacho duplicado no genera dos resultados.
- [ ] Un CI que nunca arranca termina en `INFRA_FAILED`, no en nota cero.
- [ ] El `runnerImageDigest` informado coincide con el pedido.

Específicas de conectividad y autenticación (*propuesta*, sección "Conectividad y autenticación del agente"):

- [ ] El `Authorization` llega intacto al módulo por el dominio público; un `POST` con body y la descarga de un tarball funcionan dentro de los 3 s del Gateway.
- [ ] Las variables `ACTIONS_ID_TOKEN_REQUEST_*` no existen dentro del contenedor del alumno.
- [ ] Se rechazan tokens de otro repo, otro workflow, otra rama o vencidos, y un `Authorization` inválido recibe `401`.
- [ ] Después del reclamo, se rechaza un token de **otra** corrida para el mismo job.
- [ ] Si el dominio no responde y el job nunca reclama el manifiesto, el resultado es `INFRA_FAILED` (o paso a Jenkins cuando exista), nunca nota cero.

### 4.7 Configuración de corrección del profesor (`grading.yml`)

Además de escribir los tests, el profesor tiene que definir **qué se evalúa y cuánto vale cada cosa**: entorno (perfil e imagen), qué tests forman cada suite, puntos, modo de puntaje y límites.

**Principio:** el `grading.yml` describe **qué** se evalúa, no **cómo** lo ejecuta el runner. Los runners actuales (`images/java21-junit`) son **[pre-pivot]**: se diseñaron para correr en nuestros servidores, con límites fijos (10 s de CPU, 30 s de reloj) pensados para cuidar la CPU de la plataforma. El runner para el CI se diseña para cumplir este formato, no al revés.

**Lo que el profesor nunca configura** (lo aplica el agente siempre, diga lo que diga el archivo): `--network none`, sistema de archivos de solo lectura, sin socket ni credenciales, límites máximos, la regla de mezcla y el cálculo del puntaje fuera del CI. Mientras esto no dependa del archivo, darle más libertad al profesor no abre agujeros de seguridad; lo que se arriesga es la confiabilidad.

**Fuente del puntaje:** el Sandbox puntúa desde el **resultado normalizado por test** que devuelve el agente (campo `tests` del contrato B, sección 4.6; formato decidido el 04/10/2026), no desde los reportes crudos de la herramienta. Cómo se entregan el agente y el runner la entrada y los resultados está definido en "Contrato del runner" (sección 4.6); la herramienta interna del runner sigue abierta.

**Niveles de configuración del runner:**

| Nivel | Qué configura el profesor | Estado |
|---|---|---|
| 1. Parámetros acotados | Límites (dentro del máximo del perfil), propiedades de JUnit, versión de Java (eligiendo el perfil) | **v1 (decidido 04/10/2026)** |
| 2. Comandos propios, estilo Classroom 50 | Cómo se compila y se corre la suite (`setup`, `run`) dentro de nuestra imagen | **Evaluación futura** |
| 3. Imagen propia | Una imagen por digest con otras herramientas (ej. Gradle) | Evaluación futura; requiere un proceso de aprobación de imágenes |

**Ejemplo v1** [esquema a definir]:

```yaml
schemaVersion: 1
profile: java21-junit
image: runner-java21-junit@sha256:...   # tiene que estar en el catálogo para ese perfil
limits: { timeoutSec: 120, memoryMb: 1024 }   # opcional; hasta el máximo del perfil
suites:
  - id: basicos
    name: "Casos básicos"
    points: 40
    select:
      classes: ["ej4.BasicTest"]
    scoring: proportional       # 8 de 10 tests = 32 puntos
  - id: bordes
    name: "Casos borde"
    points: 60
    select:
      classes: ["ej4.EdgeTest"]
      methods: ["nullInput", "emptyList"]   # opcional; sin esto, toda la clase
    scoring: all_or_nothing
```

**Decisiones:**

| Decisión | Estado |
|---|---|
| Forma | **Archivo declarativo propio** (decidido 04/10/2026). Descartado que el profesor escriba el workflow o el Jenkinsfile: puede romper el aislamiento y ata el ejercicio a un CI. Un formulario de G05 que genere el archivo puede venir después |
| ~~Dónde vive~~ | **Decidido (04/10/2026): en el repo privado de tests.** Se versiona con los tests (el mismo `tests.sha` fija tests y puntaje) y el Sandbox lo lee al bajar ese repo. Al crear el ejercicio, el profesor tiene que poder cargar también este archivo (pedido a G05) |
| Esquema | **Propio**, no el de Classroom 50: Classroom 50 puntúa por comando (`run` + código de salida) y nosotros puntuamos por test, desde el resultado normalizado. Su formato queda como referencia para el nivel 2 |
| Modelos de puntaje en la primera etapa | **Decidido (04/10/2026):** `proportional` (puntos × aprobados / total) y `all_or_nothing` (todos aprobados = puntos; si no, 0), por suite. Fuera de la v1: peso por test (se logra con suites separadas), umbral (posible tercer modelo si la cátedra lo pide) y penalizaciones o puntos negativos. La penalización por entrega tardía no es del Sandbox: la aplica G05 |
| Digest de la imagen | Escrito en el archivo (la UI de G05 puede completarlo desde el catálogo): el mismo `tests.sha` fija también la imagen |
| Selección de tests | Por clase y, opcionalmente, por método. **Por tag: queda para después** (decidido 04/10/2026). El resultado ya informa los tags de cada test desde la v1 (puede ir vacío si el runner no los informa; el reporte JUnit XML clásico no los trae **[a confirmar]**). Los tags se ponen en el código de los tests (`@Tag`), no en el `grading.yml`; el archivo solo los usaría para seleccionar |
| Una corrida por suite o una para todo | **Decidido (04/10/2026): un solo contenedor; se compila una vez y los tests se ejecutan por suite, en secuencia, cada una con su propio tope de tiempo.** Así un bucle infinito o un `System.exit` en una suite no deja en cero a las demás (los tests que no llegan a ejecutarse cuentan como no aprobados, así que una sola corrida para todo arrastraría a las suites posteriores), y casi no suma tiempo de CI. El runner nuevo tiene que recibir la selección de cada suite y devolver los resultados ya asignados a ella. El costo real de arrancar la JVM por suite **[a medir en el prototipo]** |
| Tope de tiempo con varias suites | *Propuesta (a confirmar):* `timeoutSec` es el tope **total**; cada suite puede declarar además su propio tope (opcional, con un valor por defecto) y la suma no puede superar el máximo del servidor. Si el tope fuera solo total, una suite colgada se comería el tiempo de las siguientes |
| Qué cuenta como un test | **Decidido (04/10/2026): un método.** Los tests parametrizados o repetidos se agrupan en una sola entrada y el método aprueba solo si todas sus invocaciones aprueban. Contar por invocación haría que un único método parametrizado definiera casi toda la nota de una suite proporcional. Quien quiera más granularidad escribe métodos separados |
| Estados y formato del resultado normalizado | **Decidido (04/10/2026):** estados de test `PASSED`, `FAILED`, `ERROR`, `SKIPPED` (más `NOT_RUN`, que agrega el Sandbox al puntuar), `suites[]` con el estado de ejecución de cada suite, sin mensajes ni trazas en `tests`, y `schema_version` para poder cambiar el formato sin romper a quien lo lee (sección 4.6). Claves en `snake_case` y detalle en `odd/tasks/hu-4-4-normalizacion-agente.md` (08/10/2026) |
| Tamaño del resultado | **Decidido (04/10/2026):** tope en bytes sobre el cuerpo del resultado (valor **[a definir]**), no tope por cantidad de tests. Las entradas que no coinciden con ninguna selección se ignoran al puntuar |
| Análisis estático (PMD, Checkstyle) | Fuera de la v1: es otro perfil y otra corrida |

**Reglas que valen para cualquier opción:**

1. **Solo puntúan los tests que el alumno no puede tocar.** Si un test visible tiene que puntuar, se copia al repo privado. Una suite que selecciona una clase que no está en el repo privado se rechaza al validar; si no, el alumno podría crear un test que siempre pasa y sumar puntos.
2. **Se valida al cargar el ejercicio, no al corregir.** Un error descubierto en la entrega deja a un curso entero sin nota. Proponemos un endpoint de validación que G05 llame cuando el profesor carga el ejercicio: esquema, clases existentes en el repo privado, digest en el catálogo, límites dentro del máximo y ningún test en dos suites.
3. **Reglas de puntaje:**

   | Caso | Resultado |
   |---|---|
   | El código del alumno no compila | 0 en todas las suites. Es nota, **no** falla de infraestructura |
   | Un test seleccionado falla, se saltea o no aparece en el resultado | Cuenta como no aprobado |
   | Un test cae en dos suites | Se rechaza al validar |
   | Puntos | Enteros mayores que 0; la nota es la suma de las suites, redondeada a 2 decimales |

### 4.8 Quién aplica el puntaje (pendiente)

| Opción | Sandbox | G05 |
|---|---|---|
| **1. Puntúa el Sandbox** | Lee el `grading.yml` y devuelve el puntaje por suite en el evento | Junta todas las fuentes de evaluación (tests, proceso, IA) |
| **2. Puntúa G05** (se confirma HU-08 **[pre-pivot]**) | Devuelve los reportes crudos | Lee el `grading.yml` y calcula |

**Postura de G08:** la opción 1. El Sandbox ya lee el repo privado y es la fuente de verdad del resultado; G05 se encarga de juntar las fuentes de evaluación. **Sigue pendiente** y cambia un acuerdo vigente con G05, así que no se da por hecha.

## 5. Referencia: Classroom 50

GitHub Classroom fue discontinuado el 28/08/2026. Su reemplazo gratuito y open source es **Classroom 50** (Fifty Foundation / CS50, GPL-3.0). **Decisión: se usa solo como referencia de diseño.**

| Tomamos como referencia | No adoptamos, porque choca con nuestros requisitos |
|---|---|
| Modelo de puntaje: puntos, timeout y setup por test, o un script propio | La corrección corre en un workflow **dentro del repo del alumno** |
| Esquema de resultado versionado (`classroom50/result/v1`) | Los tests ocultos se publican en GitHub Pages: *"students can't change these files, not that they can't read them"* (va contra GIT-012) |
| Corregir solo en la entrega para cuidar los minutos | El alumno necesita cuenta de GitHub y dispara la entrega (en nuestro diseño la congela el backend: GIT-014) |
| | Imágenes públicas y aislamiento de red no documentado |

La parte de padrón, repos por alumno, grupos y recolección de notas le sirve más a G05. Detalle completo en `guia-jenkins-github-actions.md`, sección 4. Si en algún momento se quisiera reutilizar **código** (no solo ideas), la licencia GPL-3.0 puede obligar a publicar el derivado bajo la misma licencia **[a confirmar con la cátedra]**.

## 6. Lo que explícitamente NO hacemos

- El IDE, la app de escritorio y la validación de Docker/WSL (DP).
- El proxy de git, la creación de repos y el push de la entrega (G05).
- La telemetría, el timeline y el dashboard del profesor (G05).
- El AI gateway (G05 + T07).
- Escribir o mantener los tests ocultos (G05).
- Juntar las fuentes de evaluación ni mostrar la nota final (G05).

## 7. Estado de las decisiones

| Decisión | Estado |
|---|---|
| La nota oficial sale del servidor (CI), no de la PC del alumno, calculada con el `grading.yml` del profesor fuera del CI (sección 4.6) | Decidido (04/10/2026). Coincide con las specs de G05 |
| Contrato `repo + sha` (opción B) | Propuesta de G08. Falta acordarlo con G05 |
| La corrección corre en un CI | Prácticamente decidido |
| Herramienta: GitHub Actions y Jenkins | Decidido (04/10/2026): Actions principal, Jenkins respaldo cuando no quedan minutos |
| `LocalDockerGrader` como transición | Decidido. Condición de retiro decidida (04/10/2026; sección 4.5). La condición de que G05 confirmara que ya no usa `files[]` se descartó el 09/10/2026 (issue 205) |
| Regla de paso de Actions a Jenkins | Decidido (04/10/2026): sin manifiesto en T min (inicial 3, a medir), corte preventivo y nunca nota cero (sección 4.5) |
| Contrato común con agente propio | Propuesta de G08 |
| Conectividad del agente (Actions) | Elegido por el equipo (08/10/2026): ruta pública del Gateway con OIDC de GitHub (A + C), sin tailnet. Descartado: runner en la tailnet como nodo efímero (B + C) |
| Imágenes por digest y catálogo | Propuesta de G08 |
| Ejercicios sin servicios en la primera etapa | Propuesta de G08 |
| Ubicación del `grading.yml` | Decidido (04/10/2026): repo privado de tests, cargado por el profesor al crear el ejercicio |
| Forma del `grading.yml` | Decidido (04/10/2026): archivo declarativo propio; v1 con parámetros acotados, comandos propios estilo Classroom 50 para evaluación futura |
| Una corrida por suite o una para todo | Decidido (04/10/2026): un contenedor, compilar una vez, tests por suite en secuencia (sección 4.7) |
| Tope de tiempo con varias suites | Propuesta: `timeoutSec` total más tope opcional por suite (sección 4.7). A confirmar |
| Resultado normalizado por test (`tests`, `suites`) | Decidido (04/10/2026): un test es un método, estados `PASSED`/`FAILED`/`ERROR`/`SKIPPED` más `NOT_RUN` agregado al puntuar, sin mensajes ni trazas, con `schemaVersion` y tope de tamaño en bytes (secciones 4.6 y 4.7) |
| Contrato del runner (entrada, salida, fallas, tags) | Decidido (04/10/2026): `suites.json` de entrada y código y tests en solo lectura, archivo de resultados por invocación con estado de compilación y de cada suite, código de salida como señal gruesa, tags informados desde la v1 (sección 4.6) |
| Herramienta interna del runner (`javac` + launcher de JUnit o Maven) | **Abierta** a propósito. Depende de cómo son los repos de los ejercicios de G05 |
| Estados y evento de salida | Decidido (04/10/2026): traducción `OOM` → `MEMORY_LIMIT`, `INFRA_*` → `INTERNAL_ERROR`, un timeout de suite no es `TIMEOUT` del job; el evento agrega `attemptId`, `sha` y `score` opcional, y el detalle va por `GET` (sección 4.6) |
| Descarga de GitHub y almacenamiento de tarballs | Decidido (04/10/2026): la hace el proceso asíncrono interno del Sandbox antes de despachar el CI, y los tarballs se guardan en PostgreSQL con retención acotada (sección 4.2) |
| Puerto dedicado para el agente | Revertido (10/10/2026, issue #220): las rutas del agente las sirve `sandbox-service` bajo `/api/sandbox/public/grading-jobs/**`, con su propia cadena de seguridad OIDC y sin rol de base propio. Antes (04/10/2026): módulo nuevo y chico de corrección (sección 4.6, A.3) |
| Tests ocultos legibles por el código del alumno | Decidido (04/10/2026): riesgo residual aceptado en la v1, con dos medidas: borrar los fuentes de los tests antes de ejecutar y tratar `stdout`/`stderr`/reportes como evidencia solo para el profesor. Mejora futura: cargar los tests en memoria (sección 4.6) |
| Núcleo del Sandbox: coordinación del ciclo de vida del job | Decidido (04/10/2026): **jobs persistidos en PostgreSQL y un coordinador que los procesa, sin cola** (sección 4.6, "Coordinador del ciclo de vida"). Se descartó adaptar el worker sobre RabbitMQ: dejaba dos fuentes de verdad (el mensaje y el estado en la base) y la cola ya no cumple su función original, que era limitar la concurrencia del ejecutor local |
| Modelos de puntaje de la v1 | Decidido (04/10/2026): proporcional y todo o nada por suite |
| Autenticación del agente (Actions) | Elegido por el equipo: token OIDC de GitHub validado por la API (C), incluidos los claims de endurecimiento `repository_id`, `repository_owner_id`, `event_name` y `runner_environment` desde la decisión del 08/10/2026. Solo el vínculo del job con el `run_id` sigue en evaluación |
| Conectividad y autenticación de Jenkins | Pendiente (HU-5.6, backlog). Propuesta: la misma ruta pública con un token de servicio de la plataforma (`client_credentials`) |
| Confianza de la API en los headers del Gateway | Problema existente, fuera de esta decisión; tarea aparte |
| Migración `files[]` → `source` | Decidido (04/10/2026): lo antes posible |
| GitHub App para leer los repos | A definir con G05, que mantiene la App |
| Quién aplica el puntaje | Postura de G08 cerrada (04/10/2026): el Sandbox, fuera del CI. Falta acordarlo con G05 |
| Classroom 50 como referencia, no como pieza | Decidido |

## 8. Pendientes por grupo

| Grupo | Pregunta / pedido |
|---|---|
| G05 | Aceptar el cambio de contrato a `source` + `tests` (opción B) y la regla de mezcla de tests |
| G05 | GitHub App: ellos la mantienen. Definir juntos si usamos la suya o una propia de solo lectura (con una propia no compartimos cupo de llamadas, pero hay que instalarla en su organización) |
| G05 | Convención de carpetas del repo privado de tests (`path` por ejercicio) |
| G05 | ¿Les sirve que `ExecutionCompleted` devuelva `attemptId`, el `sha` corregido y el puntaje total (`score { earned, max }`)? ¿Consumen el evento o consultan por `GET`? (sus specs solo modelan HTTP) |
| G05 | Quién aplica el puntaje (sección 4.8; proponemos el Sandbox) |
| G05 | No mostrar al alumno el `stdout`, `stderr` ni los reportes crudos del resultado: son evidencia solo para el profesor (pueden contener contenido de los tests ocultos; sección 4.6) |
| G05 | Que al crear el ejercicio el profesor pueda cargar el `grading.yml`, que se guarda en el repo privado de tests |
| G05 | Plan para migrar de `files[]` a `source` lo antes posible |
| G05 / T02 | Usar nuestro catálogo de digests en el `stack`; aceptar la política de red y la ausencia de servicios en la primera etapa |
| G05 / DP | ¿Cómo son los repos de los ejercicios (Maven, estructura de carpetas)? Define la herramienta interna del runner y la paridad con su Runner local |
| DevOps / organización | Registry para publicar las imágenes; repo privado para el workflow de corrección |
| Ibazeta (registro de servicios) | Sin pedido desde el issue #220: las rutas del agente usan `sandbox-service`, que ya está en `registry/services.yml` y en `GATEWAY_ALLOWLIST` (sección 4.6, A.1) |
| DevOps | Dominio público estable para el Gateway, que usa el runner de CI |
| Identidad y Usuarios | Solo para el respaldo con Jenkins: un cliente de servicio (`client_credentials`) para Jenkins con `aud` `sandbox-service` y un scope dedicado al respaldo; el `aud` solo no alcanza, porque lo llevan todos los tokens de servicio para `sandbox-service`. Id del cliente y scope: `[a definir con Identidad y Usuarios]` |
| DevOps | Salida del Sandbox hacia `api.github.com` (despacho, tarballs y claves de OIDC) y hacia Jenkins |
| Cátedra | El diagrama de la propuesta |
| Cátedra | Aceptar por escrito el riesgo residual de que el código del alumno pueda leer o decompilar los tests ocultos que corren en su mismo contenedor (sección 4.6) |
| Cátedra | Si quieren puntaje por suite y qué modelos de puntaje |
| Cátedra | **Pedir GitHub Team por GitHub Education** (lo tiene que pedir un docente verificado); sin eso, los minutos de Actions probablemente no alcancen |
| Cátedra | ¿Hay un servidor de la facultad para Jenkins (respaldo), separado de la plataforma? Sin él no hay respaldo cuando se agotan los minutos de Actions |

## 9. Próximos pasos

- [ ] Revisar este documento dentro de G08
- [ ] Llevar las preguntas de la sección 8 a G05 y a la cátedra
- [ ] Diseñar la transición `files[]` → `source`
- [ ] Definir el registry y el formato del catálogo de digests
- [x] Prototipo de GitHub Actions con JUnit aislado (`gha-grading-lab`)
- [ ] Pasar la batería de conformidad completa con Actions y medir costo según el plan
- [ ] Prototipo de Jenkins y la misma batería
- [ ] Construir el `grader-agent` y el protocolo del contrato B
- [x] Definir la regla de paso de Actions a Jenkins
- [ ] Medir T (espera del manifiesto) y el período del corte preventivo
- [ ] Revisar en G08 la sección "Conectividad y autenticación del agente" y sus propuestas
- [ ] Prototipo de OIDC en `gha-grading-lab` (audience propio, vida del token). El tiempo de unión a la tailnet ya no aplica: el runner no se une a ninguna red
- [ ] Registrar como tarea aparte la confianza de la API en los headers del Gateway
- [x] Definir la condición para retirar el `LocalDockerGrader`
- [ ] Definir el esquema del `grading.yml` y su validación
- [x] Decidir qué pasa con el worker, RabbitMQ y el ejecutor en el núcleo: coordinador sobre PostgreSQL, sin cola
- [ ] Diseñar el modelo de datos del `GradingJob` (estados, reclamo, tarballs, resultado) y la frecuencia de revisión del coordinador

## 10. Hallazgos del prototipo en GitHub Actions: decisiones nuevas y errores encontrados

> **Cómo leer esta sección.** Se agregó al final, después de construir y medir un prototipo (04/10/2026). **No se editó nada de lo escrito arriba**: donde esta sección contradice a una anterior, la evidencia medida de acá es la más reciente, pero el texto viejo sigue como estaba hasta que G08 decida actualizarlo (sección 10.6).
> **Fuente:** prototipo `grading-proto` (repo privado en la cuenta del autor; el detalle y los comandos para reproducirlo están en su `RESULTS.md`). Pedir acceso al autor si hace falta.

### 10.1 Qué se hizo y hasta dónde llega

- Se armó, con TDD estricto (111 tests), una versión mínima del flujo de la sección 4.6: un **runner** (compila una vez y corre cada suite en su propia JVM), un **`grader-agent`**, un **mock del Sandbox** (contrato B, con validación OIDC real) y un workflow `grade.yml`.
- Se corrió unas 40 veces en **GitHub Actions real** (`ubuntu-latest`, cuenta personal, repo privado), incluida una ráfaga de 22 corridas simultáneas.
- Una revisión independiente (otro revisor, sin contexto previo) leyó todo el código; sus hallazgos importantes se corrigieron y se volvió a validar en Actions.
- **Límite importante:** el mock corría **dentro del mismo job, en `localhost`**. No se probó que el runner de GitHub llegue a la API real del Sandbox (el problema de alcanzabilidad de la sección 4.6).

### 10.2 Hallazgos medidos

| Tema | Lo que decía el documento | Lo que se midió | Efecto |
|---|---|---|---|
| Respuesta del `workflow_dispatch` | `204` sin cuerpo; el id de corrida lo informa el agente; se correlaciona con `run-name` | Con la API por defecto (`2022-11-28`): `204`, sin cuerpo. **Con el header `X-GitHub-Api-Version: 2026-03-10`: `200` con `workflow_run_id`, `run_url` y `html_url`**, y el id coincide con la corrida creada | Se puede guardar el id al despachar. `run-name` queda solo como respaldo de diagnóstico |
| Audience propio del token OIDC | "a probar en el prototipo" | Funciona (`aud` = el valor pedido con `&audience=`) | Confirmado |
| Vida del token OIDC | "[a confirmar]" | **300 s** | Confirmado. Un job largo necesita pedir un token nuevo por llamada (ya estaba previsto) |
| Claims del token | Tabla de la sección 4.6 | Todos presentes: `repository`, `repository_id`, `repository_owner_id`, `job_workflow_ref`, `ref`, `event_name=workflow_dispatch`, `runner_environment=github-hosted`, `run_id`, `run_attempt`. El `sub` incluye los ids | Confirmado |
| Validación contra el JWKS de GitHub | Supuesta | El mock validó el token real (firma, emisor, audience, vencimiento y claims) | Confirmado. Un `kid` desconocido debe dar `401` |
| Aislamiento en un runner real | "probado en el prototipo" (solo red y credenciales) | 10 sondas hostiles pasaron: sin red, sin secretos de CI en el entorno, disco de solo lectura, sin socket de Docker, `no-new-privileges`, capabilities fuera, límites de procesos, memoria y CPU, fuentes de tests ilegibles | Confirmado. El runner tiene cgroups v2 con los límites visibles |
| Costo de una JVM por suite (decisión #1) | "a medir" | ~264 ms en local; una suite completa tarda 319 a 469 ms en Actions | Despreciable: ejecutar por suite es barato |
| Tiempo de un job | 59 s (prototipo previo) | 27 a 44 s (mediana 35 s en la ráfaga). La corrección en sí: **2.7 s**. Construir la imagen: 14 a 22 s | Lo caro es preparar la imagen; en el diseño real sería un `pull` |
| Bajar una imagen | No medido | La imagen base (442 MB) se bajó en **8 s**; la nuestra agrega ~50 MB | Estimación: un `pull` de ~8 a 10 s (extrapolado, no medido) |
| Ráfaga de entregas | Riesgo en el plazo de entrega | 22 corridas simultáneas: 22 de 22 en verde, arrancaron en 3 a 4 s, **pico de 22 jobs concurrentes**, 48 s en total | Esta cuenta supera el límite documentado de Free (20). El que importa es el de la organización real |
| Tags de los tests | "a evaluar con el runner nuevo" | La API del launcher de JUnit los informa de forma nativa (el XML clásico no) | Se pueden informar desde la v1 |

### 10.3 Decisiones nuevas (propuestas del prototipo, a aceptar o descartar en G08)

1. **Mandar `X-GitHub-Api-Version: 2026-03-10` al despachar y guardar el `workflow_run_id`** que devuelve. Sirve para cancelar y para atar el job a su corrida.
2. **Atar cada job a la corrida despachada para él.** El primer pedido de manifiesto solo se acepta si el `run_id` del token es el esperado. Elimina la carrera de reclamo.
3. **Los tests ocultos viajan por stdin** (`docker run -i`) como un tar; el runner los compila y **borra sus fuentes antes de ejecutar al alumno**. Código del alumno y `suites.json` siguen montados como solo lectura. Reemplaza al "montados solo lectura" del contrato del runner, que no permitía borrarlos.
4. **`docker run --init`, un grupo de procesos por suite que se mata siempre** (haya o no vencido el timeout) y `docker rm -f` si el job vence. Sin eso, los procesos del alumno sobreviven a su suite y los muertos quedan como zombis que ocupan lugar en el límite de procesos.
5. **Estado de una suite:** `ERROR` si la JVM terminó sin el marcador `finished`, si su archivo de salida falta o está ilegible, o si una clase falló entera (por ejemplo, un `@BeforeAll`). Un test saltado por una *assumption* es `SKIPPED`, no `ERROR`.
6. **El agente siempre publica un resultado.** Cualquier falla después de pedir el manifiesto (tar corrupto o truncado, choque archivo/directorio, campo faltante, resultados ilegibles) se publica como `INFRA_ERROR` con la causa. Si no, el job queda colgado hasta su timeout.
7. **El endpoint de resultado es estricto y atómico.** `411` sin `Content-Length`, `400` si es negativo o no numérico, el cuerpo más corto de lo declarado, no es JSON o es de otro job; `413` sobre el tope. La aceptación es una comparación atómica `RUNNING` → `COMPLETED` (en la base: un `UPDATE ... WHERE estado = 'RUNNING' AND reclamado_por = :run`).
8. **No confiar en el directorio de salida.** El agente lee `results.json` sin seguir enlaces ni bloquearse con un FIFO, exige un archivo regular y acota su tamaño; el runner limpia ese directorio antes de escribir.
9. **Límites obligatorios en el manifiesto:** `memoryMb`, `cpus`, `pids`, `timeoutSec` y `maxResultBytes`. Se aplican como banderas de Docker y se verifican desde dentro del contenedor leyendo los cgroups.
10. **Fijar `ubuntu-24.04`** en lugar de `ubuntu-latest` (la etiqueta migra a Ubuntu 26 el 19/10/2026) y actualizar `checkout` y `upload-artifact` (aviso de deprecación de Node 20).

### 10.4 Errores encontrados

**a) Supuestos del documento que resultaron incorrectos o incompletos**

- **"El dispatch responde `204` sin id"** vale solo para la versión de API por defecto; hay una versión nueva que sí devuelve el id.
- **"Tests montados como solo lectura"** permitía que el código del alumno leyera los tests ocultos, y contradecía la medida de borrar sus fuentes. Se detectó porque una sonda falló antes de implementar el arreglo.
- **Matar el cliente `docker run` no detiene el contenedor.** Un test que superó su timeout dejó un contenedor corriendo hasta que se lo borró a mano.
- **`System.exit(0)` en el código del alumno parecía una corrida limpia:** suite `COMPLETED` y cero tests. Ahora se reconoce como `ERROR`.
- **Una sonda de disco de solo lectura demasiado débil:** escribir en `/opt` falla aunque falte `--read-only`, porque el usuario no es root. La mutación (quitar la bandera) lo reveló y la sonda pasó a escribir en `/var/tmp`.
- **Hipótesis descartada:** que los procesos hijos agotaran el límite de procesos de la siguiente suite. No se reproduce, porque la propia JVM consume casi la mitad del límite. El riesgo real es que sobrevivan y sigan corriendo.

**b) Fallas del prototipo halladas por la revisión independiente** (se corrigieron; importan porque se arrastrarían al Sandbox real si se copia el diseño)

- El endpoint de resultado se podía engañar: una longitud negativa saltaba el tope de tamaño y un cuerpo vacío completaba el job.
- El reclamo y la aceptación eran "revisar y después modificar" sin candado: dos pedidos simultáneos podían ganar los dos.
- Cualquier excepción distinta de un tar inseguro dejaba al job sin resultado.
- El agente seguía lo que el alumno plantara en la carpeta de salida (un enlace simbólico leía archivos del host; un FIFO lo bloqueaba para siempre).
- Una suite mala (archivo ausente, línea rota, `@BeforeAll` que falla) hundía el job entero como `INFRA_ERROR`.
- El JSON del runner se armaba a mano sin escapar: un tag con comillas o barra invertida rompía toda la salida de la suite.

**c) Un error de edición propio, y lo que enseñó:** al agregar `--init` se dejó un comentario en medio de la lista de argumentos de Docker, que se tragó `--network none` y `--read-only`. **Las sondas hostiles lo detectaron solas** y se cancelaron las corridas afectadas. Es una buena razón para mantener esas sondas como parte permanente de la batería de conformidad.

### 10.5 Lo que el prototipo no probó

- **Alcanzabilidad de la API del Sandbox desde el runner** quedó decidida el 08/10/2026: ruta pública en el Gateway, sin tailnet. Se verificó que el Gateway deja pasar un Bearer ajeno en `/public/ping`; falta probar con una ruta real del agente que el `Authorization` llegue intacto, un `POST` con body, la descarga dentro de 3 s y una ráfaga (HU-3.1-T11). Sigue siendo el punto abierto más importante hasta probarlo.
- **Costo en minutos:** no se pudo medir. El endpoint `timing` devuelve `0` para repos privados y la API de facturación exige un permiso adicional. Hay que mirar Settings > Billing (se usaron unas 40 corridas, de unos 35 s cada una).
- **Límite real de concurrencia y plan de la organización** dueña del repo del grader.
- **Minutos agotados y paso a Jenkins.**
- **El Sandbox real:** el coordinador sobre PostgreSQL, las rutas del agente en `sandbox-service`, el puntaje y el evento.
- **Imagen desde un registro por digest:** se construyó dentro del job; solo se midió el `pull` de la imagen base.
- **Falsificación de resultados** por el código del alumno dentro de la misma JVM: sigue siendo un límite aceptado (decisión #6).

### 10.6 Ediciones sugeridas a secciones anteriores (sin aplicar)

| Sección | Cambio sugerido |
|---|---|
| 4.5, párrafo del prototipo | Reemplazar los 59 s por el desglose medido; la construcción de la imagen se reemplaza por un `pull` |
| 4.5, requisitos | Fijar `ubuntu-24.04`; actualizar las acciones |
| 4.5, costo | Cambiar "[a confirmar]" por: sin datos de facturación con el permiso por defecto; verificar el redondeo por job en Billing |
| 4.6, Contrato A, fila de GitHub Actions | El dispatch devuelve `200` con `workflow_run_id` si se manda `X-GitHub-Api-Version: 2026-03-10`; con la versión por defecto, `204` |
| 4.6, ciclo de vida, regla del `run-name` | Dejar `run-name` como diagnóstico; el id viene del dispatch |
| 4.6, "Contrato del runner" | Entrada: tests por stdin con fuentes borradas tras compilar; marcador `finished`; qué significa un cierre temprano de la JVM; `--init` y grupo de procesos |
| 4.6, "Conectividad y autenticación" | Marcar como confirmados el audience propio, los 300 s de vida y la tabla de claims; resolver el "[a confirmar]" de la vida del token |
| 4.6, contrato B (resultado) y ciclo de vida | Reglas del endpoint de resultado (411/400/413), aceptación atómica, atadura del job a la corrida despachada y `INFRA_ERROR` con causa |
| 4.6, batería de conformidad | Marcar: job normal, sonda de red, sonda de credenciales, bucle infinito (a nivel suite), despacho duplicado (en el mock), digest informado; sumar las sondas de seguridad nuevas |
| 7 y 8 | Registrar las decisiones de 10.3 y mantener abierto lo de 10.5 |
