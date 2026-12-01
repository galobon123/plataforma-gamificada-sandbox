# Desglose para el sprint: Sandbox en el nuevo entorno de evaluación

> **Fuente:** `propuesta-sandbox-entorno-evaluacion.md` (secciones 4 a 10). Las referencias "sec. X" apuntan a ese documento.
> **Capacidad:** 11 personas, aproximadamente 1 semana. Es una propuesta para ajustar en la planificación.
> **Tamaños:** S = menos de medio día, M = 1 a 2 días, L = 3 o más días (para una persona).
> **Specs de tareas:** el detalle de cada historia (tareas numeradas, criterios de aceptación y pruebas primero) está en `desglose-sprint-specs/`, un archivo por épica (`E1` a `E7`).
> **Marcas:** **[propuesta]** = viene de una propuesta que la propuesta de Sandbox o el prototipo todavía no dieron por decidida (ver sec. 10). **[a confirmar]** = depende de una respuesta externa.

## 1. Objetivo del sprint

**Una corrección corre de punta a punta en GitHub Actions:** el Sandbox recibe `repo + sha`, descarga el material, despacha el workflow, el `grader-agent` corre el runner aislado y devuelve el resultado **a la API real del Sandbox**, y el Sandbox calcula el puntaje y publica `ExecutionCompleted` por Kafka (`sandbox.events`).

**Ese flujo completo solo existe si el runner de GitHub puede llegar a la API real.** Hay dos niveles de llegada:

