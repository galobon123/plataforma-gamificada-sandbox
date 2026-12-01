# 08 · Decisión: entrada por repositorio, libertad de T05 y Jenkins

Estado: **borrador para discutir con la cátedra**. Nada de esto está implementado.

## 1. Contexto

La cátedra planteó cambiar el contrato: T05 enviaría la URL de un repositorio y el sandbox haría `git clone`,
correría un `setup.sh` general, un comando para ejecutar el código y `test.sh`. Además pidieron dar más libertad
a T05, poder correr todo en local, investigar Jenkins y capturar información del proceso de desarrollo del alumno
(uso de git y de IA).

Hoy el contrato es otro: T05 envía un bundle inline (`files[]` en base64) a `POST /api/sandbox/executions`, con
un catálogo cerrado de tres perfiles (`java21-junit`, `java21-pmd`, `java21-checkstyle`). El contenedor corre sin
red (`ContainerSpec.java:114`, `:157`) y el bundle entra por stdin como tar (D5).

## 2. Qué se puede reusar y qué cambia

**Se reusa sin cambios:** el flujo `api` → outbox → RabbitMQ → `worker` → `ejecutor`, el evento
`ExecutionCompleted` (claim-check) y el modelo de resultado crudo (D22, sin veredicto de negocio).

**Cambia:**

| Área | Hoy | Con entrada por repo |
|---|---|---|
| Entrada | `files[]` inline, validado en la API (500 archivos, 64 KiB, 1 MiB, rutas, base64) | `repoUrl` + `ref`; esas validaciones pasan a ser fallos asíncronos del worker |
| Idempotencia | huella SHA-256 del contenido | hay que resolver el commit SHA antes de calcularla (un `main` mutable rompe la huella) |
| Base de datos | `execution_files` | columnas `repo_url`, `repo_ref`, `commit_sha` y migración nueva |
| Catálogo | tres fuentes duplicadas (API, JSON del ejecutor, Dockerfiles) | una sola fuente si los perfiles pasan a ser datos |
| Reglas de la API | específicas de Java (`FileRole`, extensiones, paquete reservado) | generalizarlas o moverlas al perfil |

## 3. Libertad de T05: opciones

1. **Perfiles como datos.** Un perfil es imagen + límites + texto del `runner.sh`, que ya viaja por stdin en cada
   ejecución. Un endpoint permite que T05 cree perfiles. Requiere catálogo persistente con una sola fuente, tope
   a los límites (`MAX_MEMORY_MB`, `MAX_CPU_S`), scope propio para crear perfiles, versionado, y una lista blanca
   de imágenes base (si T05 nombra cualquier imagen, el `ejecutor`, que tiene `docker.sock`, haría pull de código
   ajeno). Reabre D17 (catálogo sin CRUD); D18 se conserva porque los límites siguen en el perfil.
2. **Perfil `generic`.** Un único perfil que corre `setup.sh` y `test.sh` del repo. Es lo más liviano, pero el
   `setup.sh` no puede descargar dependencias sin red.
3. **`setup.sh` arbitrario por request.** Máxima libertad y mayor riesgo; es el "formulario" que D18 y P1 evitan.

## 4. Seguridad: qué soltar y qué conservar

Soltar el catálogo cerrado, el script fijo y el formato rígido del bundle da la libertad pedida. Se propone
conservar, porque casi no limitan a T05: `docker.sock` inaccesible desde el contenedor y el request; usuario no
root, `cap_drop ALL` y `no-new-privileges`; topes de memoria, CPU, PIDs y tiempo; y que el request nunca elija
flags del contenedor. Sin esto, un `setup.sh` malicioso podría controlar la máquina que corre el `ejecutor`.

**La red es la decisión más cara.** `git clone` y la descarga de dependencias la necesitan. Si se abre solo
durante `setup` y se cierra antes de `test.sh`, hay que usar una red Docker aparte, sin ruta al tailnet ni a
Eureka. Cualquier apertura debe quedar documentada como riesgo aceptado (formato de `03-aislamiento.md` §10).

## 5. Jenkins

Se investigó con fuentes oficiales (jenkins.io, Docker docs). Conclusiones:

- **Es viable.** Se dispara con `buildWithParameters` (usuario + API token), es asíncrono, y los resultados se
  consultan por API o con un callback desde el pipeline. `archiveArtifacts` permite guardar extras como un `git log`.
