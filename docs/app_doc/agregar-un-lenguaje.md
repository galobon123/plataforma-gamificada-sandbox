# Agregar un lenguaje al Sandbox

Guía para quien suma un runtime de corrección (un lenguaje con su framework de tests). Los tres que existen sirven de
ejemplo: Java (JUnit, `java21-junit`), JavaScript (Vitest, `node22-vitest`) y C# (MSTest, `dotnet10-mstest`).

Un lenguaje nuevo siempre corre **detrás del supervisor de la capa 1** (`images/common/supervisor.sh`), como Vitest y C#.
El runner Java (`images/java21-runner`, carpetas montadas y `results.json`) es un camino aparte y no es un modelo para
lenguajes nuevos. No confundirlo con `images/java21-junit`, una imagen Java detrás del supervisor que ningún perfil
registrado usa: el perfil `java21-junit` corre con `java21-runner`.

Lo que es propio de cada lenguaje y lo escribe su responsable: la imagen, `runner.sh`, las reglas del bundle y el
normalizador del reporte. Lo demás son entradas de un registro por módulo; los tests de conformidad fallan hasta que
estén todas.

## Checklist, en orden

### 1. Imagen: `images/<lenguaje><versión>-<framework>/Dockerfile`

El contexto de build es `images/` (por ejemplo
`docker build --file images/dotnet10-mstest/Dockerfile images`), así la imagen copia `common/supervisor.sh`.

- [ ] `images/.dockerignore` es una lista blanca: agregar cada archivo que copia el Dockerfile nuevo, o no llega al
      contexto. `images/.gitattributes` ya fuerza LF en `*.sh` y `Dockerfile`.

- [ ] Base fijada por digest (`FROM ...@sha256:...`, o un `ARG` con digest que el build verifica).
- [ ] `LANG=C.UTF-8` y `LC_ALL=C.UTF-8`: sin esto GNU tar escapa en octal los nombres no ASCII y el supervisor rechaza
      el bundle.
- [ ] Herramientas que usa el supervisor: `bash`, `tar`, `procps` (`pgrep`, `pkill`) y `coreutils` (`timeout`, `stat`,
      `stdbuf`, `od`, `base64`).
- [ ] Usuario y grupo `1000:1000`, único dueño de ese UID (reusarlo si la base ya lo trae).
- [ ] Framework de tests y dependencias instalados en `/libs` durante el build, versiones fijadas y verificadas; el
      contenedor corre sin red. `/libs` queda `root:root` y sin escritura (`chmod -R a-w,a+rX`).
- [ ] `COPY common/supervisor.sh /opt/sandbox/supervisor.sh`, copia de bash solo ejecutable
      (`cp /bin/bash /opt/sandbox/bash-nd && chmod 0111 ...`), supervisor `0555`, todo `root:root`.