| Escenario | Qué se logra | Qué NO se logra | Condición |
|---|---|---|---|
| **A (respaldo)** | Un `POST` con `repo + sha` (lo hace el equipo, simulando a G05) descarga el material, despacha a **Actions real** y corre la corrección aislada. El agente le devuelve el resultado a un Sandbox **simulado dentro del mismo job**, como en `grading-proto`. | El resultado **no llega al Sandbox real**: no hay puntaje real ni `ExecutionCompleted` real en Kafka. Tampoco se verifica que el job corrija exactamente el `repo + sha` del `POST`: el Sandbox real descarga ese material, pero el job usa el que le sirve el mock (datos de prueba, o lo que el mock baje de GitHub con un token de prueba **[a decidir]**). Es una demostración de la mitad del recorrido. | Ninguna externa, salvo un repo privado de corrección y un token (si DevOps no los entrega, se usa una cuenta propia como en el prototipo) |
| **B (flujo completo, objetivo)** | Todo lo de A, y además el runner llega a la API real por el dominio público, a través del Gateway (opción A + C de la sec. 4.6): el resultado vuelve al coordinador, se puntúa y se publica `ExecutionCompleted`. | Que G05 mande `repo + sha` por su cuenta: eso exige que G05 migre su llamada (ver sec. 3). | Rutas del agente desplegadas en `sandbox-service`, ya registrado en el Gateway (issue #220), y dominio público estable; no depende de otro grupo |

Decisión del 08/10/2026: el objetivo es B por el dominio público (A + C de la sec. 4.6), sin depender de Identidad y Usuarios. Si las rutas del agente o el dominio no están a tiempo, el sprint cierra en A.

> **Por qué A no cierra el flujo:** el coordinador despacha el job, pero el resultado lo recibe el mock del job y no nuestra API. Sin resultado en la API real, el coordinador no puede puntuar ni publicar el evento. Lo único que cambia entre A y B es que el agente alcance la API real.

**Actions es el CI principal; el camino actual se mantiene.** La corrección actual (worker + ejecutor, `LocalDockerGrader`) es lo único integrado hoy: G05 lo usó de punta a punta el 27/09 y sigue enviando `files[]`. La propuesta (sec. 4.5) lo deja desplegado como último recurso hasta cumplir **tres condiciones** de retiro: Actions y Jenkins pasan la batería completa, el paso a Jenkins se probó forzándolo, y Actions corrigió en producción un trabajo práctico completo sin fallas atribuibles al adaptador. Por eso en este sprint **no se desarma el worker ni el ejecutor**: lo nuevo convive con lo actual y las requests con `files[]` siguen por el camino de hoy.

> **Aclaración de nombres:** la "A" de estos escenarios (resultado a un Sandbox simulado) no tiene relación con la "A + C" de la sec. 4.6 (ruta pública en el Gateway). Esa última es la conectividad elegida (ruta pública en el Gateway) y es la que habilita el escenario B.

## 2. Criterio de recorte

| Épica | En este sprint |
|---|---|
| E2 Núcleo: `GradingJob` y coordinador | Completa |
| E4 Runner, `grading.yml` y puntaje | Completa, salvo el endpoint de validación (HU-4.5) |
| E3 `grader-agent`, protocolo B y rutas del agente | Completa, con autenticación OIDC (HU-5.3) |
| E5 Actions y batería | Parcial: adaptador de Actions, workflow, OIDC y corrida de punta a punta. Jenkins queda como respaldo en el backlog (HU-5.6) |
| E1 Contrato `repo + sha` | Request nueva y descarga de GitHub. La credencial real depende de G05 |
| E7 Evento, estados y contrato | Completa (cambio aditivo) |
| E6 Imágenes por digest | Reducida: solo `java21-junit`, para que el job la baje en lugar de construirla. El catálogo queda fuera |

## 3. Preguntas por grupo (trabajo previo, no es código)

Una persona las lleva en paralelo durante el sprint. Desbloquean el escenario B y los sprints siguientes. Están tomadas de la sec. 8 de la propuesta; las marcadas **(nueva)** surgieron al armar este desglose.

### Identidad y Usuarios

Desde el 08/10/2026 ya no deciden el escenario B: el runner llega por el dominio público. Las preguntas 1 a 5 (tailnet) quedan sin efecto; la 6 también desde el 10/10/2026 (issue #220), salvo el pedido del cliente de servicio para el respaldo con Jenkins.

| # | Pregunta |
|---|---|
| 1 | *Sin efecto desde el 08/10/2026 (el runner ya no se une a la tailnet).* ~~¿Aceptan nodos efímeros de GitHub Actions en la tailnet?~~ |
| 2 | *Sin efecto desde el 08/10/2026 (el runner ya no se une a la tailnet).* ~~¿Pueden crear un tag para los runners de CI y otro propio para nuestro nodo, con una ACL que permita llegar a un solo puerto? (con el tag genérico de microservicios, el runner llegaría a los demás micros)~~ |
| 3 | *Sin efecto desde el 08/10/2026 (el runner ya no se une a la tailnet).* ~~¿Se une el runner con identidad federada (sin secreto en GitHub) o con clave efímera con tag? Proponemos federada.~~ |
| 4 | *Sin efecto desde el 08/10/2026 (el runner ya no se une a la tailnet).* ~~¿Quién administra la tailnet y las ACL, y en cuánto tiempo pueden hacer el cambio? **(clave para llegar a tiempo)**~~ |
| 5 | *Sin efecto desde el 08/10/2026 (el runner ya no se une a la tailnet).* ~~¿Los nodos efímeros cuentan para el límite de dispositivos del plan? Al vencer un plazo puede haber muchos a la vez.~~ |
| 6 | *Sin efecto desde el 10/10/2026 (issue #220): las rutas del agente las sirve `sandbox-service`, ya registrado; no hace falta alta de service id ni par de puertos.* Para el respaldo con Jenkins (HU-5.6): un cliente de servicio (`client_credentials`) para Jenkins con `aud` `sandbox-service` y un scope dedicado al respaldo; el `aud` solo no alcanza, porque lo llevan todos los tokens de servicio para `sandbox-service`. Id del cliente y scope: `[a definir con Identidad y Usuarios]` |

### DevOps

| # | Pregunta |
|---|---|
| 7 | ¿Qué registry usamos para publicar las imágenes de runner y del agente? |
| 8 | ¿Pueden crear el repo privado de corrección (con ramas protegidas y CODEOWNERS)? Si no llega a tiempo, el equipo usa una cuenta propia. |
| 9 | ¿Se habilita la salida del Sandbox hacia `api.github.com` (despacho, tarballs y claves de OIDC)? |
| 10 | ¿Quién genera y guarda el token con el que el Sandbox despacha el workflow? **(nueva)** |

### G05 (Desafíos Prácticos)

Sin sus respuestas, G05 no puede mandarnos `repo + sha` por su cuenta.

| # | Pregunta |
|---|---|
| 11 | ¿Aceptan cambiar la llamada a `source` + `tests` (`repo + sha`) y la regla de mezcla (el test oculto pisa al del alumno)? |
| 12 | ¿Cuándo pueden migrar de `files[]` a `source`? Nosotros aceptamos las dos formas mientras dure la migración. |
| 13 | GitHub App: ¿usamos la suya o una nuestra de solo lectura? Con una propia no compartimos cupo de llamadas, pero hay que instalarla en su organización. Si prefieren una sola App: ¿nos emiten tokens de solo lectura por corrida? |
| 14 | ¿Qué convención de carpetas tiene el repo privado de tests (`path` por ejercicio)? |
| 15 | ¿Pueden cargar el `grading.yml` al crear el ejercicio, para guardarlo en el repo privado de tests? |
| 16 | ¿Quién aplica el puntaje? Proponemos que el Sandbox, con el `grading.yml`. |
| 17 | ¿Les sirve que `ExecutionCompleted` devuelva `attemptId`, el `sha` corregido y `score { earned, max }`? ¿Consumen el evento por Kafka o consultan por `GET`? (sus specs solo modelan HTTP) |
| 18 | Pedido: que no muestren al alumno `stdout`, `stderr` ni los reportes crudos, porque pueden contener contenido de los tests ocultos. |

### G05 y Desafíos Prácticos (DP)

| # | Pregunta |
|---|---|
| 19 | ¿Cómo son los repos de los ejercicios (¿tienen `pom.xml`? ¿qué estructura de carpetas)? Define la herramienta interna del runner (HU-4.0) y la paridad con su Runner local. |

### G05 y T02

| # | Pregunta |
|---|---|
| 20 | ¿Aceptan usar nuestro catálogo de digests en el `stack`, la política de red (`egress: NONE` o dependencias en la imagen) y que la primera etapa no admita servicios? (la parte del catálogo queda fuera de este sprint, pero conviene avisar) |

### Cátedra

| # | Pregunta |
|---|---|
| 21 | Pedir **GitHub Team por GitHub Education** (lo tiene que pedir un docente verificado). Sin eso, los minutos de Actions probablemente no alcancen. |
| 22 | ¿Hay un servidor de la facultad para Jenkins, separado de la plataforma? Sin él no hay respaldo cuando se agotan los minutos de Actions. (no afecta a este sprint) |
| 23 | ¿Aceptan por escrito el riesgo residual de que el código del alumno pueda leer o decompilar los tests ocultos que corren en su mismo contenedor? |
| 24 | ¿Quieren puntaje por suite y qué modelos de puntaje? La v1 trae proporcional y todo o nada. |
| 25 | **(nueva, de la sec. 8 de la propuesta)** "El diagrama de la propuesta": la propuesta lo lista como pedido a la Cátedra sin explicar qué se pide. Confirmar con quien lo escribió antes de llevarlo. |
| 26 | **(nueva)** La v1 evalúa solo "qué tests pasan y cuánto vale cada suite". ¿Necesitan además umbrales, penalizaciones o análisis estático (PMD, Checkstyle) desde la primera entrega? Hoy quedan fuera de la v1. |
| 27 | **(nueva, también para G05)** Si el profesor modifica el `grading.yml` (o los tests) después del plazo: ¿las entregas ya corregidas conservan su puntaje (cada corrección queda atada a su `tests.sha`) o se recorrigen con la versión nueva? La propuesta no define esta política. |
| 28 | **(nueva)** ¿Confirman que la nota oficial sale de un CI en el servidor y no de la PC del alumno? Las notas de la reunión hablaban de "un CI en la compu del alumno" y la propuesta lo reinterpretó (sec. 2). Es la premisa más importante a validar. |

## 4. Épicas, historias y tareas

### E2. Núcleo: `GradingJob` y coordinador

**HU-2.1 Como Sandbox, quiero persistir cada job de corrección en PostgreSQL, para tener una única fuente de verdad del ciclo de vida.** (M)
- Modelo de datos: estados `PENDING`, `DISPATCHED`, `RUNNING`, `COMPLETED`, `INFRA_FAILED`, `TIMED_OUT`, más reclamo (`run_id`, `run_attempt`), tarballs, resultado y puntaje.
- Migración de base. El job guarda también el `grading.yml` leído del tarball de tests. (El rol de base propio se retiró en V19, issue #220: las rutas del agente usan el usuario de `api`.)
- Aceptación: aceptar el resultado es una transición atómica `RUNNING` → `COMPLETED`; un segundo intento no lo cambia (sec. 10.3, punto 7).

**HU-2.2 Como Sandbox, quiero un puerto `GradingPipeline`, para cambiar de CI sin tocar el núcleo.** (S)
- Interfaz `dispatch`, `cancel` y `kind` (sec. 4.6, contrato A).
- Adaptador falso para tests.
- Se declara `LOCAL_DOCKER` como tipo de ejecutor, pero **sin implementar un adaptador real**: el camino actual (worker + ejecutor) no pasa por el puerto ni se modifica en este sprint.

**HU-2.3 Como Sandbox, quiero un coordinador que procese los jobs por estado, para despacharlos sin cola de mensajes.** (L)
- El coordinador **convive con el worker actual**: se implementa sin quitar el cliente del ejecutor, los slots ni el empaquetado del tar, porque el `LocalDockerGrader` sigue desplegado como último recurso (sec. 4.5). Reutiliza el patrón del outbox, el reclamo y el watchdog. Reorientar o limpiar el worker queda para cuando se cumplan las condiciones de retiro. **[decidido por el equipo: el coordinador va dentro del módulo `api`, como proceso `@Scheduled` con interruptor (precedente: `OutboxRelay`); el worker y el ejecutor no se tocan. La propuesta de Sandbox decía "reorientar el módulo del worker"]**
- Reclamo con `FOR UPDATE SKIP LOCKED`; `PENDING` → `DISPATCHED` usando el puerto.
- Frecuencia de revisión de la tabla y tamaño de los lotes en el pico de un plazo: **[a medir]** (sec. 4.6, "Cuidados").
- Al recibir el resultado: calcula el puntaje (HU-4.2), lo guarda y publica `ExecutionCompleted` por el outbox.
- Aceptación: dos instancias no toman el mismo job; reintentar es dejar el estado y esperar la siguiente vuelta.

**HU-2.4 Como Sandbox, quiero que el coordinador detecte jobs que no arrancan o vencen, para no dejar entregas colgadas.** (M)
- `DISPATCHED` sin pedido de manifiesto en T minutos (T configurable, inicial 3) → `INFRA_FAILED` (sin redespacho en este sprint).
- `RUNNING` pasado el timeout más el margen → `TIMED_OUT`.
- Aceptación: nunca termina en nota cero (sec. 4.5). El redespacho a Jenkins queda fuera del sprint: aquí termina en `INFRA_FAILED`.
- **Escenario A:** como el agente le pide el manifiesto al Sandbox simulado y no a la API real, el coordinador real vería el job en `DISPATCHED` sin arrancar y lo marcaría `INFRA_FAILED` pasados T minutos. Para la demostración hay que desactivar ese chequeo o ignorar ese estado, y dejarlo anotado. (Deducción del diseño, sin probar.)

### E4. Runner, `grading.yml` y puntaje

**HU-4.0 Spike: herramienta interna del runner.** (S, primer día)
- Decidir `javac` + launcher de JUnit frente a Maven. El prototipo `grading-proto` ya usa la primera opción. Si G05 no respondió cómo son los repos, se decide con ese prototipo y se registra el supuesto.

**HU-4.1 Como profesor, quiero un `grading.yml` validado, para definir suites y puntos.** (M)
- Parser del esquema v1 (`profile`, `image`, `limits`, `suites` con `select`, `points`, `scoring`).
- Reglas de validación: puntos enteros mayores que 0, ningún test en dos suites, límites dentro del máximo del perfil.

**HU-4.2 Como Sandbox, quiero calcular el puntaje de los tests desde el resultado normalizado, para no depender del CI.** (M)
- **[a confirmar con G05]** Es el *puntaje de los tests*, no la nota final: la nota final la junta G05 (tests, proceso e IA) y G05 aplica la penalización por entrega tardía (sec. 4.7 y 6). Quién calcula el puntaje de tests sigue pendiente (sec. 4.8, pregunta 16): si G05 prefiere calcularlo, el Sandbox devuelve el resultado normalizado y esta lógica se comparte o pasa a ellos. El esquema del `grading.yml` lo definimos nosotros en cualquier caso.
- Modos `proportional` y `all_or_nothing` por suite.
- Casos: no compila = 0 en todo, test ausente = `NOT_RUN`, suma redondeada a 2 decimales, entradas sin selección ignoradas.
- Aceptación: tests unitarios para cada fila de la tabla de reglas de la sec. 4.7.

**HU-4.3 Como Sandbox, quiero un runner nuevo, para corregir por suite con aislamiento.** (L)
- Compila una vez y corre cada suite en su propia JVM con tope de tiempo propio. **[propuesta]** El tope por suite (además del total) está marcado "a confirmar" en la sec. 4.7.
- Los tests ocultos entran por stdin y se borran sus fuentes antes de ejecutar al alumno (sec. 10.3, punto 3). **[propuesta del prototipo]** La propuesta de Sandbox decía "montados como solo lectura"; el borrado de fuentes sí está decidido (sec. 4.6).
- Escribe un registro por invocación, tags y estado de compilación y de cada suite.
- Aceptación: `System.exit` o bucle infinito en una suite no afecta a las demás.

**HU-4.4 Como Sandbox, quiero que el agente normalice el resultado del runner, para tener un formato único.** (M)
- Agrupa por método (aprueba solo si todas las invocaciones aprueban), arma `tests` y `suites`, sin mensajes ni trazas.
- Lee `results.json` sin seguir enlaces ni bloquearse con un FIFO (sec. 10.3, punto 8).

**HU-4.5 (fuera del sprint) Endpoint de validación del `grading.yml`.** Lo llama G05 al cargar el ejercicio. Requiere el catálogo de digests.

### E3. `grader-agent`, protocolo B y rutas del agente

**HU-3.1 Como agente, quiero endpoints estrictos para manifiesto, tarballs y resultado.** (L)
- Rutas del agente en `sandbox-service`, bajo `/api/sandbox/public/grading-jobs/**` (issue #220; antes, un módulo nuevo y chico).
- Resultado: `411` sin `Content-Length`, `400` si es inválido, `413` sobre el tope; aceptación atómica.
- Usa el `DataSource` de la `api` (el rol `sandbox_correccion` se retiró en V19) y no tiene credenciales de GitHub propias.
- **No confía en los headers `X-*` del Gateway** (`X-User-Id`, `X-Service-Id`, etc.): el Gateway los descarta en las rutas públicas y deja pasar el `Authorization` sin decodificarlo (verificado en el despliegue con un Bearer de prueba contra `/public/ping`), así que la cadena del agente valida su propio token.
- Sin alta nueva en el registro: `sandbox-service` ya está publicado (HU-3.1-T7 queda cumplida). Tareas: endurecer las rutas públicas (T10) y probar por el dominio real (T11); T9 se revirtió con el issue #220 (el validador volvió a la `api`, en `security.agent`).

**HU-3.2 Como Sandbox, quiero el `grader-agent`, para ejecutar igual en cualquier CI.** (L)
- Portar el agente de `grading-proto`: pide manifiesto y material, lanza el runner con `--init`, límites y grupo de procesos, publica resultado. **[propuesta del prototipo, sec. 10.3 puntos 4 a 9]** (`--init`, proceso por suite que se mata siempre, resultado siempre publicado, no confiar en el directorio de salida y límites obligatorios en el manifiesto).
- Siempre publica un resultado: cualquier falla posterior al manifiesto es `INFRA_ERROR` con causa.
- Aceptación: sondas de red, credenciales y disco de solo lectura pasan contra el agente.

### E5. GitHub Actions y batería (parcial)

**HU-5.1 Como Sandbox, quiero un `GitHubActionsGrader`, para despachar la corrección a Actions.** (M)
- `workflow_dispatch` con `X-GitHub-Api-Version: 2026-03-10` y `inputs: { job_id }`; guarda el `workflow_run_id` que devuelve. **[propuesta del prototipo, sec. 10.3 punto 1]** La propuesta de Sandbox decía `204` sin id y correlacionar por `run-name`; con la versión por defecto de la API sigue siendo así.
- `cancel` por API y `kind() = GITHUB_ACTIONS`.
- Token de despacho como configuración, no en el código. Depende del repo privado y el token (sec. 3).

**HU-5.2 Como Sandbox, quiero el workflow `grade.yml` en el repo privado de corrección.** (M)
- `ubuntu-24.04`, `permissions: id-token: write`, entrada `job_id`, `run-name: grade <job_id>` como respaldo de diagnóstico. **[propuesta del prototipo, sec. 10.3 punto 10]**
- Baja la imagen del agente y del runner (HU-6.1) y ejecuta el agente. El runner llega a `sandbox-service` por el dominio público: no hay paso de unión a ninguna red.
- Acciones actualizadas (`checkout`, `upload-artifact`).

**HU-5.3 Como API de corrección, quiero validar el token OIDC de GitHub, para aceptar solo a la corrida esperada.** (M)
- Valida firma contra el JWKS, emisor, `aud` propio y los claims de la tabla de la sec. 4.6 (`repository`, `repository_id`, `repository_owner_id`, `job_workflow_ref`, `ref`, `event_name`, `runner_environment`). Los cuatro claims de endurecimiento que inicialmente estaban marcados como propuesta se hicieron obligatorios por decisión del 08/10/2026; el prototipo confirmó que el token los trae.
- `kid` desconocido = `401`; token vencido (vida de 300 s, medida en el prototipo) = rechazo; token de otro repo, workflow o rama = rechazo.
- El primer pedido de manifiesto solo se acepta si el `run_id` del token es el despachado (sec. 10.3, punto 2); tarballs y resultado, solo de esa corrida. **[propuesta]** El vínculo job–`run_id` está marcado "propuesta" en la sec. 4.6.

**HU-5.4 Como equipo, quiero la corrida de punta a punta con su batería, para demostrar el flujo.** (M)
- Escenario A: Sandbox real despachando a Actions real, con el Sandbox simulado dentro del job. **El resultado no llega al Sandbox real**, así que esta historia por sí sola no incluye puntaje ni evento reales.
- Escenario B (objetivo, HU-5.5): el mismo flujo contra la API real, hasta `ExecutionCompleted` en Kafka.
- Batería de la sec. 4.6 en lo que corresponda: job normal, sonda de red, sonda de credenciales, bucle infinito, despacho duplicado, digest informado y variables `ACTIONS_ID_TOKEN_REQUEST_*` ausentes en el contenedor.
- Registrar el tiempo de un job y los minutos consumidos (Settings > Billing, no la API de `timing`).

**HU-5.5 Conectividad real por dominio: es lo que cierra el flujo completo.** (M)
- El runner llega a `sandbox-service` por el dominio público, a través del Gateway (`/api/sandbox/public/grading-jobs/**`), sin unirse a ninguna red. Un `Authorization` inválido recibe `401` de la cadena del agente; el código del alumno no tiene red (`--network none`).
- Probar el flujo contra la API real: el resultado vuelve al coordinador, se puntúa y se publica `ExecutionCompleted` por Kafka. Si el dominio no responde, el job termina `INFRA_FAILED` (HU-2.4), nunca nota cero.
- Depende de HU-3.1 (T11): rutas del agente desplegadas en `sandbox-service` y probadas por el dominio. No depende de Identidad y Usuarios.
- Hallazgos de `tpi-api-gateway` (verificados en el despliegue): descarta los `X-*` en las rutas públicas, deja pasar el `Authorization` sin decodificarlo, corta a los 3 s, reintenta solo los `GET` y no tiene rate limit por defecto en rutas públicas; nginx limita el body a 2 MiB. Por eso el módulo pone sus propios límites (HU-3.1-T10).

### E1. Contrato `repo + sha`

**HU-1.1 Como G05, quiero enviar `source` y `tests` en lugar de `files[]`.** (M)
- Request nueva; se aceptan `files` o `source` durante la migración. Las requests con `files[]` siguen por el camino actual (worker + ejecutor); las que traen `source` entran al coordinador nuevo.
- **El diseño nuevo trabaja solo con `repo + sha`:** coordinador, `grader-agent`, runner y Actions no conocen `files[]`. `files[]` existe únicamente en la entrada de la API y se deriva al camino actual, sin tocarlo, hasta que G05 migre.
- `files[]` se retira cuando G05 haya migrado (decidido, sec. 4.2). Cuándo se retira el camino actual es una decisión posterior, atada a las 3 condiciones de la sec. 4.5.
- Idempotencia por `attempt_id` + SHA (claves del wire HTTP en `snake_case`; el evento de Kafka sigue en camelCase).
- Aceptación: la misma entrega no se corrige dos veces aunque G05 reintente.

**HU-1.2 Como Sandbox, quiero descargar el código y los tests de GitHub antes de despachar.** (M)
- La descarga corre en el coordinador y los tarballs se guardan en PostgreSQL, con retención acotada tras el estado terminal del job. El token de instalación dura 1 hora: se pide por corrida y no se guarda.
- Errores: repo o SHA inexistente = falla de infraestructura; rate limit = reintento con backoff; repo grande = rechazo por tope **[valor a medir]**.
- Credencial de solo lectura **a definir con G05**; mientras tanto, token propio de prueba.

### E6. Imágenes (reducida)

**HU-6.1 Como CI, quiero la imagen `java21-junit` en un registry, para bajarla en lugar de construirla.** (S)
- Publicar la imagen y referenciarla por digest en el manifiesto de la demo.
- Si no hay registry definido, publicar en el que use el equipo.
- Fuera del sprint: `java21-pmd`, `java21-checkstyle` y el catálogo perfil → digest.

### E7. Evento, estados y contrato publicado

**HU-7.1 Como G05, quiero el vocabulario de estados y el evento ampliado, sin romper mi integración.** (M)
- Traducción de estados (`OOM` → `MEMORY_LIMIT`, `INFRA_*` → `INTERNAL_ERROR`, timeout de suite no es `TIMEOUT` del job).
- `ExecutionCompleted` con `attemptId`, `sha` y `score` opcional. `score` sigue opcional hasta que G05 acepte que puntúa el Sandbox (sec. 4.8, pregunta 16).
- Se publica por Kafka (`sandbox.events`) mediante el outbox, como hoy.
- `GET /api/sandbox/executions/{id}` con `score`, `suites[]` y `tests`.

**HU-7.2 Como G05, quiero el contrato de eventos versionado.** (S)
- Actualizar el AsyncAPI del repo y avisar a G05.

## 5. Reparto sugerido (5 frentes)

| Frente | Personas | Trabajo |
|---|---|---|
| A. Núcleo | 3 | HU-2.1, 2.2, 2.3, 2.4 |
| B. Runner y puntaje | 2 | HU-4.0, 4.1, 4.2, 4.3, 4.4 |
| C. Agente y rutas del agente | 2 | HU-3.1, 3.2 |
| D. Actions | 2 | HU-5.1, 5.2, 5.3, 5.4 y, si se confirma, 5.5 |
| E. Entrada y contratos | 2 | HU-1.1, 1.2, 6.1, 7.1, 7.2 y el trabajo previo (sec. 3) |

## 6. Dependencias entre historias

- HU-2.1 desbloquea 1.1, 1.2, 2.3, 2.4 y 3.1.
- HU-6.1 necesita la imagen final del runner (HU-4.3) y del agente (HU-3.2): la cadena es 4.3 y 3.2 → 6.1 → 5.2 → 5.4. HU-5.2 puede escribirse antes con un digest provisorio.
- HU-2.2 desbloquea 2.3 y 5.1.
- HU-4.0 desbloquea 4.3. HU-4.3 desbloquea 4.4 y 3.2.
- HU-4.1 y 4.2 son independientes y pueden empezar el primer día. HU-4.2 la usa 2.3.
- HU-3.1 desbloquea 3.2 y 5.3.
- HU-1.1 define por dónde entra cada request: `files[]` al camino actual y `source` al coordinador (HU-2.3).
- HU-5.1, 5.2 y 5.3 pueden avanzar en paralelo; HU-5.4 necesita 2.3, 3.1, 3.2, 4.3, 5.1, 5.2, 5.3, 1.2 y 6.1.
- HU-5.5 depende de 5.4 y de HU-3.1 desplegada y registrada en el Gateway (T7 y T11).

## 7. Definición de terminado

- Tests escritos primero y en verde para cada historia.
- Documentación del contrato actualizada junto con el código (`doc-sandbox/arquitectura`).
- Commits convencionales, una unidad de trabajo por commit.
- Lo que depende de un tercero queda detrás de una interfaz con su mock, y el supuesto anotado en la historia.
- **Respaldo del sprint (escenario A):** un `POST` con `repo + sha` hace que el Sandbox descargue el material y despache una corrida real en Actions. El resultado se verifica contra el Sandbox simulado del job; **no** hay puntaje ni evento reales, y no se prueba que el job corrija exactamente ese `repo + sha`.
- **Flujo completo (escenario B):** además, el resultado llega a la API real, se puntúa y se publica `ExecutionCompleted` en Kafka. Es el objetivo: depende de las rutas del agente desplegadas en `sandbox-service` (ya registrado en el Gateway) y de un dominio público estable, no de otro grupo.
- **Aun con B,** el flujo lo dispara el equipo con un `POST` propio. Que G05 lo dispare por su cuenta requiere que migren su llamada (preguntas 11 y 12).

## 8. Riesgos del sprint

| Riesgo | Mitigación |
|---|---|
| El sprint creció respecto del plan inicial: HU-2.3, HU-4.3, HU-3.1 y HU-3.2 son largas y hay una cadena de dependencias hacia HU-5.4 | Empezar esas el día 1. Si hay atraso, se recorta primero HU-5.5 (el escenario B pasa a A), después HU-1.1 y HU-7.2, y como último recurso HU-5.4 pasa a una corrida parcial |
| Rutas del agente sin desplegar en `sandbox-service` o dominio público no disponibles a tiempo | El escenario A no depende de ellos, pero **no cierra el flujo** (sin puntaje ni evento reales). HU-5.5 pasa al siguiente sprint |
| Ruta pública sin rate limit por defecto, con timeout de 3 s y body de hasta 2 MiB | Límites propios del módulo y prueba por el dominio real (HU-3.1-T10 y T11) |
| G05 no migra a `repo + sha` en el sprint | La demostración usa un `POST` propio del equipo. Los `files[]` siguen aceptados durante la migración |
| Sin repo privado de corrección ni token de DevOps | Usar una cuenta propia como en `grading-proto`, y mover el workflow después |
| Respuesta de G05 cambia `repo + sha` o quién puntúa | Todo lo de E1 y el puntaje va detrás de interfaces; el cálculo de puntaje es independiente del origen |
| Minutos de Actions de la cuenta usada | Medirlos en HU-5.4 y evitar ráfagas innecesarias |
| Herramienta del runner depende de los repos de G05 | HU-4.0 decide con el prototipo y registra el supuesto |
| Desarmar el worker rompe la única corrección integrada hoy | El coordinador convive con el worker actual; el retiro solo con las 3 condiciones de la sec. 4.5 |
| La premisa "la nota sale del servidor" no está validada con la cátedra | Pregunta 28 y reunión de la sec. 11, antes de comprometer el resto |
| Quién puntúa sin acordar (sec. 4.8) | `score` opcional en el evento; el esquema del `grading.yml` es nuestro en cualquier caso |

## 9. Fuera del sprint

**Diferido por recorte de alcance del sprint 2** (decisión del equipo; el flujo completo y la batería de seguridad se mantienen). Tareas marcadas `[DIFERIDA]` en Taiga, sin tocar el resto de las tareas:
- HU-2.3-T6: métricas del coordinador.
- HU-5.4-T3 y T4: medir tiempo y minutos de Actions, y escribir la evidencia.
- HU-5.3-T4: vínculo estricto job–corrida. Rige el reclamo único. Los claims extra que formaban parte del recorte original fueron adelantados a HU-5.3-T1 por decisión del 08/10/2026.
- HU-3.2-T6: verificación de límites desde dentro del contenedor.
- HU-3.1-T5: distinguir `411` de `400` (ambos responden `400`).

**No se difieren, porque corrigen fallas que ya encontró la revisión del prototipo (sec. 10.4):** leer `results.json` sin seguir enlaces ni FIFOs (HU-4.4-T1) y validar longitud y cuerpo del resultado (HU-3.1-T5). Se mantienen también HU-2.4, HU-7.2, la retención y el backoff de HU-1.2, y el detalle del `GET` (HU-7.1).

Impacto en puntos de Taiga: HU-5.4 pasa de 5 a 3 y HU-5.3 de 5 a 3; el total baja de 89 a 85.

**Reestimación por implementar el agente y el runner en Java** (historia por historia, según el trabajo concreto agregado): HU-3.2 pasa de 8 a 10, HU-4.3 de 8 a 10, HU-4.4 de 3 a 5, HU-1.1 de 3 a 5 (insertar también en `executions`, nuevo fingerprint de idempotencia y registrar el record en `SnakeCaseContractTest`) y HU-7.1 de 5 a 8 (el mapeo de estados no existe). HU-2.1 no cambia. **Total del sprint: 96 puntos**, unas 3,8 veces el ritmo del sprint 1 (50 puntos en 2 semanas). Son estimaciones iniciales, a validar con el equipo.

Fuera del sprint, sin cambios:

- Jenkins (HU-5.6, en el backlog): adaptador, prototipo, regla de paso desde Actions y corte preventivo.
- Retiro del `LocalDockerGrader`, de RabbitMQ y del ejecutor, y la reorientación o limpieza del worker (solo con las 3 condiciones de la sec. 4.5).
- Catálogo de digests, imágenes `java21-pmd` y `java21-checkstyle`, y el endpoint de validación del `grading.yml` (HU-4.5).
- Servicios (por ejemplo, postgres) en los ejercicios y análisis estático.
- Selección de tests por tag y comandos propios del profesor (`grading.yml` niveles 2 y 3).
- Confianza de la API en los headers del Gateway (tarea aparte, sec. 4.6).

## 10. Decisiones y pendientes de aceptación

**Decidido en la propuesta (sec. 7), incluido en el desglose**
- La corrección corre en un CI: Actions principal, Jenkins respaldo (este sprint, solo Actions).
- Contrato común con agente propio; `LocalDockerGrader` solo como transición, con 3 condiciones de retiro.
- Coordinador sobre PostgreSQL sin cola; tarballs en PostgreSQL con retención acotada.
- Rutas del agente publicadas por el Gateway y sin credenciales de GitHub. En la propuesta eran un módulo nuevo y chico con service id, par de puertos y rol de base propios; el issue #220 (D31) lo revirtió: las sirve `sandbox-service`.
- Resultado normalizado por método; estados traducidos; evento ampliado; migración `files[]` → `source` lo antes posible.
- `grading.yml` propio, en el repo privado de tests, con dos modelos de puntaje y un contenedor por corrida con suites en secuencia.

**Elegido por el equipo, a verificar**
- Conectividad A + C (ruta pública en el Gateway + OIDC), decidida el 08/10/2026, a verificar con una ruta real del módulo (HU-3.1-T11). Reemplaza a B + C (tailnet).
- Endurecimiento OIDC adelantado el 08/10/2026: además de `aud`, `repository`, `job_workflow_ref` y `ref`, el módulo exige `repository_id`, `repository_owner_id`, `event_name=workflow_dispatch` y `runner_environment=github-hosted`. Solo el vínculo job–`run_id` permanece diferido.

**Propuestas todavía no aceptadas por G08 (marcadas **[propuesta]** en las historias)**
- Todo lo de la sec. 10.3 de la propuesta: header de versión de API y `workflow_run_id`, atar el job a la corrida despachada, tests por stdin, `--init` y grupo de procesos, estado de suite, resultado siempre publicado, endpoint estricto, no confiar en el directorio de salida, límites obligatorios y `ubuntu-24.04`.
- Tope de tiempo por suite y vínculo job–`run_id`.
- ~~Si el coordinador va en un módulo nuevo o dentro del worker~~ **Decidido:** el coordinador va dentro de `api`, sin tocar el worker ni el ejecutor.
- **Convención de claves del contrato B (agente).** Los JSON de la propuesta están en camelCase (`schemaVersion`, `jobId`, `memoryMb`), pero el wire HTTP vigente es `snake_case` (D29, `06-api.md:190`: un `POST` con claves camelCase se rechaza con `400`). Los specs usan `snake_case` y el evento de Kafka sigue en camelCase. Decidirlo antes de publicar `schema_version: 1`.
- Cómo se conoce el total de tests de una suite cuando no llegó a correr (HU-4.2 y 4.3): hace falta que el runner informe los tests descubiertos.
- Qué significa `INFRA_FAILED` sin redespacho: la propuesta lo describe como "pendiente de reintento". En este sprint es terminal y se informa como `INTERNAL_ERROR`; quién reintenta después (G05 o un redespacho) **[a definir]**.
- Si se calcula puntaje cuando el resultado del agente es `TIMEOUT` u `OOM` (la propuesta menciona `NOT_RUN` "tras un timeout", lo que sugiere que sí) **[a definir]**. Con `INFRA_ERROR` no se calcula.
- Los límites de `cpus`, `pids` y `max_result_bytes` del manifiesto no están en el `grading.yml` (solo `timeoutSec` y `memoryMb`): de dónde salen los valores por defecto **[a definir]**, probablemente del perfil.

**Pendientes con terceros**
- Quién puntúa (sec. 4.8), GitHub App propia o la de G05, y conectividad de Jenkins.

**Tomado en la conversación de armado de este desglose**
- Se prioriza lo que sirve con cualquier respuesta de los profes: núcleo, runner, puntaje y contrato.
- Objetivo del sprint: escenario B por el dominio público. El escenario A queda como respaldo.
- A + C (ruta pública en el Gateway) pasó a ser la conectividad elegida (08/10/2026).
- La palabra correcta es "puntaje de los tests". "Nota oficial" en el Resumen y la sec. 7 de la propuesta se usa en sentido amplio y contradice la sec. 6; conviene corregirla allí.

## 11. Pasos con el equipo

1. **Reunión corta con los profes (hoy o mañana)** para validar la arquitectura, no los detalles: pregunta 28 (nota desde el servidor), Actions como CI principal con Team por Education (pregunta 21) y que el pivot de la app de escritorio sigue.
2. **En paralelo, arrancar lo que sirve con cualquier respuesta:** frentes A, B y E.
3. **Dominio público estable** (DevOps). No hace falta pedir alta en el registro de servicios ni en `GATEWAY_ALLOWLIST`: `sandbox-service` ya está registrado (issue #220). Identidad y Usuarios solo interviene para el respaldo con Jenkins (cliente de servicio).
4. **Objetivo: escenario B por el dominio público.** A queda como respaldo si el módulo o el dominio no están a tiempo.
5. **Punto de control a mitad de semana:** con la respuesta de los profes y el módulo probado por el dominio (HU-3.1-T11), decidir si se sigue con B o se cae a A.
6. **No hacer:** esperar quieto a los profes, ni tocar la integración actual con G05 (`files[]`, `LocalDockerGrader`) antes de confirmar.