- **Como reemplazo del `ejecutor` no se recomienda.**
  - El aislamiento vive en el Jenkinsfile. Si el Jenkinsfile viene del repo del alumno, puede omitir
    `--network none` o montar el host. Con un Jenkinsfile propio queda igual que el `ejecutor`, no mejor, y
    equivale a reimplementarlo como script.
  - Jenkins necesita `docker.sock`, igual que el `ejecutor`: no reduce ese riesgo.
  - Suma superficie: plugins con CVEs y bypass históricos del sandbox de Groovy. La doc advierte no dejar que
    pipelines no confiables usen credenciales confiables; la clave del clone debe usarse en un paso propio.
  - Suma complejidad: un servicio más, modelo asíncrono, y fallos nuevos (job huérfano, timeouts de polling).
- **Lo que sí aportaría:** historial de builds y una UI. Si la cátedra los necesita, es el argumento a favor.
- **Mantenimiento no es un cuello de botella.** El equipo confirmó que mantener el `worker` y el `ejecutor` no
  es un problema, así que el ahorro de código propio (el argumento más fuerte a favor de Jenkins) no aplica.
- **No verificado:** consumo real de RAM en local (se asume cientos de MB a ~1 GB), límites de log y artefactos, y
  el comportamiento exacto de Docker Pipeline con `--read-only` y `--network none`.

Formas de integrarlo, si se decide hacerlo: (a) reemplaza `worker` + `ejecutor`; (b) el `worker` dispara un job en
lugar de llamar al `ejecutor`; (c) Jenkins solo para clone/setup y el `ejecutor` para el test. La (b) es la más
compatible con lo existente; la (a) es la peor en seguridad y la (c) la más compleja.

## 6. Captura del proceso de desarrollo (git e IA)

Hoy nada lo modela. `reports` (archivos, tope 8 MiB) podría transportar un `git log` o una conversación exportada
sin cambiar el esquema, pero **el sandbox solo puede capturar lo que llegue en el repo o en lo que T05 entregue**:
la conversación con la IA no está en git y ocurre en la máquina del alumno. Cualquier evaluación de ese material
chocaría con D22 si la hiciera el sandbox: solo captura, evalúa T05. Además hay que decidir privacidad y
anonimización antes de guardar transcripts en la base.

## 7. Propuesta de adaptación (incremental)

1. Mantener el bundle inline y **agregar** `repoUrl` + `ref` como segunda forma de entrada. No rompe lo ya
   mergeado.
2. **Clonar en el `worker`** (con la clave, clone `--bare` y `git archive` del árbol, sin `.git` en el tar) y
   empaquetar el resultado en el mismo tar de D5. El `ejecutor` no cambia y las credenciales quedan fuera del
   contenedor. El historial se extrae aparte (sección 11). Límites a resolver: el tar admite 2 MiB y 500
   entradas. Detalle en las secciones 10 y 11.
3. Agregar el perfil `generic` con dependencias pre-instaladas en la imagen; después evaluar perfiles como datos.
4. Registrar `commit_sha` y permitir artefactos adicionales en `reports`.
5. Jenkins: solo si la cátedra lo exige o necesita la UI; en ese caso, opción (b) con Jenkinsfile propio.

## 8. Trade-offs

| A favor | En contra |
|---|---|
| T05 deja de depender de un catálogo cerrado | Un script arbitrario abre el modelo de seguridad (D18, P1) |
| Los repos reales funcionan sin adaptar el formato | Se pierde "mismo bundle, mismo resultado" (depende del repo, la red y las credenciales) |
| Habilita capturar historial git | Los tests ocultos del profesor dejan de viajar en el bundle: van en un segundo repo o el alumno los ve |
| Agregar un lenguaje se vuelve configuración, no código | Retrabajo sobre PRs y contrato ya cerrados con T05 |

`/work` es `noexec` (tmpfs de 64 MiB, 512 MB de memoria, 128 PIDs): un build real o binarios ejecutables no
entran en los límites actuales.

## 9. Decisiones pendientes para la cátedra

- ¿`setup.sh` puede correr sin red (dependencias ya dentro de la imagen) o debe poder descargarlas?
- ¿Los repos de alumnos son privados? ¿Una credencial de solo lectura o una por alumno?
- ¿Quién construye y mantiene las imágenes base: el sandbox o T05?
- ¿Se exige Jenkins, o se necesita historial de builds / UI?
- ¿Cómo se entrega la conversación con la IA, y qué privacidad se le aplica?
- ¿Cómo se protegen los tests ocultos si el alumno controla el repo?
- ¿Los repos de los alumnos son públicos o privados? Determina si el clone necesita credenciales.