- [ ] `/work` de `1000:1000` con modo `0700`. Si la herramienta usa rutas fijas en `/tmp`, enlazar `/tmp` a `/work/tmp`
      (lo hace C#).
- [ ] `USER 1000:1000`, `WORKDIR /work`, `ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]` y
      `CMD []`.

El agente crea el contenedor con `SupervisedSpec`: red `none`, raíz de solo lectura, `/work` en tmpfs de 64 MiB
(`noexec`, `nosuid`, `nodev`), `cap-drop ALL`, `no-new-privileges`, memoria, CPUs y procesos del perfil, y ulimits
`cpu=20`, `nofile=256` y `fsize` según el runtime (32 MiB por defecto, 64 MiB en C#). Las variables de entorno son
`SANDBOX_MEM_MB` y, solo si el descriptor declara una (`budgetVariable`), el presupuesto de tiempo del runtime: C# recibe
`SANDBOX_DOTNET_SECONDS`.

### 2. `runner.sh`

El guion no se hornea en la imagen: viaja con el agente por stdin. Va en
`grader-agent/src/main/resources/supervised/<imagen>/runner.sh`. Guardar una copia en `images/<imagen>/runner.sh` es
opcional (`dotnet10-mstest` no la tiene); si existe, las dos copias tienen que ser iguales (lo exige el test de conformidad).

Lo que garantiza el supervisor:

| Variable | Valor | Para qué |
| --- | --- | --- |
| `SANDBOX_IN` | `/work/bundle` | El bundle extraído; es el directorio actual. |
| `SANDBOX_REPORTS` | `/work/reports` | El buzón: lo que quede acá vuelve al agente en un `tar.gz`. |
| `SANDBOX_TMP` | `/work/tmp` | Temporales (el guion mismo se guarda acá). |
| `SANDBOX_STATUS` | `/work/status` | `tool-exit-code`: un entero que el agente recibe como `toolExitCode`. |
| `SANDBOX_LIBS` | `/libs` | Lo instalado en la imagen. |
| `SANDBOX_MEM_MB` | memoria del contenedor (512 si falta) | Para dimensionar el heap. |
| la variable de presupuesto del descriptor | `max(1, min(tope, timeoutSec - 5))` segundos | Solo si el runtime la declara (C#: `SANDBOX_DOTNET_SECONDS`, tope 50): la suministra `SupervisedSpec`, no el supervisor. |

`/work` es `noexec`: el supervisor corre el guion con `bash`, con stdin en `/dev/null`, solo los descriptores 0, 1 y 2
y un respaldo de pared de 55 s. stdout y stderr del guion son la evidencia del alumno, con un tope de 64 KiB cada uno.

Códigos de salida del guion y lo que hace el supervisor con ellos:

| Código del guion | `result` del sobre | Uso |
| --- | --- | --- |
| `0` | `FINISHED` | Hay resultado para leer (tests corridos, o un error del alumno marcado en `tool-exit-code`). |
| `42` | `COMPILE_TIMEOUT` | Venció un reloj de preparación (sintaxis, restore, build). |
| `43` | `OUT_OF_MEMORY` | El alumno agotó la memoria. |
| `44` | `CPU_LIMIT` | El alumno agotó su CPU. |
| `45` | `WALL_LIMIT` | Venció el reloj de pared de los tests. |
| `137` | `KILLED` (`LAYER1_TIMEOUT` si pasaron 54 s o más) | SIGKILL que el guion no clasificó. |
| corte a los 55 s | `LAYER1_TIMEOUT` | Respaldo del supervisor. |
| otro | `LAYER2_ERROR` | Falla del guion o de la herramienta. |

Reglas del guion:

- [ ] Relojes por fase con `timeout` (y `--kill-after`). Su suma, con los márgenes de kill, tiene que quedar por debajo
      de 55 s: el respaldo del supervisor no distingue fases. Para respetar el `timeoutSec` del perfil, declarar una
      variable de presupuesto en el descriptor y repartir su plazo entre las fases con un único deadline (C# lo hace); el
      guion falla cerrado (`70`) si la variable falta o está fuera de rango.
- [ ] Clasificar las señales de la fase de tests: `152` (SIGXCPU, `128 + 24`) es CPU del alumno (`44`); `137` es
      SIGKILL, que puede ser memoria o el respaldo de pared según el caso. No mandar a `42` (preparación) lo que mató la
      memoria o la CPU del alumno.
- [ ] Un error causado por el alumno (código que no compila, sintaxis inválida) sale con `0` y un `tool-exit-code`
      reconocible, nunca con un código de falla de la plataforma.
- [ ] El reporte va a `$SANDBOX_REPORTS/<nombre>`; su nombre es una entrada del descriptor. El agente lee hasta 8 MiB de
      ese archivo, y el sobre completo (con reportes y evidencia en base64) tiene que entrar en 4 MiB de stdout.
- [ ] Nada que el alumno controle cambia la herramienta: dependencias, configuración del framework y SDK los fija la
      imagen (Vitest descarta el `node_modules` del bundle; C# copia `global.json` y `NuGet.Config` de `/libs`).
- [ ] Sin finales de línea CRLF y con `#!/usr/bin/env bash` en la primera línea.

### 3. Bundle: `grader-agent/.../run/<Lenguaje>Bundle.java`

Arma el tar que recibe el supervisor a partir del tarball del alumno y de los tests ya filtrados.

- [ ] Una clase con `static byte[] assemble(byte[] source, byte[] tests) throws RunException`.
- [ ] Topes del supervisor: 500 entradas, 256 bytes de ruta, 10 niveles y 2 MiB de tar sin comprimir; solo archivos
      regulares. Un proyecto que no entra se rechaza, no se recorta.
- [ ] Sin traversal, links ni entradas repetidas; los tests ocultos reemplazan a los archivos del alumno con la misma
      ruta.
- [ ] El `grading.yml`, las soluciones de referencia y los tests propios del alumno nunca entran: todo lo que entra es
      legible por el código del alumno.
- [ ] El filtro de archivos de tests es una constante de `TestLanguage` (extensiones y, si hace falta, una regla de
      alcance como la de C#, que solo toma `hidden/`).

### 4. Normalizador y resultados

- [ ] Un normalizador en `grader-agent/.../normalize/` que lee el reporte crudo (sin entidades externas si es XML) y lo
      lleva al modelo normalizado: estado por test, peor estado ante filas repetidas, `skipped` nunca pasa a `passed`.
- [ ] Una clase `<Lenguaje>Results` en el paquete raíz del agente que pasa del sobre al `AgentResult`, con el mismo
      mapeo que las existentes: `FINISHED` lee el reporte; `WALL_LIMIT` y `CPU_LIMIT` dejan las suites en `TIMEOUT`;
      `OUT_OF_MEMORY` en `OOM`; `LAYER1_TIMEOUT` y `COMPILE_TIMEOUT` son `INFRA_ERROR wall_clock_exceeded`; cualquier otro
      resultado, o un sobre ilegible, es `INFRA_ERROR runner_failed`.
- [ ] Un runner que sale con `exit 70` (`LAYER2_ERROR`) es `INFRA_ERROR runner_failed`; `results_missing` solo sale si el
      script termina en 0 sin reporte. Un reporte sin tests nunca aprueba (Vitest lo trata como
      `results_missing`, C# como `results_invalid`): un código 0 no prueba que los tests hayan corrido.
- [ ] Un valor desconocido del reporte (un outcome nuevo del framework) se decide de forma explícita: si es un estado
      de un test, se mapea por test; descartar todo el envío como `INFRA_ERROR` es la última opción.
- [ ] Un método `build<Lenguaje>` en `ResultPipeline` que aplica el mismo presupuesto de bytes que los demás.

### 5. Entradas del registro

En la api (`api/src/main/java/ar/edu/utn/frc/tup/p4/grading/domain/`):

- [ ] `profile/CardSelector`: las constantes de los dos formatos, `<familia>-<qué>` (por ejemplo `dotnet-type-name` y
      `dotnet-method-name`). El prefijo es la familia.
- [ ] `config/SelectorSyntax`: una constante con los validadores de `select.classes` y `select.methods` y sus textos. Su
      nombre se persiste en el snapshot del job: no se renombra nunca.
- [ ] `manifest/RunnerKind`: una constante con el nombre que viaja en `runner.kind`.
- [ ] `profile/TestRuntime`: una constante que une familia, formatos, formatos que eligen el runtime, sintaxis y kind.
      `CardSelector.ALLOWED_FORMATS`, `GradingProfile.runnerKind()`, `SelectorSyntax.of`, el mensaje de familia y
      `BuildGradingManifest` lo leen de acá.

En el agente (`grader-agent/src/main/java/ar/edu/utn/frc/tup/p4/agent/`):

- [ ] `manifest/RunnerKind`: la misma constante y el mismo nombre de cable que en la api (un test compara las dos).
- [ ] `run/TestLanguage`: extensiones y regla de alcance de los tests.
- [ ] `run/SupervisedJob.RuntimeKind`: carpeta de la imagen (ubica `runner.sh`), nombre del reporte, `fsize`, lenguaje
      de tests, bundle y nombre para los mensajes.
- [ ] `SupervisedRuntime`: une el `RunnerKind` del manifiesto con su `RuntimeKind` y su `build<Lenguaje>`. `GradingFlow`
      no se toca.

Si los suites del lenguaje no tienen la forma clases/métodos (Vitest usa archivos y nombres), también hace falta un
lector en `manifest/ManifestSuites` y su rama en `ManifestParser.grading`.

### 6. Payload del perfil

- [ ] Un script como `images/dotnet10-mstest/profile.ps1` que imprime el JSON del alta administrativa
      (`POST /api/sandbox/admin/grading/profiles`), con `active: false`, la imagen por digest como parámetro, los
      `card_types` con los formatos nuevos y `tool_version`. No hace HTTP ni inventa digests.
- [ ] Sus límites tienen que cumplir las invariantes de `GradingProfile` (opciones ascendentes que contienen el default,
      una sola familia de selectores).

### 7. Documentación

El contrato vive en dos lugares y tienen que decir lo mismo:

- [ ] `docs/app_doc/<lenguaje>-runtime.md`: componentes, layout del alumno y de los tests, relojes, casos y activación
      (modelo: `csharp-runtime.md`), enlazado desde el `README.md` de la raíz.
- [ ] `doc-sandbox/arquitectura/06-api.md` y `06-api.openapi.yaml`: la lista de `format` y el `runner.kind`.
- [ ] `doc-sandbox/arquitectura/10-contrato-cli-del-runner.md`: kinds del modo supervisado y familias de selectores.

### 8. Tests

- [ ] Los de conformidad ya existen y recorren el registro: `TestRuntimeConformanceTest` (api) y
      `SupervisedRuntimeConformanceTest` (agente). Al agregar las constantes fallan hasta que esté todo.
- [ ] Propios del lenguaje: bundle (privacidad, traversal, links, topes), normalizador (reporte válido, inválido,
      repetidos, ignorados, valores desconocidos, XML externo), `<Lenguaje>Results` (cada fila de la tabla de resultados),
      `GradingFlow` de punta a punta con un contenedor simulado (modelo: `GradingFlowDotnetTest`) y perfil
      (modelo: `DotnetProfileTest`).
- [ ] Escenarios reales con Docker (modelo: `DotnetContainerIntegrationTest`, opt-in): correcto, fallido, error del
      alumno, cero tests, timeout y memoria. **Ningún CI los corre**: hay que ejecutarlos a mano y dejar el resultado en
      la PR.

### 9. Orden de activación

1. Desplegar api y agente que entienden el kind nuevo. Un agente anterior rechaza el `runner.kind` desconocido: no
   activar el perfil mientras convivan versiones.
2. Publicar la imagen, registrar el perfil inactivo con su digest y verificar que el ejecutor puede bajarla.
3. Certificar la plantilla del ejercicio con ese perfil.
4. Activar el perfil y, por último, el lenguaje en Practical, después del E2E en producción.

## Los tres runtimes como ejemplo

| | Java | JavaScript | C# |
| --- | --- | --- | --- |
| Perfil / imagen | `java21-junit` / `images/java21-runner` | `node22-vitest` | `dotnet10-mstest` |
| Modo | Runner Java, sin supervisor | Supervisado | Supervisado |
| `runner.kind` | se omite (`junit`) | `vitest` | `dotnet` |
| Formatos | `java-binary-name`, `java-identifier` | `vitest-test-file`, `vitest-test-name` | `dotnet-type-name`, `dotnet-method-name` |
| Snapshot | `JAVA` | `VITEST` | `DOTNET` |
| Tests que entran | `.java` | `.js`, `.mjs`, `.cjs` | `hidden/` con `.cs`, `.csproj`, `.json`, `.resx`, `.txt` |
| Bundle | carpetas montadas | tests aplanados en la raíz | `src/Exercise/` y `tests/hidden/` |
| Reporte | `results.json` | `junit.xml` | `results.trx` |
| Relojes de fase | los del runner Java | sintaxis 20 s; tests 10 s de CPU y 30 s de pared | un presupuesto compartido por restore, build y tests: 25 s con perfil de 30 s, 50 s con 60 s |
| Error del alumno | compilación | `toolExitCode` 1 con `SyntaxError:` | `toolExitCode` 81 cuando restore o build rechazan el proyecto (salida 1) |
| `fsize` | 32 MiB | 32 MiB | 64 MiB |

Spring (`java21-spring`) no entra en esta tabla porque no se elige como los tres de arriba: su perfil declara los
mismos formatos `java-binary-name`/`java-identifier` que `java21-junit`, así que `TestRuntime.of()` lo resuelve a
`JUNIT` igual que a cualquier perfil de Java. El `runner.kind` que termina en el manifiesto (`java_web`, mapeado a
`SupervisedJob.RuntimeKind.SPRING`) lo decide `ServiceStackPolicy` a partir del stack de servicio declarado en el
plan de composición (`spring-boot`/`spring-boot-jpa-h2`), no un formato de `grading.yml`. Sus propios topes están en
`SupervisedJob.RuntimeKind.SPRING`: `fsize` 64 MiB (igual que .NET, por el classpath de Boot y la base H2) y 50 s de
CPU (ver `SupervisedSpec.SPRING_CPU_SECONDS`).

## Lo que dejó la revisión de la PR #670

- **Relojes fijos frente al timeout del perfil.** El `timeoutSec` del perfil fija cuánto espera el agente
  (`timeoutSec` + 30 s); si `runner.sh` usa relojes propios que no lo leen, el docente elige 60 s y los tests igual cortan
  donde diga el guion. C# lo resolvió con un presupuesto que el agente suministra y todas las fases comparten.
- **Un fallo de restore o build causado por el alumno no es `INFRA_ERROR`.** Un `.csproj` o un lock del alumno que no
  restaura no puede salir como falla de plataforma: el alumno la provocaría a voluntad. C# lo marca con un
  `tool-exit-code` propio (81) cuando la herramienta rechaza el proyecto con salida 1, y deja `70` para que se caiga la
  herramienta.
- **Señales.** Un build terminado por `137` o `152` no es un timeout de preparación: memoria va a `43` y CPU a `44`.
- **Tests con datos.** Con `[DataRow]` el TRX trae un resultado padre con resultados internos; los conteos tienen que
  coincidir o todo el envío termina en `results_invalid`. Probar con un reporte real del framework, no solo con XML
  mínimo.
- **Valores desconocidos.** Descartar todo el envío por un outcome que el normalizador no conoce es la última opción:
  decidir cada valor documentado del framework (C# mapea `Inconclusive` a omitido y `Pending`, `Warning` y similares a
  error por test; solo un valor fuera de la lista falla el envío).
- **Docker fuera de CI.** Los escenarios reales con la imagen son opt-in: un cambio en `runner.sh` o en la imagen solo se
  comprueba corriéndolos. Que usen `RunnerContainer` y `SupervisedSpec`, como el de C#, para que un cambio de aislamiento
  también los alcance.
- **Dos lugares de documentación.** `docs/app_doc` y `doc-sandbox/arquitectura` se contradijeron (formatos y familias
  sin `dotnet`). Actualizar los dos en la misma PR.
