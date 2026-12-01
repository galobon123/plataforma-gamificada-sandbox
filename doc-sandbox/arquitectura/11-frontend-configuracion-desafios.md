# 11 · Propuesta Técnica v3.3: Interfaz Front-End para Configuración Docente de Desafíos
**Modelo Flexible Estilo GitHub Classroom Autograding, Integración Inter-Módulos (G05/G08/Identidad), Protocolo Dry-Run y Blindaje de Sandbox**

* **Institución:** UTN Facultad Regional Córdoba · TPI 2026
* **Equipo Técnico:** Equipo Sandbox (Grupo 08 · `ms-sandbox`)
* **Ámbito:** Cátedra de Práctica Profesional Supervisada / TPI 2026
* **Estado & Fecha:** Propuesta Consolidada v3.3 · Octubre 2026 (Revisión Agustín & Cátedra)

---

## 1. Motivación y Evolución de la Propuesta

La configuración de un desafío práctico requiere generar el manifiesto `tests/grading.yml` en el repositorio privado de pruebas del ejercicio.

A lo largo de las iteraciones de diseño se alcanzaron hitos clave:
* **v2.1 / v2.2:** Consolidación con el backend real (`GradingConfigValidator`, `GradingOverlapValidator`, topes de Issue #241, adaptador Jenkins como desarrollo nuevo de Fase 1 y aislamiento con `Jenkinsfile` de plataforma).
* **v3.0:** Adopción del modelo mental ágil y modular de **GitHub Classroom Autograding** (tarjetas dinámicas de tests, tipologías por método/clase/calidad, auto-balance de puntos), respondiendo a la solicitud del profesor.
* **v3.1:** Resolución exhaustiva de los **huecos operativos e inter-módulos identificados en la revisión de Agustín**:
  1. *Quién realiza el commit en Git:* Integración con la GitHub App de Desafíos Prácticos (G05) como único canal de escritura (*Single Write Channel*).
  2. *Protocolo formal de Dry-Run:* Especificación del endpoint `POST /api/sandbox/executions/dry-run` para evaluar contra la solución modelo sin ensuciar notas ni emitir eventos a Kafka.
  3. *Identificación del desafío y bloqueo de motor:* Clave compuesta `(tests_repo, tests_path)` y defensa en profundidad con exclusión de ejecuciones de prueba (`is_dry_run = false`).
  4. *Aclaración sobre comandos:* Por qué la UI preserva los selectores tipados del Sandbox (`select.classes`, `select.methods`) y **no adopta comandos bash libres**.
  5. *Autocompletado seguro:* Consumo del árbol de tests vía token/endpoint de lectura de G05.
  6. *Gobernanza de roles:* Resolución contra los claims de JWT de Identidad y Usuarios.
* **v3.2:** Correcciones de la revisión de la v3.1 contra el código (`tpi-sandbox` y `tpi-practical-challenge`, rama `develop`, 15/10/2026):
  1. *Dry-run con la configuración en el request:* el borrador todavía no tiene commit, así que el dry-run recibe el `grading.yml` en el body. Es asincrónico (202 + consulta) y no pasa por la outbox (§3.2).
  2. *Endpoints para docentes:* los endpoints actuales del Sandbox solo aceptan servicios (rol `MS` más el scope `sandbox.executions.use`); validación y dry-run son endpoints nuevos con rol docente y límite de uso (§3.2, §7).
  3. *Validación del lado del servidor en G05:* G05 vuelve a validar contra el Sandbox antes del commit; no confía en el 200 que recibió el Front-End (§3.1).
  4. *Límites por rol aplicados por G05:* el Sandbox no conoce al autor del `grading.yml` al despachar (§3.5).
  5. *Destinos de ejecución registrados por la plataforma:* el docente ya no elige entre "Actions" y "Jenkins" a secas, sino entre destinos (CI + repo) registrados por la plataforma (§3.3).
  6. *PMD fuera de la v1 del esquema:* el perfil es una clave de la raíz del `grading.yml`, no de cada suite (§2.3).
  7. *Tarjetas definidas por el catálogo:* el perfil del catálogo declara qué tipos de tarjeta ofrece, para dejar abierta la puerta a otros lenguajes (§2.4).
  8. *Endpoints de G05 pendientes de acuerdo:* `PUT /challenges/{id}/grading-config` y `GET /challenges/{id}/test-tree` no existían en G05 (§3.1, §3.4; descartados por acuerdo del 16/10/2026, issue `tpi-practical-challenge#194`).
* **v3.3 (Esta Versión):** Validación de la v3.2 contra `tpi-sandbox` (`develop` `ff3d61ef`), `tpi-practical-challenge` (`develop` `9df27d9`) y `2026-PIV-TPI-FE` (`develop` `1b1108c`), más las decisiones 14 a 18:
  1. *La imagen la define el perfil del catálogo:* `image` deja de ser parte del `grading.yml` (decisión 14). Hoy el Sandbox ya la ignora (`BuildGradingManifest` usa la imagen del perfil y deja un aviso); el digest del ejemplo anterior no existía (§4, §6).
  2. *Selectores con formato Java:* `GradingSelect` exige nombres de clase y de método Java válidos; sumar otro lenguaje también requiere cambiar el validador (§2.4).
  3. *El destino lo guarda solo el Sandbox:* el Front-End lo asigna en el Sandbox, no en G05 (que solo sincroniza la plantilla con `template/sync`); el bloqueo por entregas reales lo aplica el Sandbox (§3, §3.3).
  4. *Dry-run con DTO propio y representación propia:* sin `profile_id` duplicado; el modelo (columna `is_dry_run` nueva o tabla propia) se define en la HU-9.2-T1 (§3.2, §3.3).
  5. *Datos corregidos:* tabla `outbox_messages`, autorización `MS` + scope, 59 s con cola incluida, límites por perfil (hoy no hay un rango "estándar" en el código) y sin tope de longitud para el nombre de la suite (§3.2, §3.5, §4).
  6. *Front-End:* el formulario va dentro del área de autoría de G05 (decisión 16), con estado y formularios en NgRx SignalStore y Signal Forms obligatorio (decisión 17), roles desde `/me` y `PermissionsService` (no JWT), mocks en `mock-server/` y mockup sin emojis, sliders ni chips (§5, §7).
  7. *UI kit y verificación de Front-End:* uso exclusivo del kit `@2026-p4-fe/ui` y verificación estricta de UI como Definition of Done para toda HU con pantalla (decisión 18: `ui:review`, `/impeccable audit`, i18n `es`/`en`, `lint:all` y `verify`).

### 1.1 Decisiones del Equipo (15/10/2026)

El 15/10/2026 el equipo tomó 17 de las 18 decisiones técnicas, incluido el alcance (la decisión 12 permanece pendiente de la propuesta formal de permisos de Usuarios):

| # | Tema | Decisión |
| :--- | :--- | :--- |
| 1 | Catálogo de imágenes | Tabla editable en el Sandbox; agregar o cambiar un digest no requiere volver a desplegar. |
| 2 | Alineación con el desktop (CON-402 de G05) | Se acepta por ahora que la imagen de corrección difiera de la toolchain del alumno, y se documenta. |
| 3 | Registry de imágenes | Un único registry para todas las imágenes; cuál, a definir. |
| 4 | Visibilidad del feedback | Campo opcional por suite en `grading.yml`; el Sandbox lo valida y lo devuelve, G05 filtra lo que ve el alumno (§2.5). |
| 5 | Implementación del formulario | La hace G08 en `2026-PIV-TPI-FE`. |
| 6 | Límite de dry-runs | Por desafío `(tests_repo, tests_path)`, configurable: 10 por hora y 1 en curso por defecto. |
| 7 | Token para despachar Actions | G05 amplía su endpoint de tokens a `actions: write`, limitado a los repos de pipeline. |
| 8 | Autenticación del agente en Jenkins | Token por job firmado por el Sandbox (atado al `job_id`, de un solo uso y de corta vida). |
| 9 | Dónde corre Jenkins | En el mismo host que el Sandbox, con mitigaciones para `docker.sock` (§7). |
| 10 | Definición del job de Jenkins | Como código (JCasC / Job DSL) desde un repo privado de la plataforma. |
| 11 | Redespacho automático a Jenkins | Fuera: el cambio es manual, cambiando el destino por defecto. |
| 12 | Rol administrador y roles docentes | Pendiente: Usuarios va a presentar una propuesta formal de permisos. |
| 13 | Alcance del Sprint 3 | Alcance completo (todo este documento más Jenkins) dentro del Sprint 3, que termina el 26/10. Lo que depende de otros equipos se cierra con alternativas transitorias (token propio, mock de G05, roles por configuración) y su reemplazo es una tarea aparte. |
| 14 | Campo `image` del `grading.yml` | Se elimina: queda opcional y deprecado (se ignora con un aviso, para no romper los archivos existentes). La imagen la define el perfil del catálogo. La validación de digests pasa a ser "el perfil está activo en el catálogo". |
| 15 | Token por job de Jenkins y número de build | El token se ata solo al `job_id` y es de un solo uso, sin número de build. Primero se hace el token; después el `JenkinsGrader`, que suma el número de build a la identidad (`jenkins:<job>#<build>`). |
| 16 | Ubicación del formulario | Dentro del área de autoría de desafíos prácticos de G05 (`features/challenges/practical-challenges`), como paso o pestaña de su flujo. Se acuerda con G05 dónde va, quién revisa los PR y cómo convive con la auditoría de UI de su módulo. |
| 17 | Estado y formularios del Front-End | NgRx SignalStore (`AGENTS.md` §2) y Signal Forms de uso obligatorio (sin Reactive Forms) para reactividad nativa por signals y OnPush. Se prueba sin `TestBed`. |
| 18 | UI kit y verificación de Front-End | Solo componentes del kit `@2026-p4-fe/ui` y tokens; Definition of Done con verificación estricta (`ui:review`, `/impeccable audit`, i18n `es`/`en`, `lint:all` y `verify`) para toda HU con pantalla. |

---

## 2. Paradigma GitHub Classroom: Flexibilidad Pedagógica con Selectores Tipados

### 2.1 Aclaración Fundamental: Por Qué NO se Adopta el "Modelo de Comandos" Bash

En la revisión técnica surgió la duda de si emular a GitHub Classroom implicaba pasar a un "modelo de comandos" de shell (`run: mvn test`, `pytest`). **Bajo ningún punto de vista se adopta texto libre de comandos en el Sandbox**:
1. **La nota se podría falsificar:** En Classroom un test pasa si el comando termina con código de salida 0. El alumno puede llamar a `System.exit(0)` o pisar el archivo de resultados desde su propio código. Los bundles hostiles `early-exit-zero` y `forged-report` (`bundles/java21-junit/`) prueban exactamente eso. En el Sandbox el resultado de cada test lo produce el harness del runner, no el comando.
2. **Incompatibilidad con el aislamiento offline:** El runner opera estrictamente con `--network none`, `--read-only`, `--tmpfs /work` y no-root (UID 1000). Un comando como `mvn test` necesita descargar dependencias y además ejecuta lo que declare el `pom.xml` del alumno (plugins, `skipTests`, repositorios externos).
3. **Destrucción de la validación preventiva:** Con comandos libres sería imposible ejecutar `GradingOverlapValidator` (no se pueden detectar solapamientos entre cadenas de shell) ni auditar los topes de clases y métodos de la Issue #241.

**Alcance de la equivalencia:** para tests JUnit, las tarjetas equivalen a un comando (`mvn test -Dtest=Clase#metodo` es una tarjeta granular; `mvn test -Dtest=Clase`, una de clase completa). Quedan fuera los tests de entrada/salida, las herramientas que no son JUnit y las dependencias propias del docente (Mockito, AssertJ). Mientras tanto, casi todo se puede escribir como test JUnit (por ejemplo, capturando `System.out`). Si la cátedra lo pide, entrada/salida se suma como un tipo de tarjeta nuevo y seguro, sin abrir comandos libres.

> **La Solución v3.3:** El docente tiene **la misma experiencia de uso que en GitHub Classroom** (agregar pruebas con *"Agregar prueba"*, nombrarlas con títulos descriptivos, asignar puntajes individuales, elegir modo Proporcional o Todo o nada, y reordenarlas), pero el Front-End **traduce cada tarjeta a los selectores tipados del Sandbox** (`select.classes` y `select.methods`).

### 2.2 Comparativa Conceptual: GitHub Classroom Nativo vs. TPI Sandbox Autograding

| Aspecto | GitHub Classroom Nativo | TPI Sandbox Autograding (Propuesta v3.3) |
| :--- | :--- | :--- |
| **Composición de Pruebas** | Tarjetas modulares independientes añadidas vía botón *"+ Add test"*. | **Idéntico:** Tarjetas de prueba dinámicas vía *"Agregar prueba"* (dentro de los topes de la Issue #241). |
| **Comandos de Ejecución** | Texto libre en Bash (`run: pytest`, `mvn test`) y `setup`. | **Texto libre prohibido.** Selectores tipados (`select.classes`, `select.methods`) sobre el runner del perfil. |
| **Puntaje y Ponderación** | Puntos por prueba sin validación de total. | Puntos por prueba como **pesos relativos** (el Sandbox los normaliza a 100; no hace falta que sumen 100). El botón de **auto-balance equitativo** asigna el mismo peso a todas. |
| **Estrategia de Evaluación** | Pasa/Falla por exit code o regex de stdout. | **Selector por prueba:** Puntuación Proporcional (`proportional`) vs. Todo o Nada (`all_or_nothing`). |
| **Alcance de la Prueba** | Procesos en el runner sin aislamiento de red. | Contenedor efímero hermano con `--network none`, `--read-only`, UID 1000 y cuotas del perfil (hoy, en `java21-junit`: 2 CPUs y 512 PIDs). |
| **Descubrimiento de Tests** | Configuración manual a ciegas. | **Doble modalidad:** Asistida con autocompletado vía G05 o Entrada manual con validación sintáctica inmediata. |

### 2.3 Tipología de Pruebas Soportadas en el Builder

Al presionar **"Agregar prueba"**, el docente selecciona entre:
1. **Test Unitario Granular (JUnit 5 - Métodos Específicos):** Elige una clase y marca métodos `@Test` puntuales. Permite desglosar un ejercicio en criterios atómicos (ej. "Prueba 1: Camino directo", "Prueba 2: Manejo de nodos aislados"). Si se eligen métodos, se restringe a exactamente 1 sola clase (regla del backend).
2. **Test Unitario en Bloque (JUnit 5 - Clase Completa):** Selecciona una clase completa sin detallar métodos. El runner ejecuta todos sus `@Test`. Otorga enorme velocidad para cátedras con baterías de tests preexistentes.
3. **Análisis Estático de Código (PMD - Calidad y Buenas Prácticas) — fuera de la v1 del esquema:** Evaluaría reglas de diseño, complejidad ciclomática y estilo sobre las fuentes del alumno (`java21-pmd`). Hoy no se puede combinar con tarjetas JUnit en el mismo desafío: `profile` es una clave de la raíz del `grading.yml` (`GradingYamlParser.ALLOWED_ROOT_KEYS`), no de cada suite, y el perfil define la imagen. Requiere un esquema nuevo (`schemaVersion: 2`) con perfil por suite, o un desafío con perfil `java21-pmd` completo. **Estado (HU-12.3-T1):** ya existen la imagen `java21-pmd` y la capacidad del agente (`PmdAnalysis`) para la herramienta «Clases sobrecargadas» (D60); falta el cableado: tipo de herramienta en el manifiesto y en `grading_profile`, `parameters` del pedido (D54), fila del catálogo (HU-12.3-T4), publicación de `outcome`, `score_ratio` y evidencia en la API y el evento (HU-12.2-T3).

### 2.4 Tarjetas Definidas por el Catálogo (Puerta Abierta a Otros Lenguajes)

Los tipos de tarjeta no se escriben fijos en la UI. Cada perfil del catálogo (`GET /grading/profiles`) declara:
* qué tipos de tarjeta ofrece (para `java21-junit`: granular por métodos y clase completa);
* cómo se llaman sus selectores en pantalla ("Clase" y "Método" para Java);
* qué imágenes usa: la de corrección y la toolchain del desktop del alumno (contrato CON-402 de G05).

El esquema de tarjetas no depende de Java, pero el validador sí: `GradingSelect` acepta textos de hasta 256 caracteres y exige que cada clase sea un nombre binario Java válido (`isValidBinaryClassName`) y cada método un identificador Java (`isValidJavaIdentifier`). Sumar un lenguaje es una imagen, un runner con sus bundles hostiles, una entrada en el catálogo y reglas de nombres por perfil en el validador (hoy el runner, `JavaCompilation` + JUnit, y esas reglas son solo de Java). El formulario no se reescribe. Hoy no hay pedido de otro lenguaje: solo se deja la puerta abierta.

### 2.5 Visibilidad del Feedback para el Alumno

Cada prueba define cuánto ve el alumno de su resultado, con un campo opcional `visibility` (nombre y valores a confirmar):
* `tests`: estado de cada test (clase, método, aprobado o no). Es lo que se devuelve hoy y queda como valor por defecto.
* `status`: solo el estado de la prueba (aprobada o no) y su puntaje.
* `score`: solo el puntaje de la prueba. Sirve para tests ocultos: el alumno no ve qué evalúan.

Reparto de responsabilidades:
* **Sandbox:** acepta y valida el campo en el `grading.yml` y lo devuelve por suite en la respuesta de la ejecución.
* **G05:** filtra lo que muestra al alumno según ese campo. El Sandbox devuelve el detalle completo, porque G05 lo consume como servicio.

Hoy el parser rechaza claves desconocidas (`ALLOWED_SUITE_KEYS`: `id`, `name`, `points`, `select`, `scoring`), así que el campo requiere ampliar las claves admitidas en cada suite. Al ser opcional y con valor por defecto, no hace falta subir `schemaVersion`.

### 2.6 Identificadores Retirados (`retiredIds`)

Para evitar inconsistencias y ambigüedades en el almacenamiento de resultados históricos de pruebas eliminadas, el esquema admite la clave raíz opcional `retiredIds`:

* **Propósito:** Lista los identificadores de suites que existieron previamente en el desafío y fueron eliminadas por el docente. Ninguna suite activa nueva o modificada puede reutilizar un identificador que figure en dicha lista.
* **Límites:**
  - Puede contener hasta un máximo de 1000 identificadores (`MAX_RETIRED_IDS = 1000`).
  - Cada identificador debe cumplir con el formato estándar de identificador de suite: entre 1 y 64 caracteres alfanuméricos (`[A-Za-z0-9][A-Za-z0-9._-]*`), sin terminar en punto.
  - La lista no admite identificadores repetidos (la unicidad se evalúa sin distinguir mayúsculas de minúsculas).
* **Regla de validación (`ID_RETIRED`):**
  - Si una suite declara en `suites[i].id` un identificador presente en `retiredIds` (comparación insensible a mayúsculas), el validador y el parser la rechazan con la regla `ID_RETIRED` sobre el campo `suites[i].id`.
  - Los errores de formato, longitud o duplicación dentro de la propia lista se informan sobre `retiredIds` o `retiredIds[i]` mediante las reglas `INVALID_FORMAT`, `DUPLICATE_ENTRY` o `TOO_LONG`.

---

## 3. Arquitectura de Integración Inter-Módulos (G05 / G08 / Identidad)

A continuación se resuelven formalmente los aspectos de interacción entre servicios:

```mermaid
sequenceDiagram
    autonumber
    actor Docente as Docente (Navegador Web)
    participant FE as Front-End (Editor "Ejecución y límites")
    participant G05UI as Pantalla de Autoría (G05)
    participant G05 as Desafíos Prácticos API (G05)
    participant G08 as Sandbox API (G08)
    participant GitHub as GitHub App (Org UTN)

    Note over Docente,FE: 1. Edición y Autocompletado
    FE->>G08: GET /grading/profiles (perfiles, imágenes y tipos de tarjeta)
    FE->>G08: Consulta destinos activos y asignación del desafío (HU-10.3)
    G05UI-->>FE: Entrega contenido actual de tests/grading.yml (GET .../template/files)
    Docente->>FE: Modifica tarjetas, asigna puntos y balancea (entrada manual validada)

    Note over FE,G08: 2. Validación Espejo
    FE->>G08: POST /grading/config/validate (YAML borrador)
    G08-->>FE: 200 OK (GradingConfigValidator + OverlapValidator)

    Note over Docente,G08: 3. Protocolo de Dry-Run (asincrónico)
    Docente->>FE: Clic en "Probar con la solución modelo"
    FE->>G08: POST /api/sandbox/executions/dry-run (YAML borrador + solución + tests)
    G08-->>FE: 202 Accepted (dry_run_id)
    Note over G08: Despacha al destino del desafío<br/>NO escribe en outbox_messages ni publica en Kafka
    loop Consulta cada pocos segundos
        FE->>G08: GET /api/sandbox/executions/dry-run/{id}
    end
    G08-->>FE: COMPLETED, score 100/100
    FE-->>Docente: Resultado por suite (habilita "Guardar / Publicar")

    Note over Docente,GitHub: 4. Destino y Sincronización Canónica
    Docente->>FE: Clic en "Guardar / Publicar"
    opt Si el docente cambió el destino
        FE->>G08: Asigna el destino al desafío (tests_repo, tests_path)
        Note over G08: Rechaza con 409 si hay jobs que no son dry-run
        G08-->>FE: 200 OK
    end
    FE->>G05UI: Emite contenido editado de tests/grading.yml
    G05UI->>G05: POST /challenges/{id}/template/sync (archivo de plantilla opaco)
    Note over G05: Trata el archivo como plantilla opaca (no re-valida)
    G05->>GitHub: Commit firmado en tests/grading.yml (Single Write Channel)
    GitHub-->>G05: Commit SHA registrado
    G05-->>G05UI: 200 OK
    G05UI-->>FE: Estado sincronizado
```

### 3.1 Quién Realiza el Commit de `grading.yml` (Single Write Channel de G05)
* **Realidad Arquitectónica:** Los repositorios de tests pertenecen a la organización administrada por el Módulo de Desafíos Prácticos (G05). De acuerdo a `git-workspace.md`, la **GitHub App de G05 es el único canal autorizado de escritura (*Single Write Channel*)**. Ni el Front-End en el navegador ni el Sandbox (G08) poseen credenciales de escritura sobre dichos repositorios.
* **Flujo de Guardado (Sincronización de Plantilla):**
  1. El Front-End valida el borrador contra el validador espejo de Sandbox (`POST /grading/config/validate`). Esta validación es para la experiencia del docente: da errores inmediatos, pero no es la barrera.
  2. Una vez que Sandbox responde HTTP 200 y el dry-run confirma 100/100, el componente estructurado ("Ejecución y límites") emite el nuevo contenido de `tests/grading.yml` a la pantalla de autoría de **Desafíos Prácticos (G05)**.
  3. La pantalla de autoría de G05 guarda el archivo mediante su endpoint existente `POST /challenges/{id}/template/sync` (`TemplateAuthoringController`, rol `PROFESSOR`), tratándolo como un archivo de plantilla opaco. G05 no re-valida contra el Sandbox porque no interpreta el esquema del archivo.
  4. La GitHub App de G05 genera el commit firmado en la rama correspondiente del repositorio de tests con el contenido emitido, registrando la autoría del docente autenticado.
* **Defensa en profundidad:** aunque G05 no re-valide al sincronizar la plantilla o alguien haga un commit directo en Git, el Sandbox vuelve a validar el `grading.yml` al despachar cada job y aborta antes de crear contenedores.

### 3.2 Protocolo de Ejecución de Dry-Run contra la Solución Modelo
* **Realidad del Backend Actual:** `CreateExecutionRequest` exige `student_id`, `course_id` y `attempt_id`, y al cerrar cada ejecución se escribe una fila `ExecutionCompleted` en la tabla `outbox_messages`, que se publica en Kafka como `EXECUTION_COMPLETED`. Ejecutar un dry-run a través de ese endpoint contaminaría las métricas del curso y registraría notas para un alumno inexistente.
* **Resolución Arquitectónica (Endpoint Especializado en `ms-sandbox`):**
  * Se implementa en `ms-sandbox` el endpoint dedicado:
    `POST /api/sandbox/executions/dry-run`
  * **Payload del Request** (DTO propio: el deserializador rechaza campos desconocidos, `fail-on-unknown-properties=true`, así que no se reutiliza `CreateExecutionRequest`):
    ```json
    {
      "grading_config": "schemaVersion: 1\nprofile: java21-junit\n...",
      "source": {
        "repo": "utn-tpi-2026/tp-03-dijkstra-solution",
        "sha": "a1b2c3d4e5f6..."
      },
      "tests": {
        "repo": "utn-tpi-2026/tp-03-dijkstra-tests",
        "sha": "f7e8d9c0b1a2...",
        "path": "dijkstra"
      }
    }
    ```
    `source` y `tests` usan el mismo formato que en `CreateExecutionRequest` (`repo` como `owner/name`, `sha` de 40 caracteres hexadecimales). No hay `profile_id`: el perfil sale de `grading_config`, así no puede haber dos valores distintos.
  * **Por qué la configuración viaja en el request:** el docente prueba **antes** de guardar, así que el borrador todavía no tiene commit en el repo de tests. El Sandbox ya parsea el `grading.yml` y arma el manifiesto que recibe el agente; en el dry-run lo toma de `grading_config` en lugar de leerlo del repo. Del repo de tests se siguen tomando las fuentes de los tests (`tests.repo` + `tests.sha` + `tests.path`). Así no hace falta un commit por cada prueba ni guardar la plantilla en G05 antes de verificarla.
  * **Comportamiento en Sandbox:**
    * No requiere `student_id`, `course_id` ni `attempt_id`.
    * Valida `grading_config` con el mismo validador antes de despachar.
    * Despacha un grading job efímero marcado como dry-run, al destino de ejecución asignado al desafío (§3.3). Cómo se representa es trabajo nuevo (HU-9.2-T1): hoy `grading_job` es 1:1 con la ejecución y tiene un índice único sobre `(attempt_id, source_sha)` (V17), así que dos dry-runs sobre el mismo sha de la solución chocarían si se modelaran como intentos. La propuesta es una columna nueva `is_dry_run` o una tabla propia.
    * **Garantía Crítica:** **NO escribe en `outbox_messages` ni publica eventos en Kafka**, aislando la prueba de los sistemas de calificaciones y analíticas. Hoy toda ejecución cerrada escribe en la outbox (`ExecutionCloserAdapter.closeByJob`, por el camino del resultado y por tres caminos de error interno), así que esto es un camino nuevo en el ciclo de vida de la ejecución, no solo una bandera.
    * **Es asincrónico:** responde `202 Accepted` con un `dry_run_id`, y el Front-End consulta `GET /api/sandbox/executions/dry-run/{id}` hasta que termine. Una corrida en Actions tardó 59 s en el laboratorio, contando la cola, el arranque de la VM y la descarga de la imagen (después se midieron 27 a 44 s): una respuesta sincrónica a través del Gateway cortaría por timeout.
    * **Autorización:** los endpoints actuales del Sandbox solo aceptan servicios (`ExecutionController`: `hasRole('MS') and hasAuthority('sandbox.executions.use')`). Validación y dry-run son endpoints nuevos para docentes, autorizados por el rol que llega en los headers del Gateway (`X-User-Roles`). El nombre del rol se lee de la configuración (decisión 12).
    * **Límite de uso:** cada dry-run consume minutos de Actions (o capacidad de Jenkins). Se limita por desafío `(tests_repo, tests_path)`, con valores configurables: por defecto 10 por hora y 1 en curso a la vez.
    * El Front-End exige un Dry-Run con **puntaje 100/100** sobre la configuración actual como **condición previa para habilitar el botón "Publicar"**. El código de salida no interviene: en el Sandbox la nota sale del resultado de cada test.
    * **Reporte de puntaje y calificación (Decisión 2A):** el Sandbox sigue reportando el puntaje calculado a partir de los `points` de cada suite (los `points` son pesos relativos que el Sandbox normaliza a 100) y el detalle de qué casos pasaron. G05 puede utilizar este puntaje como entrada para su dimensión de correctitud o ignorarlo; la ponderación y calificación final del desafío es responsabilidad exclusiva de G05.

### 3.3 Identificación del Desafío y Destino de Ejecución (Defensa en Profundidad)
* **Identificación del Desafío en Sandbox:** Sandbox no conoce el identificador de negocio `challenge_id`. En su lugar, el Sandbox identifica unívocamente el ámbito de evaluación mediante la **tupla compuesta `(tests_repo, tests_path)`**, que ya existe como columnas de `grading_job` (V13).
  > *Precisión sobre la propuesta de Agustín:* No es suficiente indexar únicamente por `tests_repo`, ya que múltiples desafíos pueden convivir dentro de un mismo repositorio de pruebas en subcarpetas distintas (ej. `tests_path: tp1/` y `tests_path: tp2/`). La tupla `(tests_repo, tests_path)` garantiza aislamiento total entre desafíos.
* **Destinos de Ejecución Registrados por la Plataforma:**
  * El motor no es un texto libre del docente. El Sandbox mantiene una **tabla de destinos de ejecución** (`pipeline_target`): cada destino es un CI (GitHub Actions o Jenkins) con su repo, workflow y credencial. La credencial se guarda por referencia, nunca el valor.
  * Los destinos los registra un administrador de la plataforma con un endpoint protegido, y uno queda marcado como **destino por defecto**. Cambiar de repo (por ejemplo, del repo actual del equipo al de la organización) no requiere volver a desplegar el Sandbox. El rol que administra los destinos (y el catálogo) queda pendiente de la propuesta de permisos de Usuarios; mientras tanto, los nombres de rol se leen de la configuración del Sandbox, no se escriben en el código.
  * El cambio de Actions a Jenkins es manual: el administrador cambia el destino por defecto. No hay redespacho automático.
  * El docente puede asignarle a su desafío `(tests_repo, tests_path)` **uno de los destinos ya registrados**; si no elige, se usa el destino por defecto. Nunca puede escribir un repo propio: quien controla el repo del workflow controla cómo corre la corrección.
  * La asignación la guarda solo el Sandbox. El Front-End la consulta y la cambia con un endpoint docente del Sandbox; la sincronización de G05 (`template/sync`) no lleva el destino.
  * Cada job guarda el destino con el que se despachó; la validación del token del agente (OIDC en Actions) se hace contra ese destino.
* **Bloqueo del Cambio de Destino (en el Sandbox):**
  * Al asignar un destino a un desafío, el Sandbox rechaza el cambio con HTTP 409 Conflict si existen jobs reales para esa tupla:
    ```sql
    SELECT COUNT(*) FROM grading_job
    WHERE tests_repo = :testsRepo
      AND tests_path = :testsPath
      AND is_dry_run = false;  -- is_dry_run es nuevo (HU-9.2-T1); hoy no existe
    ```
    > *Matiz crítico incorporado:* Es indispensable excluir los dry-runs. Si solo se contaran filas en `grading_job` sin discriminarlos, **la propia prueba previa del docente bloquearía el cambio de destino antes de que los alumnos comiencen a entregar**. Excluyéndolos, el bloqueo solo se activa ante entregas reales de alumnos.
  * La consulta de la asignación indica si el destino está bloqueado y por qué. Con eso el Front-End deshabilita el selector y muestra el motivo como texto junto al control.
  * El Sandbox es el único que guarda el destino, así que es el único que lo bloquea. G05 no tiene hoy un conteo de entregas por desafío (`submissionsCount` no existe) ni un `PUT /challenges/{id}`: su API de edición es `PATCH /challenges/{id}`.

### 3.4 Autocompletado de Tests desde Repositorio Privado
* El repositorio privado de tests no es accesible públicamente desde el navegador del docente.
* **Descarte de `GET /challenges/{id}/test-tree` (Acuerdo con G05, issue `tpi-practical-challenge#194`, 16/10/2026):** G05 no implementará un endpoint dedicado de árbol de tests.
* **Estrategia acordada:** para el autocompletado de clases y métodos de test, primero se analiza qué devuelve el endpoint existente `GET /challenges/{id}/template/files` de G05 (`TemplateAuthoringController`). Si la información no alcanza para extraer clases y métodos `@Test`, G08 planteará el caso concreto con G05.
* **Entrada manual validada:** hasta tanto se complete ese análisis e integración, el docente escribe la clase y los métodos a mano con validación sintáctica inmediata del formato Java (`GradingSelect`: nombres binarios y métodos válidos).

### 3.5 Gobernanza de Límites por Rol
* **Estado actual del código:** no hay un rango "estándar" separado de uno "ampliado". Para `java21-junit`, el tope duro provisional es 120 s y 1024 MB (`GradingProfileLimitPolicy`), y los valores por defecto del perfil también son 120 s y 1024 MB (`application.properties`). Con el catálogo, los topes y los valores por defecto pasan a ser datos de cada perfil.
* **Límites por rol descartados (Decisión 1A, acuerdo 16/10/2026):** se descartan los límites diferenciados por rol por ahora. El único límite aplicado es el **tope máximo del perfil** (`max_timeout_sec`, `max_memory_mb` del catálogo), idéntico para cualquier autor. Hoy solo existe el rol docente `PROFESSOR`. Se revisará esta decisión si el módulo de Usuarios define nuevos roles docentes a futuro.
* **Garantía del Sandbox:** el Sandbox garantiza el tope duro del perfil para cualquier autor tanto al validar (`POST /grading/config/validate`) como al despachar cada corrida.
* **Cómo los conoce el Front-End:** por el perfil seleccionado del catálogo (`GET /grading/profiles`), que expone los topes máximos aplicables en los selectores.

---

## 4. Matriz de Parámetros: Configurables vs. Inviolables

| Parámetro | Mapeo en `grading.yml` | Formato en la UI v3.3 | Justificación y Reglas |
| :--- | :--- | :--- | :--- |
| **Perfil** | `profile` | `GenericSelect` con los perfiles activos del catálogo | El perfil define la imagen, los topes y los tipos de tarjeta. Debe estar activo en el catálogo. |
| **Imagen** | Ninguno (`image` queda deprecado y se ignora con aviso) | Texto de solo lectura con la imagen del perfil | La define el catálogo, no el docente (decisión 14). |
| **Tarjetas de Prueba** | `suites[]` | Tarjetas dinámicas (*"Agregar prueba"*) | Modularidad inspirada en GitHub Classroom. Cada prueba representa un criterio pedagógico. |
| **Título del Test** | `suites[].name` | Texto descriptivo, obligatorio | Identificación humana clara para el alumno y docente. Hoy el validador no le pone tope de longitud. |
| **Identificador Interno** | `suites[].id` | Generado automáticamente o editable (slug safe) | Cumple regex `[A-Za-z0-9][A-Za-z0-9._-]*` (máx 64 chars) y no termina en punto. |
| **Tipo de Prueba** | Determina `select` | `GenericSelect` con los tipos que declara el perfil del catálogo (hoy: Granular por Métodos \| Clase Completa) | Libertad para evaluar desde un método específico hasta una clase entera. PMD queda fuera de la v1 del esquema (§2.3). |
| **Puntaje por Prueba** | `suites[].points` | Input numérico con auto-balanceador | Cada prueba vale más de 0. Los puntos son pesos relativos: no hace falta que sumen 100, el Sandbox los normaliza a 100 al calificar (#722). |
| **Estrategia** | `suites[].scoring` | `GenericSegmented`: Proporcional \| Todo o nada | `proportional` (crédito parcial) vs. `all_or_nothing` (exigencia total). |
| **Selección de Tests** | `select.classes`, `methods` | Clase con `GenericSelect` (un valor, con error, hint, required y disabled) y métodos como lista de `GenericCheckbox`; sin árbol de G05, `GenericInput` con validación | Máx 100 por prueba, máx 500 acumulados. 1 clase si hay métodos (Issue #241). Nombres Java válidos (`GradingSelect`). |
| **Visibilidad del Feedback** | `suites[].visibility` (opcional) | `GenericSegmented` por tarjeta: Detalle por test \| Solo estado \| Solo puntaje | Permite tests ocultos. El Sandbox lo valida y lo devuelve; G05 filtra lo que ve el alumno (§2.5). |
| **Límites de Ejecución** | `limits.timeoutSec`, `memoryMb` | `GenericSelect` o `GenericSegmented` con valores fijos, hasta el tope del perfil | El kit no tiene slider. Los rangos por rol quedan pendientes de la propuesta de permisos de Usuarios (§3.5). |
| **Identificadores Retirados** | `retiredIds` (opcional) | Administrado internamente por el Front-End al eliminar tarjetas | Lista de hasta 1000 ids reservados que no pueden volver a usarse. Regla `ID_RETIRED` si una suite reusa un id retirado (§2.6). |
| **Destino de Ejecución (CI)** | Fuera del `grading.yml`: asignación `(tests_repo, tests_path)` → destino en el Sandbox | `GenericSelect` con los destinos registrados (sin elegir: el destino por defecto) | Flexibilidad operativa sin repos libres. El Sandbox lo bloquea si existen entregas reales (§3.3). |

> **Garantías de Infraestructura (Inviolables):**
> * **Comandos y scripts de shell libres (`run:`, `exec:`):** Prohibidos para prevenir inyecciones y evasión de contención.
> * **Aislamiento de red y filesystem:** `--network none`, `--read-only`, `--tmpfs /work`, `--cap-drop ALL`, `no-new-privileges`, usuario no-root UID 1000.
> * **Topes de recursos:** CPUs, PIDs, tiempo y memoria máximos los define el perfil del catálogo (hoy, en `java21-junit`: 2 CPUs, 512 PIDs, 120 s y 1024 MB).
> * **Imágenes y digests:** la imagen sale del perfil del catálogo, fijada por digest; el `grading.yml` no la elige.
> * **Seguridad de CI/CD:** El `Jenkinsfile` y el workflow `grade.yml` pertenecen a repositorios privados institucionales; nunca se leen del código del alumno.

---

## 5. Mockup Visual de la Interfaz v3.3 (Estilo GitHub Classroom)

El formulario es la pestaña "Ejecución y límites" (junto a "Rúbrica") dentro del flujo de autoría de desafíos prácticos en `edit/:challengeId` (decisión 16, acuerdo con G05 del 16/10/2026). Los componentes son los del kit `@2026-p4-fe/ui`: los íconos son del kit y siempre llevan texto; el estado nunca depende solo del color; los errores aparecen como texto debajo del campo que falló. Hay una sola acción primaria: **Publicar**.

```text
+--------------------------------------------------------------------------------------------------------------------+
|  Autoría del desafío > Ejecución y límites                                                                         |
|  Desafío: TP-03: Implementación Algoritmo Dijkstra en Grafos Ponderados                                            |
+--------------------------------------------------------------------------------------------------------------------+
|  1. CONFIGURACIÓN GENERAL                                                                                          |
|  Perfil (select):            [ Java 21 + JUnit 5 (java21-junit)                                           v ]     |
|  Imagen (del perfil):        ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:5accafed...  (solo lectura)     |
|  Tiempo máximo (segmented):  [ 10 s ] [*20 s*] [ 30 s ] [ 60 s ] [ 120 s ]    Tope del perfil: 120 s                |
|  Memoria (segmented):        [ 256 MB ] [*512 MB*] [ 1024 MB ]                 Tope del perfil: 1024 MB             |
|  Destino de corrección:      [ Destino por defecto (GitHub Actions)                                       v ]     |
|                              (deshabilitado) No se puede cambiar: el desafío ya tiene entregas de alumnos.         |
+--------------------------------------------------------------------------------------------------------------------+
|  2. PRUEBAS                         Pruebas: 3 · Métodos: 4 de 500 · Puntaje: 100 de 100 (completo)                |
+--------------------------------------------------------------------------------------------------------------------+
|  [ Agregar prueba v ]   [ Repartir puntos en partes iguales ]                   Solapamientos: ninguno             |
|    - Métodos específicos de una clase                                                                              |
|    - Clase completa                                                                                                |
|    (tipos que declara el perfil java21-junit en el catálogo)                                                       |
|                                                                                                                    |
|  +-- Prueba 1 de 3: Casos Base y Conectividad Directa ------------- Tipo: Métodos  [ Subir ] [ Bajar ] [ Contraer ]|
|  |  Nombre de la prueba (input):  [ Casos Base y Conectividad Directa                                         ]   |
|  |  ID (input):                    [ base-tests          ]     Puntaje (input): [ 30 ] pts                       |
|  |  Modo (segmented):              [*Proporcional*] [ Todo o nada ]                                               |
|  |  Clase (select):                [ ar.edu.utn.dijkstra.BasicDijkstraTest                                  v ]   |
|  |                                 Encontrada en el repo de tests.                                                |
|  |  Métodos (checkbox, 2 de 6 elegidos):                                                                          |
|  |    [x] testCaminoDirectoDosNodos      [x] testGrafoLineaSimple      [ ] testGrafoVacio                        |
|  |    [ ] testNodoAislado                [ ] testPesoCero              [ ] testPesosIguales                      |
|  |  Qué ve el alumno (segmented):  [*Detalle por test*] [ Solo estado ] [ Solo puntaje ]                          |
|  |  [ Duplicar ] [ Eliminar ]                                                                                     |
|  +---------------------------------------------------------------------------------------------------------------+ |
|                                                                                                                    |
|  +-- Prueba 2 de 3: Grafos Complejos y Ciclos --------------------- Tipo: Métodos  [ Subir ] [ Bajar ] [ Contraer ]|
|  |  ... (40 pts, Todo o nada, ar.edu.utn.dijkstra.ComplexGraphTest, 2 métodos, Solo puntaje)                       |
|  +---------------------------------------------------------------------------------------------------------------+ |
|                                                                                                                    |
|  +-- Prueba 3 de 3: Batería de Pruebas de Estrés y Rendimiento ---- Tipo: Clase    [ Subir ] [ Bajar ] [ Contraer ]|
|  |  ... (30 pts, Proporcional, ar.edu.utn.dijkstra.StressPerformanceTest: corre todos sus @Test)                   |
|  +---------------------------------------------------------------------------------------------------------------+ |
+--------------------------------------------------------------------------------------------------------------------+
|  3. PROBAR Y PUBLICAR                                                                                              |
|  Última prueba con la solución modelo: 100 de 100, sobre la configuración actual (hace 2 min).                     |
|  [ Ver YAML y cambios ]   [ Probar con la solución modelo ]                                    [[ Publicar ]]      |
+--------------------------------------------------------------------------------------------------------------------+
```

Notas del mockup:
* `[[ Publicar ]]` es la única acción primaria. Está deshabilitada, con el motivo como texto, mientras falte un dry-run de 100/100 sobre la configuración actual.
* "Ver YAML y cambios" abre un panel lateral (`GenericDrawer`) con la vista previa y la diferencia contra el `grading.yml` publicado, no un modal.
* "Subir" y "Bajar" son la forma de reordenar por teclado; el arrastre, si se agrega, es adicional.
* La clase se elige con `GenericSelect`, que ya tiene `error`, `hint`, `required` y `disabled` con `aria-invalid` y `aria-describedby`; no hace falta pedir nada al kit. `GenericCombobox` se descartó (16/10/2026): es un selector compacto para filtros de barras de herramientas y no tiene esas entradas ni búsqueda. Si la clase elegida ya no está en el árbol, se agrega como opción extra para conservar el valor (`GenericSelect` no muestra un valor sin opción). La selección de métodos usa `GenericCheckbox` porque el select es de un solo valor. Antes de arrancar la implementación (HU-8.1-T9) se verificará que los componentes `Generic*` del kit sean 100% compatibles con Signal Forms.

---

## 6. Mapeo al Manifiesto Canónico `tests/grading.yml`

Las tarjetas configuradas por el docente se compilan al esquema canónico `schemaVersion: 1`, compatible con `GradingConfigValidator` y `GradingYamlParser`. Cambios respecto del esquema actual: `visibility` es nueva (opcional, §2.5), `retiredIds` es opcional para reservar ids de suites eliminadas (§2.6) e `image` deja de escribirse (decisión 14). El puntaje total es siempre de 100 pts, repartidos entre las suites según el peso relativo de cada una (los `points` son pesos que el Sandbox normaliza a 100); el Sandbox reporta este puntaje y los casos aprobados (Decisión 2A), quedando la ponderación en la nota final a cargo de G05. Mientras dure la transición, un `image` en un archivo existente se acepta, se ignora y deja un aviso.

```yaml
schemaVersion: 1
profile: java21-junit
limits:
  timeoutSec: 20
  memoryMb: 512
retiredIds:   # opcional (§2.6): ids reservados por suites eliminadas para que no se reutilicen
  - suite-descartada
suites:
  - id: base-tests
    name: "Casos Base y Conectividad Directa"
    points: 30
    scoring: proportional
    select:
      classes:
        - ar.edu.utn.dijkstra.BasicDijkstraTest
      methods:
        - testCaminoDirectoDosNodos
        - testGrafoLineaSimple

  - id: complex-graphs
    name: "Grafos Complejos y Ciclos"
    points: 40
    scoring: all_or_nothing
    visibility: score   # opcional (§2.5): tests ocultos, el alumno solo ve el puntaje
    select:
      classes:
        - ar.edu.utn.dijkstra.ComplexGraphTest
      methods:
        - testGrafoConCiclosPonderados
        - testGrafoDesconexoInfinito

  - id: stress-suite
    name: "Batería de Pruebas de Estrés y Rendimiento"
    points: 30
    scoring: proportional
    select:
      classes:
        - ar.edu.utn.dijkstra.StressPerformanceTest
```

---

## 7. Plan de Implementación y Dependencias Estructuradas

### Fase 1.A: Prerrequisitos en `ms-sandbox` (Grupo 08) [Bloqueante]
* **Catálogo de perfiles:** tabla editable con endpoint de administración, expuesta en `GET /grading/profiles`: por perfil, los tipos de tarjeta y los nombres de sus selectores, la imagen de corrección y la toolchain del desktop (digests certificados) y los límites. Una sola fuente de verdad: hoy `ProfileCatalogImpl`, `GradingProfileLimitPolicy` y `app.grading.profiles.*` no coinciden. La diferencia entre la imagen de corrección y la toolchain del desktop (CON-402) se acepta y se documenta en el catálogo. Todas las imágenes se publican en un único registry, a definir.
* **Perfil activo y `image` deprecado:** `GradingConfigValidator` exige que `profile` sea un perfil activo del catálogo. La clave `image` sigue admitida pero deprecada: se ignora con aviso (decisión 14).
* **Visibilidad del feedback:** aceptar y validar `suites[].visibility` y devolverlo por suite en la respuesta de la ejecución.
* **Validación espejo:** `POST /grading/config/validate` ejecutando `GradingConfigValidator` y `GradingOverlapValidator` en seco, accesible para docentes (Front-End) y para G05 (servicio a servicio).
* **Endpoint de Dry-Run:** `POST /api/sandbox/executions/dry-run` (202 + `GET /api/sandbox/executions/dry-run/{id}`), con DTO propio, el `grading.yml` borrador en el request, una representación propia del dry-run, un camino sin outbox ni Kafka, rol docente y límite por desafío (10 por hora y 1 en curso, configurable).
* **Destinos de ejecución:** Tabla `pipeline_target` con endpoint de administración, destino por defecto, asignación `(tests_repo, tests_path)` → destino con endpoint docente (HU-10.3) y validación del token del agente contra el destino de cada job. Para Actions, el token de despacho se pide al endpoint de G05 (con `actions: write`) y se renueva antes de que venza.
* **Desarrollo del Adaptador Jenkins (`JenkinsGrader`):** Implementar la integración con la API de Jenkins como un tipo de destino más:
  * **Autenticación del agente (primero):** token por job firmado por el Sandbox, atado solo al `job_id`, de un solo uso y de corta vida, pasado como parámetro enmascarado; el Jenkinsfile nunca lo entrega al contenedor del runner. No necesita el número de build (decisión 15).
  * **Despacho (después):** el `JenkinsGrader` sigue el ítem de cola hasta obtener el número de build y lo suma a la identidad de la corrida (`jenkins:<job>#<build>`).
  * **Infraestructura:** Jenkins corre en el mismo host que el Sandbox. Mitigaciones obligatorias: proxy del `docker.sock` que solo permita crear los contenedores del runner, agentes efímeros y una red de Docker separada de la del Sandbox y su base de datos.
  * **Job como código:** `Jenkinsfile` y configuración del job (JCasC / Job DSL) en un repo privado de la plataforma; nunca se leen del repo del alumno.
  * **Sin redespacho automático:** el cambio de Actions a Jenkins es manual (cambio del destino por defecto).
* **Pesos relativos (antes «suma de 100 puntos»):** HU-8.3-T1 exigía `sum(points) == 100`. Desde #722 esa regla se eliminó: los `points` son pesos que `ScoreCalculator` normaliza a 100 al calificar (`max` de la suite = `points / sum(points) * 100`, total siempre 100,00). `POINTS_SUM` queda deprecada y ya no se emite. Un `grading.yml` que no sume 100 ahora es válido.
* **Salvaguarda de bloqueo de destino:** Validar en Sandbox que no existan jobs que no sean dry-run para la tupla `(tests_repo, tests_path)` antes de cambiar su destino (409).

### Fase 1.B: Prerrequisitos en Módulo T05 (Desafíos Prácticos)

#### Acuerdos con G05 (2026-10-16, issue 2026-P4-BE/tpi-practical-challenge#194)
En la consulta técnica (`tpi-practical-challenge#194`), G05 confirmó que **no implementará** `PUT /challenges/{id}/grading-config` ni `GET /challenges/{id}/test-tree`. El acuerdo alcanzado establece:
1. El paso "Ejecución y límites" (antes "Corrección automática") es un **editor estructurado de `tests/grading.yml`**. El componente recibe el contenido actual del archivo y emite el nuevo contenido. La pantalla de autoría de G05 lo persiste mediante su endpoint existente `POST /challenges/{id}/template/sync` (y lo lee con `GET /challenges/{id}/template/files`, ambos rol `PROFESSOR` en `TemplateAuthoringController`), tratando el archivo como una plantilla opaca.
2. Sin `PUT grading-config` ni `GET test-tree`. Para el autocompletado de clases/métodos de test se analiza primero el resultado de `template/files`; si no alcanza, G08 planteará el caso puntual a G05. Mientras tanto, el docente escribe la clase y métodos a mano con validación sintáctica de formato Java.
3. Límites por rol descartados por ahora (Decisión 1A): se aplica el tope máximo del perfil del catálogo para cualquier autor.
4. Ubicación acordada: pestaña "Ejecución y límites" junto a "Rúbrica" en `edit/:challengeId`, montada por G05 una vez que su PR de rúbrica esté en `develop`.

* **Sincronización de plantilla (Single Write Channel):** G05 recibe el contenido nuevo de `tests/grading.yml` emitido por el editor estructurado y lo persiste en el repositorio de tests con su endpoint existente `POST /challenges/{id}/template/sync` vía su GitHub App. G05 no re-valida contra el Sandbox porque no interpreta el esquema.
* **Análisis de `template/files` para autocompletado:** Evaluar si `GET /challenges/{id}/template/files` devuelve información suficiente para listar clases y métodos `@Test`; de no ser así, el docente ingresa clase y métodos a mano con validación sintáctica inmediata.
* **Token para despachar Actions:** Ampliar `POST /api/practical-challenge/workspace/github/installation-tokens` para emitir `actions: write`, limitado a los repos de pipeline, y confirmar que la GitHub App tiene ese permiso.
* **Visibilidad del feedback:** Filtrar lo que ve el alumno según `visibility` de cada suite.
* **Ubicación del formulario:** Pestaña "Ejecución y límites" junto a "Rúbrica" en `edit/:challengeId` (acuerdo cerrado).

### Dependencia de Usuarios (Identidad y Usuarios)
* Propuesta formal de permisos, pendiente: roles docentes (hoy solo `PROFESSOR`) y rol que administra los destinos y el catálogo (hoy existe `ADMIN`).
* Mientras tanto, el Sandbox lee los nombres de rol de su configuración para no rehacer código cuando llegue la propuesta.

### Fase 2: Implementación del Front-End (`2026-PIV-TPI-FE`, a cargo de G08) [Depende de 1.A, 1.B y del acuerdo con G05]
* **Ubicación:** dentro de `features/challenges/practical-challenges`, el área de G05, como paso o pestaña de su flujo de autoría (decisión 16), con el guard que ya usa la autoría (`permissionGuard('authorChallenges')`) y `unsavedChangesGuard`.
* **Estado y Formularios:** NgRx SignalStore (`AGENTS.md` §2) junto con **Signal Forms de uso obligatorio** (integrado nativamente con Angular Signals y NgRx SignalStore), descartando Reactive Forms para garantizar reactividad de grano fino sin sobrecarga de RxJS ni suscripciones manuales. Es el primer uso de `@ngrx/signals` en `src/`: el store se prueba sin `TestBed` y queda como ejemplo para el resto (decisión 17).
* **Componentes:** solo del kit `@2026-p4-fe/ui`. Lo que falta (diff) se pide con `npm run ui-kit:issue` o se resuelve con lo que ya existe (lista de `GenericCheckbox`, el visor de diferencias de Monaco del área).
* **Integración con servicios:** llamadas con `HttpGenericService` (consultas con `httpResource`), validación con Sandbox (`POST /grading/config/validate`), autocompletado (análisis de `template/files` o entrada manual validada) y guardado con G05 (emitiendo `tests/grading.yml` a la pantalla de autoría para `template/sync`), y permisos con `PermissionsService` (el rol sale de `/me`).
* **Mocks:** los endpoints que todavía no existen se simulan en `mock-server/` con el proxy de desarrollo, no dentro de la app.
* **Habilitación condicionada:** Publicación bloqueada hasta que el dry-run termine con 100/100 sobre la configuración actual.

### Fuera de esta versión
* PMD con puntaje junto a tarjetas JUnit (requiere perfil por suite, `schemaVersion: 2`).
* Tests de entrada/salida como tipo de tarjeta.
* Otros lenguajes (la puerta queda abierta por el catálogo, §2.4).
* Guardar un borrador sin publicar: la sincronización de G05 (`template/sync`) hace el commit. El trabajo sin publicar lo protege `unsavedChangesGuard` mientras la página está abierta.

---

## 8. Trazabilidad con Historias de Usuario (Sprint 3: Planificación Consolidada v2 · 13 HUs · 102 pts)

> La foto estática fechada del análisis, el desglose inicial por componente (23 HUs) y la planificación consolidada en cortes verticales para Taiga (13 HUs) se encuentran en [`doc-sandbox/historias-usuario/sprint-3-2026-10-15.md`](../historias-usuario/sprint-3-2026-10-15.md).  
> La versión viva en continua edición por el equipo se encuentra en el documento compartido: https://claude.ai/code/artifact/ee8ec6ff-e46e-4985-878f-bd4ceb242686

### Mapeo Consolidado a Épicas de Taiga (v2 · Cortes Verticales Back + Front)

| Épica de Taiga | Spec | HU | Alcance | Pts | Dependencias Críticas |
| :--- | :---: | :--- | :---: | :---: | :--- |
| **G08 - EP12 Configuración de la corrección por el docente** | E8 | **HU-8.1** (Perfil y límites), **HU-8.2** (Catálogo sin redesplegar), **HU-8.3** (Tarjetas y validación), **HU-8.4** (Visibilidad feedback), **HU-8.5** (Reemplazo transitorias) | Back + Front (salvo 8.2 API) | 39 | Base de datos Sandbox; HU-8.1 (T9 Signal Forms) bloquea 8.3; HU-8.5 depende de G05 y Usuarios. |
| **G08 - EP13 Prueba con la solución modelo y publicación** | E9 | **HU-9.2** (Dry-run con solución modelo), **HU-9.3** (Revisar y publicar), **HU-9.4** (Límite dry-runs) | Back + Front | 24 | HU-9.2-T1 define modelo dry-run (desbloquea HU-10.3); HU-9.3 bloquea publicar hasta 100/100. |
| **G08 - EP14 Destinos de ejecución** | E10 | **HU-10.1** (Registrar destinos), **HU-10.2** (Despacho y validación por destino), **HU-10.3** (Elegir destino del desafío) | Back + Front (10.1/10.2 API y motor) | 21 | HU-10.3 bloquea con 409 por entregas reales (`is_dry_run = false`, HU-9.2-T1). |
| **G08 - EP09 Corrección en CI (GitHub Actions y Jenkins)** | E5 | **HU-5.6** (JenkinsGrader corrida e2e), **HU-5.7** (Aislar Jenkins en host Sandbox) | CI + Infra | 18 | HU-5.6-T9/T10 (token por job) precede a despacho; HU-5.7 aísla `docker.sock` y red. |

*Total: 12 HU nuevas (89 pts) + HU-5.6 existente (13 pts propuestos) = 102 pts.*