## 10. Opciones para `setup.sh` (red y dependencias)

El problema central: `setup.sh` normalmente descarga dependencias (`mvn`, `npm`, `pip`) y el contenedor no tiene
red. Se investigaron siete formas de conciliarlo.

| Opción | Libertad de T05 | Seguridad | Esfuerzo | Encaje con la arquitectura |
|---|---|---|---|---|
| 1. Dependencias pre-instaladas en la imagen (`mvn -o`, `npm ci --offline`, `pip --no-index`) | Baja: solo lo previsto | Igual que hoy | Bajo-medio | Muy bien: es el catálogo ampliado |
| 2. Dos fases: `setup` con red, `test` sin red | Alta | Media: la fase 1 corre código hostil con internet | Medio | Regular: cambia el contrato; los timeouts actuales (55-70 s) no alcanzan para un `npm install` en frío |
| 3. Red con lista de dominios permitidos (proxy + red `--internal`) | Media-alta | Media: se puede exfiltrar por dominios permitidos | Medio-alto | Regular: suma un proxy |
| 4. Espejo local de paquetes (Nexus, Verdaccio, devpi) | Media: solo paquetes | Media-alta | Medio-alto | Regular: infraestructura nueva |
| 5. gVisor / Kata / rootless | Neutral | Frena el escape al host, no la red | Bajo (gVisor) a alto | Bien: es un campo `runtime` |
| 6. Confianza total (red abierta) | Total | Baja | Bajo | Muy bien |
| 7. Por niveles: catálogo sin red para lo común + nivel "custom" con red limitada | Alta con control | Alta en lo común, media en custom | Medio-alto | Bien: se apoya en `profile` |

Notas por opción:

- **1.** Requiere construir las imágenes con red, una vez y bajo control del equipo. Falla ante cualquier
  dependencia no prevista y ante paquetes con binarios nativos sin toolchain; las imágenes pesan GB.
- **2.** Variantes: (a) `docker build` con `RUN setup.sh` con red y luego `docker run --network none` sobre la
  imagen resultante; (b) dos `docker run` compartiendo un volumen nombrado. Un tmpfs muere con el contenedor y
  `/work` es `noexec`, así que binarios y `node_modules/.bin` necesitan otro punto de montaje ejecutable. La fase 1
  puede dejar artefactos maliciosos que la fase 2 ejecuta, y puede haber exfiltrado datos durante la fase 1.
- **3.** Un proxy solo se aplica si es el único camino: hace falta una red `--internal` más el proxy conectado a
  una segunda red con salida. Sin eso, un `setup.sh` que ignore `HTTP_PROXY` sale directo. HTTPS no se inspecciona.
- **4.** El espejo debe ser de solo lectura para el sandbox (si no, un contenedor puede envenenar el caché del
  siguiente). No cubre `curl https://...` arbitrarios ni dependencias por URL o por `git clone`.
- **5.** Un runtime más fuerte mitiga el escape al host, no la exfiltración, el minado ni el pivote por red.
- **6.** Riesgos que persisten incluso en una demo: compromiso del host si hay `docker.sock` o `--privileged`,
  pivote hacia la LAN, la tailnet o los servicios del compose, robo de secretos del host y abuso de la red de los
  docentes.

Mitigaciones baratas que valen para cualquier opción y no recortan libertad: sin `docker.sock` ni `--privileged`
dentro del contenedor, `cap_drop ALL`, `no-new-privileges`, usuario no root, topes de memoria, CPU y PIDs,
contenedor efímero con timeout total, y una red propia sin ruta al tailnet ni a los servicios internos.

**Verificado con fuentes:** opciones de `docker run` (`--tmpfs noexec`, `--read-only`, `--runtime`), que el
endpoint del daemon accesible desde un contenedor permite escalar privilegios, instalación de gVisor por apt y
su modelo de seguridad, que Firecracker necesita KVM, rootless Docker, `pip --no-index --find-links`,
`npm --offline`, `dependency:go-offline` de Maven, Nexus CE y Verdaccio.

**No verificado en fuente primaria:** reglas concretas de bloqueo (`--internal`, cadena `DOCKER-USER`) hacia
host, LAN, tailnet y metadata; limitaciones de rootless; Kata con Docker en Ubuntu; compatibilidad y rendimiento
de gVisor con JVM, npm y pip. Falta un experimento local: red `--internal` más un `setup.sh` hostil que ignore
el proxy, para confirmar que la salida queda realmente bloqueada.

## 11. Git: clone seguro y captura del proceso

### Clonar

- Git no copia los hooks del remoto al clonar. Hubo CVEs recientes: CVE-2025-48384 (ejecución de código con
  `--recursive`, corregido en 2.50.1), CVE-2025-48385, CVE-2024-50349 y CVE-2024-52006 (credential helper, corregidos
  en 2.48.1). Hay que fijar `git >= 2.50.1` en la imagen del `worker` y no usar `--recurse-submodules`.
- Clone `--bare` y `git archive` del árbol: nunca hay checkout en el `worker`, así que no se escriben symlinks ni
  rutas raras. El tar resultante se valida con el mismo validador de hoy (2 MiB, 500 entradas, sin symlinks).
- `-c protocol.file.allow=never`, `GIT_ALLOW_PROTOCOL=https`, timeout duro, tope de tamaño (git no tiene un tope
  nativo de bytes: medir después del clone), usuario sin privilegios, directorio efímero, `HOME` y
  `GIT_CONFIG_GLOBAL` propios y `-c core.fsmonitor= -c core.hooksPath=/dev/null`.
- Fijar el commit: `git ls-remote <url> <ref>` resuelve el ref sin clonar y `git rev-parse HEAD` verifica lo
  clonado. Se guarda el SHA en el resultado (idempotencia y reproducibilidad). Para HTTPS conviene aceptar solo el
  SHA completo.
- Dónde clonar: en el `worker`. Clonar dentro del contenedor rompe `NetworkMode none` y expondría las credenciales
  al código del alumno. Una alternativa es un contenedor de clone dedicado con red solo hacia el host git (más
  aislamiento, más piezas).

### Credenciales

| Opción | Alcance | Expiración | Comentario |
|---|---|---|---|
| Deploy key | un repo, solo lectura | ninguna | no se reutiliza entre repos |
| Fine-grained PAT | un dueño, repos elegibles | configurable (30 días por defecto) | atado a una persona |
| Token de instalación de GitHub App | repos y permisos acotables | 1 hora | la recomendada para integraciones |

Para repos privados de alumnos, la mejor opción es un token de instalación de una GitHub App acotado al repo. El
token va por variable de entorno con `GIT_ASKPASS`, no en la URL ni en `argv`, se redacta en los logs y nunca
entra al tar que va al contenedor. Pendiente: quién genera el token, T05 (lo pasa por request, el sandbox no
guarda secretos de larga vida) o el sandbox (guarda la clave privada de la App).

### Capturar el proceso de desarrollo

- **El sandbox puede:** `git log --numstat` con un formato fijo y un tope de bytes. Informa ritmo de trabajo.
- **No es confiable:** las fechas y autores de los commits se pueden falsificar; un rebase o un push forzado
  oculta pasos; el reflog no se clona.
- **`--depth 1` pierde el historial.** Para evaluar proceso hace falta el historial completo, o al menos N
  commits. `--filter=blob:none` trae commits y árboles sin contenido, que suele ser barato. Como `--numstat` puede
  pedir blobs bajo demanda, el log se debe extraer **antes** de descartar el token, o hacer un clone bare completo
  con tope de tamaño. El log va como archivo en `reports`.
- **El sandbox no puede** ver la máquina del alumno. La conversación con la IA y los comandos de shell solo llegan
  como archivos que el alumno entregue.

| Opción | Qué captura | Confianza | Esfuerzo | Pertenece a |
|---|---|---|---|---|
| Clone bare + `git archive` en el worker | código a ejecutar | alta (con git >= 2.50.1) | medio | Sandbox |
| `ls-remote` + `rev-parse` | SHA fijado | alta | bajo | Sandbox |
| `git log --numstat` acotado, historial completo | commits, fechas, autores | media: forjable | bajo | Sandbox |
| Eventos de push del servidor | historial real de pushes | alta | medio | T05 o infraestructura del repo |
| Transcript exportado y commiteado | chat con IA | baja: editable | bajo | Alumno |
| Hooks de Claude Code que copian el transcript | prompts y respuestas | media-baja | medio | Entorno del alumno |
| OpenTelemetry de Claude Code a un colector | prompts y herramientas | media | medio | T05 o la escuela |
| Gateway de LLM (LiteLLM u otro) | request y response de LLM | media-alta, solo si es el único camino | medio-alto | Escuela |
| `HISTFILE` / asciinema | comandos de shell | baja | bajo | Alumno |
| Hooks de git (pre-commit, commit-msg) | eventos de commit | muy baja: no se clonan | bajo | Alumno |
| Recorder dentro del sandbox | lo que corre en el sandbox | alta, pero acotada | bajo-medio | Sandbox |

No se puede garantizar: que una transcripción sea completa o no editada, que el alumno no haya usado otro
asistente o dispositivo, que las fechas de commit reflejen cuándo se escribió el código, ni que el proceso
capturado sea el que produjo el código evaluado.

**No verificado:** CVE-2024-32002 y CVE-2022-39253; los valores por defecto de `protocol.*.allow`; el
comportamiento exacto de `--filter=blob:none` con `--numstat`; el de LFS sin `git-lfs` instalado; si Claude Code
permite que la escuela imponga OTel o hooks sin que el alumno los desactive; y los formatos de export de Cursor y
Copilot Chat.

### Privacidad (preguntas para la cátedra)

¿Los alumnos consienten la captura de prompts y comandos, es obligatoria u opcional? ¿Pueden revisar y redactar
antes de entregar (secretos, datos personales)? ¿Se anonimiza antes de que la evalúe otro equipo, y quién puede
verla? ¿Cuánto se retiene y quién la borra? ¿La política de la institución y de los proveedores de IA permite
enviar estos datos a un gateway propio?

## 12. Propuesta de reparto de responsabilidades

**Propuesta a validar con T05 y con la cátedra; no es un acuerdo vigente.** Parte de lo ya decidido (D22: el
sandbox entrega salida cruda y no emite veredicto de negocio) y del análisis de este documento.

| Tema | Sandbox (tema 06) | T05 (Desafíos Prácticos) | Cátedra / plataforma |
|---|---|---|---|
| Entrada | Validar la forma del request; resolver el ref a un commit SHA; clonar el repo de forma segura | Decidir y enviar qué se ejecuta (URL + ref, bundle o ambos); definir el perfil o el `setup.sh` | Fijar el contrato final y la política de libertad |
| Ejecución | Correr `setup`, el comando y `test.sh` en un contenedor aislado, con límites y timeouts | Elegir el perfil y aportar los tests | Decidir si `setup.sh` puede usar red |
| Credenciales de clone | Usar el token solo en el `worker`; nunca dentro del contenedor ni en los logs | Emitir el token de acceso (por ejemplo de una GitHub App), si los repos son privados | Definir la política de acceso a los repos |
| Resultado | Devolver salida cruda (`stdout`, `stderr`, `exitCode`, reportes) y el SHA ejecutado | Interpretar el resultado y decidir aprobado o no (D22) | — |
| Historial de git | Extraer un `git log` acotado y devolverlo como archivo en `reports` | Evaluar el proceso a partir de ese historial | Definir qué se evalúa |
| Conversación con la IA y comandos | Transportar el archivo si llega en el repo o en `reports`; no puede verla por sí mismo | Definir qué se entrega y evaluar | Elegir cómo se captura del lado del alumno (export, gateway, etc.) y fijar privacidad, consentimiento y retención |
| Perfiles e imágenes base | Mantener la spec fija de seguridad; ejecutar solo imágenes permitidas | Definir qué perfiles necesita | Decidir quién construye y mantiene las imágenes base |
| Seguridad | Conservar `docker.sock` inaccesible, no-root, `cap_drop ALL`, topes de recursos y red aislada | Respetar los límites del contrato | Aceptar por escrito cualquier riesgo que se abra (por ejemplo la red) |

Puntos a confirmar:

- Que la evaluación del proceso de desarrollo y de la IA sea de T05 y no del sandbox, por D22.
- Que la captura del lado del alumno (conversación con la IA, comandos) no sea responsabilidad del sandbox, que
  solo puede recibir lo que se entregue.
- Quién emite el token de clone y quién construye las imágenes base.

## 13. Recomendación

Opción 7 (por niveles): catálogo sin red como base (opción 1) y un nivel "custom" con `setup` en dos fases
(opción 2) sobre una red `--internal` con espejo de paquetes (opción 4), con gVisor como capa extra (opción 5).
Lo común queda como hoy y el riesgo se concentra en un camino explícito. Para git: clone bare en el `worker`,
token de GitHub App por request, SHA fijado y el historial como archivo en `reports`.
