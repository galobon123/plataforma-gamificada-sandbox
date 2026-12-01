# 10 · Contrato de línea de comandos del runner (HU-4.3)

Estado: **descrito desde el código de los PRs #145 a #158 y #6893 de `tpi-sandbox`; los puntos marcados [propuesta] no están
confirmados con el equipo.** Fecha: 2026-10-08. Para quien implemente el `grader-agent` (HU-3.2) y para quien publique la
imagen (HU-6.1).

## 1. Qué es

El runner corre **dentro de un contenedor sin red**, lo lanza el agente (de confianza) y ejecuta el código del alumno
(no confiable). Hace, en este orden: limpia la carpeta de salida, lee `suites.json`, arma el espacio de trabajo con el
proyecto del alumno y los tests ocultos, compila una vez, **borra los fuentes de los tests ocultos**, corre cada suite
en su propia JVM y escribe `results.json`. Las decisiones de cada pieza están en `odd/tasks/hu-4-3-*.md`.

## 2. Cómo se invoca

La imagen es `images/java21-runner/` (usuario `1000:1000`). Su `ENTRYPOINT` es `java ... RunnerMain`, así que el agente
pasa solo los argumentos. Los **tests ocultos entran por la entrada estándar** (por eso `docker run -i`).

```
docker run --rm --init -i --network none --read-only --cap-drop ALL --security-opt no-new-privileges \
  --user 1000:1000 --memory 512m --pids-limit 100 \
  --tmpfs /work:rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000 \
  -v <carpeta-del-alumno>:/input:ro -v <carpeta-de-salida>:/output \
  <imagen>@sha256:<digest> \
  --student /input --suites /input/suites.json \
  --output /output --output-base /output --work /work \
  --libs "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*" \
  < tests-ocultos.tar
```

| Argumento | Obligatorio | Significado |
|---|---|---|
| `--student <dir>` | sí | Proyecto del alumno, de solo lectura. El runner lo copia; nunca lo modifica. |
| `--suites <archivo>` | sí | `suites.json` (sección 4). |
| `--output <dir>` | sí | Carpeta donde se escribe `results.json`. Se **vacía** antes de empezar. |
| `--output-base <dir>` | sí | Único lugar dentro del cual puede estar `--output`. Tiene que ser exclusiva del runner. |
| `--work <dir>` | sí | Carpeta de trabajo (vacía o inexistente). Ahí se compila y ahí corre el código del alumno. |
| `--libs <classpath>` | sí | Jars de JUnit y del runner, separados por el separador de rutas de la plataforma (`:` en la imagen del contenedor). **No** incluir `--work`: el runner lo agrega solo. |
| `--total-timeout-seconds <n>` | no | Tope para todas las suites juntas, de 1 a 86400 (por defecto 3600). [propuesta] |
| `--expect-memory-mb <n>` | no | Verifica desde adentro que el contenedor tenga un tope de memoria no mayor a `n`. [propuesta, #6893] |
| `--suite-heap-mb <n>` | no | Heap máximo (`-Xmx`) de la JVM de cada suite, de 16 a 65536 MiB (por defecto 256). Si falta, el runner lee la variable de entorno `SUITE_HEAP_MB` con el mismo rango; un valor inválido en la variable se ignora con una advertencia en stderr y rige el 256 (es un error nuestro, no del alumno). **El agente no manda el flag, manda la variable**: calcula `memory_mb` menos una reserva de 160 MB. Una imagen del runner anterior ignora la variable y conserva sus 256 MB, así que el cambio es compatible con las imágenes ya fijadas por digest. Por debajo de 64 MB de heap (`memory_mb` de 223 o menos) una suite no es realista. |
| `--expect-pids <n>` | no | Ídem para el máximo de procesos. [propuesta, #6893] |
| `--expect-cpus <n>` | no | Ídem para la CPU (decimal). [propuesta, #6893] |

**Límites del árbol del alumno.** Antes de compilar, la copia a `--work` admite como máximo 10.000 archivos,
16 MiB de contenido, 1.000 directorios bajo la raíz y 20 niveles de directorios. La raíz del proyecto tiene
profundidad cero y no consume el máximo de directorios; un archivo ubicado en un directorio del nivel 20 se admite.
Los enlaces omitidos no consumen el presupuesto de directorios. El directorio que excede cualquiera de los límites
se rechaza antes de crearlo. `CopyLimits` permite límites personalizados y conserva su constructor de archivos/bytes.

Superar un límite de copia produce `compilation.status: FAILED`, suites e invocaciones vacías y salida del runner
con código 0, como ya ocurría al superar archivos o bytes. El código 0 indica que se produjo un resultado válido;
no indica que el proyecto haya compilado ni aprobado.

Reglas que el runner exige (si no se cumplen, sale con código 2): ningún valor vacío; ninguno de los seis argumentos
obligatorios repetido (en `--total-timeout-seconds` gana el último valor);
`--output`, `--work` y `--student` no pueden ser iguales, estar uno dentro de otro ni solaparse; `--output` no puede
contener `..` y debe estar dentro de `--output-base`; ni `--output` ni ninguna parte de su ruta por debajo de `--output-base`
puede ser un enlace simbólico; cada entrada de `--libs` es una ruta absoluta y no está dentro de
`--student` ni de `--work`.

Los `--expect-*` son **opcionales**: sin ellos el runner se comporta como antes. Con alguno, el runner lee los cgroups del
contenedor **antes de leer nada del alumno**; si el límite no está aplicado, o no se puede comprobar, termina con código 1
y sin `results.json`. El agente debe pasarlos a partir de los límites del manifiesto con los que arrancó el contenedor.

**Tiempo del contenedor.** El tope `--total-timeout-seconds` cuenta solo las suites. Antes corren la extracción del tar y la
compilación (hasta 20 segundos de reloj). El tiempo máximo con el que el agente mata al contenedor tiene que ser entonces
el tope total más 20 segundos más un margen; si es igual al tope, el contenedor puede morir antes de que se escriba
`results.json` y la corrida se confunde con una falla de infraestructura.

**Copia desde fuentes.** El runner copia las fuentes y los recursos regulares del alumno a `--work`, conservando
sus rutas. Omite enlaces, entradas especiales y archivos terminados en `.class` o `.jar`, sin distinguir mayúsculas;
los binarios precompilados no se usan para evaluar el proyecto. Se cuentan como entradas omitidas en `linksSkipped`
del resultado de copia y no consumen el límite de 10.000 archivos o 16 MiB copiados. El origen nunca se modifica.
Se conservan los directorios, incluso si su nombre termina en `.jar`, y recursos como `manual.class.txt`.

**Prioridad del classpath.** Tanto al compilar como al ejecutar, las librerías de `--libs` van primero, en el orden
recibido, y el directorio de clases de `--work` va al final. Así una clase precompilada en el directorio del alumno
no tapa una clase de JUnit u otra librería durante la compilación.

## 3. Entrada estándar: los tests ocultos

Un **tar** con los fuentes de los tests. El runner lo extrae con la misma política del supervisor: solo archivos
regulares y carpetas; hasta 500 entradas; nombres de hasta 256 bytes y 10 niveles; 2 MiB en total (1 MiB por archivo);
sin duplicados, sin rutas absolutas ni con `..`, sin enlaces. Cualquier otra cosa termina con código 1. Si un test
oculto tiene la misma ruta que un archivo del alumno, **el test oculto pisa al del alumno** (y también reemplaza a un directorio del alumno en esa ruta, o un archivo del alumno ubicado en una carpeta padre del test oculto); los enlaces simbólicos del alumno se eliminan y nunca se siguen.

## 4. `suites.json` (`sandbox.runner.suites/v1`)

```json
{"schema": "sandbox.runner.suites/v1",
 "suites": [{"id": "basicos", "classes": ["ej4.BasicTest"], "methods": ["optional"], "timeout_seconds": 30}]}
```

Archivo regular de hasta 256 KiB, UTF-8 sin BOM, sin claves desconocidas ni repetidas. Hasta 100 suites. `id`: empieza con
letra o dígito, de 1 a 64 caracteres entre letras, dígitos, `.`, `_` y `-`, sin terminar en punto, único sin distinguir
mayúsculas. `classes`: nombres binarios de Java, sin repetir. `methods`: opcional y solo si la suite tiene **una** clase.
`timeout_seconds`: de 1 a 3600. Un archivo inválido termina con código 2.

### 4.1 Qué se acordó con G05 (2026-10-08) **[acordado en principio, pendiente de configurar]**

- **Raíz del código fuente.** El runner compila todos los `.java` que encuentra bajo la carpeta que recibe en `--student`
  (no exige `src/main/java`), así que sirve la carpeta que G05 ya usa (`app/` o `template/starter/`).
- **Clase JUnit.** La genera y la commitea G05 (`GeneratedChallengeTests.java`, con su `JunitTestSourceGenerator`), junto con
  un `grading.yml`, **en el mismo commit que los casos** y al publicar o actualizar el contenido, no al despachar. El
  `tests_sha` fija así qué suite se corrió. El `suites.json` nombra esa clase en una suite.
- **Repo de tests.** Esta entrega usa el template existente (`tests_repo` = el repo del desafío, `tests_sha` = su
  `version_commit_sha`) sin credencial nueva. Pasar a un repo privado dedicado solo cambia el valor de `tests_repo`; la App
  de G05 cubre los repos nuevos de la organización. Nuestra `api` necesita un token de **solo lectura** sobre ese repo
  (Contents: read): quién lo emite está por resolver con G05 y con HU-1.2.
- **Quién baja y quién arma el tar.** La `api` (HU-1.2) baja de GitHub el tarball completo del repo de tests y lo guarda
  entero (`tests_tarball`). El agente (HU-3.2) recibe ese tarball, le saca el prefijo `owner-repo-<sha>/`, se queda con el
  subárbol de `tests_path` y lo re-empaqueta como tar para la entrada estándar del runner. Hoy esto no está hecho: la `api`
  todavía no le entrega `tests_tarball` al agente.
- **`tests_path` apunta a una subcarpeta con la clase y el `grading.yml`** (por ejemplo `template/tests/generated/`), no a todo
  `template/tests/`. La `api` lee el `grading.yml` de ahí (`grading_config`). **Al runner el agente le pasa solo los `.java` de
  la clase, nunca el `grading.yml`**: el runner no lo lee y borra solo los `.java` de los tests, así que lo que no sea `.java`
  y entre al tar queda legible para el código del alumno (por ejemplo los JSON con los casos). Los topes del tar de la sección 3
  se aplican a lo que recibe el runner.
- **En el `suites.json`**, el nombre de la clase va con su paquete si lo tiene.
- **Riesgo conocido de G05, fuera de este contrato.** Con el template como `tests_repo`, los casos privados siguen en el repo
  del alumno y en su historia (la protección es la proyección de su API). Lo cierran sus historias de tests reservados.

### 4.2 Layout de tests JavaScript (`node22-vitest`) **[implementado en el agente; ver "Modo supervisado"]**

Equivalente de 4.1 para el perfil `node22-vitest` (D48), que usa la imagen `images/node22-vitest/` con el flujo del supervisor de
`java21-junit` y no el `RunnerMain` de este documento: el mismo entorno (`$SANDBOX_IN`, `$SANDBOX_REPORTS`, tool-exit-code), los mismos
relojes y el mismo mapeo de códigos de salida. Detalle en `images/node22-vitest/README.md`.

- **Raíz del código fuente.** El runner toma todos los `.js`, `.mjs` y `.cjs` que encuentra bajo la carpeta del bundle (salvo `node_modules`),
  sin exigir `src/`. No hace falta `package.json`.
- **Spec de tests.** La genera y la commitea G05 (por ejemplo `generated.test.js`), junto con un `grading.yml`, **en el mismo commit que los
  casos**. Todo archivo `*.test.js` o `*.spec.js` (también `.mjs`/`.cjs`) es parte de la suite; el spec importa de `vitest`
  (`describe`, `it`, `expect`, que también están como globales).
- **`tests_path`** apunta a la subcarpeta con el spec y el `grading.yml`. **Al runner el agente le pasa solo los `.js`, nunca el
  `grading.yml`**: Vitest no lo lee, y todo lo que entre al bundle queda legible para el código del alumno.
- **Vitest es de la imagen.** El `node_modules` del bundle se descarta y se usa el de la imagen (vitest 3.2.7, sin red); el
  `vitest.config.*` del alumno no se lee.
- **Reporte.** `junit.xml` en `$SANDBOX_REPORTS` con el formato JUnit XML de Vitest. Es otra forma que el XML de JUnit Platform de Java
  (`TEST-junit-jupiter.xml`): la imagen lo entrega crudo (D22) y **el `grader-agent` lo interpreta** (ver "Modo supervisado" abajo).
- **Qué exigir al interpretar el reporte.** Vale lo mismo que para `java21-junit`; ver la sección 5.1.

#### Modo supervisado del `grader-agent`

El manifiesto de un job lleva `runner.kind`: `"vitest"` o `"dotnet"` para una imagen que corre detrás del supervisor de la capa 1; la clave se omite para
el runner Java (`"junit"`, el valor por defecto), así que un manifiesto anterior a la clave sigue significando lo mismo. El servidor lo
deriva del perfil con el registro `TestRuntime`: un perfil con algún selector `vitest-test-file` es `vitest`, uno con selectores `dotnet-*` es `dotnet` y cualquier otro es `junit` (`GradingProfile.runnerKind()`). El snapshot congela esa familia. Los agentes anteriores que no conocen `dotnet` deben actualizarse antes de activarlo.

Para .NET, `classes` son tipos MSTest completos y `methods` nombres simples de métodos.
`DotnetBundle` conserva `src/Exercise` y superpone solamente `tests/hidden`; excluye tests visibles y referencia.
El agente envía su script por stdin y lee `results.trx` desde el mismo sobre `sandbox.layer1/v3`.
Restore y build rechazados por material del proyecto son Compilation FAILED; cero tests/reporte inválido son infraestructura.
Restore, build y tests comparten `max(1, min(timeoutSec - 5, 50))` segundos: opciones 30/60 dan 25/50.
No hay un corte independiente de 20 segundos para los tests. Los backstops de CPU y 55 segundos permanecen.
Perfil inactivo, imagen, dependencias, límites y activación: [contrato C#](../../docs/app_doc/csharp-runtime.md). Los pasos para sumar un lenguaje: `docs/app_doc/agregar-un-lenguaje.md`.

- **Selectores.** En un perfil Vitest, `select.classes` son **archivos de test** (`generated.test.js`, el `class_name` del reporte) y
  `select.methods` son rutas `describe > it` (el `method_name`). El manifiesto los lleva en las mismas claves `classes` y `methods`. Los
  valida `GradingSelect.isValidVitestTestFile` / `isValidVitestTestName` según el perfil del `grading.yml`; el formato Java no cambia.
- **Qué hace el agente.** Baja los dos tarballs, arma el bundle (`VitestBundle`), lo manda por stdin con el protocolo del supervisor
  (nonce, longitud del guion, `runner.sh` y el tar; `SupervisedStdin`), espera, lee el sobre `sandbox.layer1/v3` entre las líneas del nonce
  (`SupervisedReport`) y arma el mismo `AgentResult` que con el runner Java (`VitestNormalizer`, `VitestResults`). El guion
  `runner.sh` no está en la imagen: viaja con el agente (`grader-agent/src/main/resources/supervised/node22-vitest/runner.sh`, copia de
  `images/node22-vitest/runner.sh`; una prueba falla si difieren).
- **El bundle.** Los `.js`, `.mjs` y `.cjs` del tarball del alumno, sin `node_modules`, sin directorios con punto y **sin sus propios
  archivos `*.test.js` / `*.spec.js`** (la suite es la oculta), más los `.js` de `tests_path` encima (un test oculto reemplaza al archivo
  del alumno con la misma ruta). Respeta los topes del supervisor: 500 entradas, 256 bytes de ruta, 10 niveles y 2 MiB de tar. Un proyecto
  que no entra se rechaza (`source_archive_rejected`), no se recorta.
- **Qué pasa y qué no pasa.** Solo se copian `.js`, `.mjs` y `.cjs`, tanto del alumno como de los tests: un `.json` de datos, un
  `package.json`, un `.ts`, un `.md` o un `*.js.map` se **descartan en silencio** y el test que los importe falla en ejecución
  (`Cannot find module`). Los datos de un test van en un `.js` (`module.exports = [...]`). No hay `npm install`: las únicas
  dependencias son las de la imagen (vitest 3.2.7).
- **Dónde caen los tests.** Los archivos de `tests_path` se **aplanan a la raíz del bundle**, con la ruta relativa a `tests_path`, y
  **pisan** cualquier archivo del alumno con la misma ruta. Los `classes` del `grading.yml` son esas rutas. Ejemplo, con
  `tests_path: template/tests/generated`:

```text
repo del alumno (tarball)                 repo de tests (tarball)                       bundle que ve Vitest (/work/bundle)
  src/sum.js                                template/tests/generated/generated.test.js     src/sum.js
  src/format.js                             template/tests/generated/tests/other.spec.js   src/format.js
  README.md            (se descarta)        template/tests/generated/grading.yml           generated.test.js     (de los tests)
  package.json         (se descarta)        template/tests/generated/data.json (descarta)  tests/other.spec.js   (de los tests)
  node_modules/**      (se descarta)
  sum.test.js          (se descarta: la suite es solo la oculta)
```

  Un test importa el código del alumno con rutas relativas a la raíz del bundle: `require('./src/sum.js')` desde
  `generated.test.js`, y `import { sum } from '../src/sum.js'` desde `tests/other.spec.js`. `classname` y `name` del reporte son
  `generated.test.js` y `math > adds`, así que el `grading.yml` selecciona `classes: [generated.test.js]` y
  `methods: ["math > adds"]`. Un test oculto con el mismo nombre que un archivo del alumno (`src/sum.js`) lo reemplaza.
- **`timeout_seconds` por suite se ignora.** El manifiesto lo trae en cada suite (la api lo deriva del `limits.timeoutSec` del
  `grading.yml`, o del default del perfil; el `grading.yml` no tiene un campo por suite que rechazar) y el agente lo valida pero
  **no lo usa**: los relojes de una corrida Vitest son los de `runner.sh` (10 s de CPU, 30 s de pared; el supervisor corta a los 55 s).
  `limits.timeoutSec` solo fija cuánto espera el agente antes de matar el contenedor (`timeoutSec` + 30 s); `limits.memoryMb` sí cuenta
  (memoria del contenedor y `SANDBOX_MEM_MB`, el heap de Node es el 75 %).
- **Un perfil es de una sola familia.** Todos los selectores de un perfil son `java-*`, todos `vitest-*` o todos `dotnet-*`:
  `GradingProfile` rechaza uno mixto, que de lo contrario se ejecutaría con un runtime cuyos selectores de la otra familia nunca coinciden.
- **Un test que no se puede importar** (un `import` de un módulo que no existe, por ejemplo) lo reporta Vitest como **un único test
  fallido cuyo `name` es el archivo** (`generated.test.js`): una suite que selecciona el archivo entero lo cuenta como un fallo, y una
  que selecciona tests por nombre no encuentra ninguno y queda en `ERROR`.
- **Del sobre al resultado.**

| `result` del sobre | Resultado que publica el agente |
|---|---|
| `FINISHED` con reporte con tests | `COMPLETED`: cada suite toma sus tests del reporte (archivo + nombre si los hay) |
| `FINISHED`, `toolExitCode` 1, **sin** reporte y con una línea `SyntaxError: ...` en el stderr | `COMPLETED` con `compilation: FAILED` (el chequeo de sintaxis de la fase 1 falló): es una nota, no una falla nuestra |
| `FINISHED` sin reporte y sin esa línea (cualquier código), o con reporte sin ningún test | `INFRA_ERROR` `results_missing` (5.1: un código 0 no prueba que los tests hayan corrido) |
| `FINISHED` con un reporte que no es XML | `INFRA_ERROR` `results_invalid` |
| `WALL_LIMIT`, `CPU_LIMIT` | `COMPLETED`, todas las suites `TIMEOUT` |
| `OUT_OF_MEMORY` | `COMPLETED`, todas las suites `OOM` |
| `LAYER1_TIMEOUT`, `COMPILE_TIMEOUT` | `INFRA_ERROR` `wall_clock_exceeded` |
| `KILLED`, `LAYER2_ERROR`, `INVALID_BUNDLE`, desconocido o sin sobre | `INFRA_ERROR` `runner_failed` |

  Por qué un `toolExitCode` 1 sin reporte solo es nota con la línea `SyntaxError:`: Vitest crea `junit.xml` apenas arranca (también cuando
  no encuentra tests, con 0 `testcase`), así que **no hay reporte solo si la fase 1 cortó antes de Vitest**. Eso es un error de sintaxis
  del alumno cuando `node --check` lo dice (`SyntaxError: ...` en el stderr, verificado con la imagen real), y una falla nuestra en
  cualquier otro caso (no se le pone nota 0 al alumno por una falla de la plataforma). Lo capturado de la imagen real está en
  `grader-agent/src/test/resources/vitest/`.
  Una suite sin ningún test en el reporte queda en `ERROR`. Un test que está en varias suites cuenta en cada una. Un mismo nombre repetido
  conserva el peor estado (un `skipped` no tapa un `passed`).
- **Contenedor.** `SupervisedSpec`: el aislamiento del runner Java sin binds, `--ulimit cpu=20,nofile=256,fsize=32MiB`, el entrypoint de la
  imagen y la memoria del perfil en `SANDBOX_MEM_MB`.
- **Falta (lado Sandbox, no entra en este cambio):** publicar la imagen y fijar su digest, cargar la fila `node22-vitest` en
  `grading_profile` con sus límites y `card_types` Vitest, y la corrida real con Docker (los tests de este cambio simulan el demonio).

## 5. Códigos de salida

| Código | Significa | `results.json` |
|---|---|---|
| 0 | El runner terminó su trabajo. Incluye compilación fallida, proyecto del alumno excedido de tamaño (más de 10.000 archivos, 16 MiB, 1.000 directorios o 20 niveles) y suites en `ERROR`, `TIMEOUT` u `OOM`: son veredictos, no fallas del runner. | Escrito |
| 1 | Falla del runner o de la infraestructura: tar inseguro, falla del compilador, `--expect-*` no cumplido, error de E/S. Una línea con la causa en la salida de error, nunca el contenido de los tests ocultos. | **No existe** |
| 2 | Uso incorrecto, ruta de `--output` con enlace simbólico o `suites.json` inválido. | **No existe** |

Cualquier código de salida distinto de 0, 1 y 2 (por ejemplo, el código 3 emitido por la JVM al abortar por `-XX:+ExitOnOutOfMemoryError` si la JVM del runner se queda sin memoria) debe ser tratado por el agente como una falla de infraestructura (`INFRA_ERROR`) equivalente al código 1.

Precedencia con `OOMKilled`: el agente consulta el flag `OOMKilled` del contenedor solo si el código de salida es distinto de 0. Con código 0 el runner sobrevivió al OOM de una suite (queda `OOM` en su entrada) y su `results.json` se usa; el flag no convierte toda la corrida en OOM. Verificado con Docker (cgroup v2): un hijo muerto por el OOM killer con el proceso principal saliendo con 0 deja `State.ExitCode=0` y `State.OOMKilled=true`.

El agente debe tratar la ausencia de `results.json` con código 1, 2 o cualquier código distinto de 0 como `INFRA_ERROR`, nunca como nota cero.

**El alumno puede provocar un código 1 si logra que falle la plataforma.** Comprobado con la imagen real y los
indicadores endurecidos: llenar el tmpfs de 64 MB de `/work` **no** lo provoca (el runner termina con 0 y las suites
conservan su estado). Plantar un *directorio* llamado `results.json` dentro de `/output` (el alumno tiene el mismo
usuario y escribe ahí) sí lo provocaba: el movimiento final fallaba con "Is a directory". El runner ahora lo reemplaza
antes de escribir. Por eso no se reintenta `INFRA_ERROR` en bucle, y el reintento no lo hace el agente sino la `api`
(issue #555): ante un `INFRA_ERROR` cuya causa es `runner_unavailable`, `download_failed`, `result_not_delivered`,
`run_folder_unavailable` o `wall_clock_exceeded` (fallas del host, de la descarga, de la entrega o contención de CPU, que un segundo run puede arreglar), la `api`
vuelve a poner el job en cola **una sola vez** (`grading_job.infra_retry_count`). La segunda falla, y cualquier `INFRA_ERROR`
con otra causa (por ejemplo `runner_failed`, el código 1 de arriba), es final: la ejecución queda en `INTERNAL_ERROR`,
visible para el profesor, que puede volver a correrla con `POST /api/sandbox/admin/executions/{id}/regrade` sin
consumir un intento del alumno (`06-api.md` §2.13).

### 5.1 Qué debe exigir quien interpreta el reporte (cualquier imagen de ejecución)

Vale para `java21-junit`, para `node22-vitest` y para toda imagen que se agregue: en todas, el Sandbox entrega lo que produce el test del alumno, crudo y sin clasificarlo (D22).

- **`toolExitCode` 0 no prueba que los tests hayan corrido.** Un test del alumno puede terminar el proceso con código 0 antes de que se escriba ningún reporte: el resultado es `FINISHED`, `toolExitCode` 0 y un reporte sin contenido: en `java21-junit` el paquete de reportes llega vacío; en `node22-vitest` llega con un `junit.xml` de 0 bytes, porque Vitest lo crea al arrancar. `java21-junit` lo comprueba con el bundle `early-exit-zero` en `bundles/java21-junit/verify-hostile-bundles.sh`, y `node22-vitest` con el suyo en `bundles/node22-vitest/verify-runner-bundles.sh`.
- **Se exige un reporte no vacío con al menos un test ejecutado.** Quien interpreta el resultado (el flujo de calificación de G05 o el Motor) no puede decidir con `toolExitCode` solo: un reporte ausente, vacío o sin ningún test ejecutado no es una aprobación.
- **Un reporte forjado es posible y el Sandbox no lo detecta.** El alumno puede escribir en `$SANDBOX_REPORTS` un reporte verde y terminar con código 0; el reporte vuelve intacto. `java21-junit` lo comprueba con el bundle `forged-report` en el mismo script. Por D22 el Sandbox no clasifica ni valida el contenido del reporte.
- **La defensa real contra el reporte forjado está fuera del Sandbox:** los tests reservados y la proyección de la API de G05 (ver también el riesgo conocido de G05 al final de la sección 4.1). Una imagen nueva no puede cerrar esto por su cuenta.

## 6. `results.json` (`sandbox.runner.results/v1` y `/v2`)

Ejemplo v1 en `runner/src/test/resources/contract/results-v1.example.json` y ejemplo v2 en `runner/src/test/resources/contract/results-v2.example.json`. Claves en `snake_case`.

El runner emite la versión **v2** (`sandbox.runner.results/v2`) cuando las métricas de presión de CPU (`/sys/fs/cgroup/cpu.pressure`, cgroup v2) están disponibles. Si el archivo no existe o no se puede leer (cgroup v1 o entorno fuera de Linux), emite **v1** (`sandbox.runner.results/v1`) como fallback sin esos campos. El agente acepta ambas versiones de forma estricta.

- `schema`: `"sandbox.runner.results/v1"` o `"sandbox.runner.results/v2"`.
- `compilation.status`: `OK` o `FAILED`. Con `FAILED` no hay suites ni invocaciones. Incluye el caso en que el proyecto del alumno supera los límites de copia (10.000 archivos, 16 MiB en total, 1.000 directorios o 20 niveles de directorios).`r`n- `compilation.reason`: motivo cerrado cuando `compilation.status` es `FAILED` (issue #386): `project_too_large` (superó límites de copia o tamaño), `timed_out` (compilación cortada por timeout) o `rejected` (error de sintaxis o código rechazado). Se omite cuando `compilation.status` es `OK`.
- `suites[]`: `id`, `status` y `discovered[]` (los tests que la suite descubrió, aunque no hayan corrido).
  En esquema v2, incluye además:
  - `cpu_stall_ms`: entero no negativo con el tiempo acumulado de contención de CPU del cgroup (`some total`) durante la ejecución de la suite, en milisegundos.
  - `wall_ms`: entero positivo con el tiempo de pared transcurrido en la suite, en milisegundos.
  `status`: `COMPLETED`, `TIMEOUT`, `OOM` o `ERROR`. Una suite es `COMPLETED` solo si cada test descubierto tiene su
  resultado; `System.exit(0)` del alumno antes de terminar queda en `ERROR`. Las suites que no llegaron a correr porque
  se agotó el tope total aparecen como `TIMEOUT` sin tests descubiertos. [propuesta]
  - **Distinción de timeout (HU-12.1-T1):** si una suite vence en `TIMEOUT`, el agente evalúa la tasa de contención de CPU: si `cpu_stall_ms * 100 >= wall_ms * 30` (30% o más de stall), la falla se atribuye a contención del host y el job se publica como `INFRA_ERROR` con causa `wall_clock_exceeded` (reintentable). Con stall menor al 30% o sin métricas, la suite se califica como `TIMEOUT` (atribuible al alumno).
- Una suite es `OOM` en dos casos, y en los dos hace falta una prueba además del código de salida, porque el código del
  alumno puede producir ese mismo código:
  - **Código 3** (`-XX:+ExitOnOutOfMemoryError`) **y** la marca de OOM. La JVM hija corre, justo antes de salir, un
    comando (`-XX:OnOutOfMemoryError`) que crea un archivo vacío `<archivo del protocolo>.oom` en el directorio oculto
    `.suite-protocol-*`, el mismo que protege el protocolo de resultados. Solo ese comando la crea: el `catch` de
    `OutOfMemoryError` de `SuiteChild` no, porque el alumno puede lanzar un `OutOfMemoryError` propio. Un `System.exit(3)`
    o un `throw new OutOfMemoryError()` del alumno no la crean, así que quedan en `ERROR` (#566).
    El comando corre con `/bin/sh`, por lo que la imagen del runner lo necesita (`images/java21-runner` parte de
    `eclipse-temurin:21-jdk-jammy`, Ubuntu, que trae `/bin/sh`). Si ese `fork` fallara, un OOM real terminaría en `ERROR`
    sin marca; el runner lo deja en el log (suite con código 3 y sin marca) para distinguirlo de un `System.exit(3)`.
  - **Código 137** (SIGKILL; el runner no lo distingue de un `System.exit(137)`) **y** el contador `oom_kill` de
    `/sys/fs/cgroup/memory.events` subió durante la suite. Un SIGKILL sin ese aumento (por ejemplo, el código del alumno
    matando su propia JVM) o sin un `memory.events` legible (sin cgroup v2) queda en `ERROR` (#473).
  Límites: el contador es del cgroup entero, no de la JVM de la suite, así que un alumno que haga matar por memoria a un
  proceso propio y después mate su JVM con SIGKILL sigue obteniendo `OOM`. La marca tiene el mismo límite que el
  protocolo (D7): el alumno comparte UID, y si descubre el directorio oculto (por ejemplo, leyendo los argumentos de su
  propia JVM) puede crearla y después hacer `System.exit(3)`. Lo que cambia es que ya no alcanza un `System.exit(3)` a
  ciegas.
- Una suite en `TIMEOUT` con `discovered` vacío puede ser una que nunca corrió (se agotó el tope total) o una que murió antes
  de descubrir algo; no se pueden distinguir. Para el puntaje, el agente trata todos los tests de esa suite como no
  ejecutados; no puede calcular una proporción porque el runner no conoce el total.
- `invocations[]`: `suite`, `class_name`, `method_name`, `tags` y `status` (`PASSED`, `FAILED`, `ERROR`, `SKIPPED`). Un
  método parametrizado, repetido o dinámico aparece **una vez por invocación bajo el método que lo declara**; el agente
  decide que el método aprueba solo si todas sus invocaciones aprobaron (HU-4.4).

## 7. Límites conocidos de este contrato

- **El código del alumno y los tests comparten JVM y usuario; el resultado no resiste a un alumno decidido.** Es el límite
  conocido de este contrato y tiene una única raíz. HU-12.4-T1 cerró las vías triviales: el protocolo de resultados ya no es
  un archivo cuya ruta esté en los argumentos de la JVM, sino un pipe anónimo, y cada línea lleva un HMAC con una clave por
  corrida que el alumno no recibe (llega por stdin y se consume antes de cargar sus clases); una línea sin firma, repetida
  o fuera de orden descarta la corrida entera y la suite queda en `ERROR`, nunca en un `PASSED` forjado (el runner registra
  en el log el motivo: sin firma o ajena, firma inválida, secuencia, evento mal formado, tamaño o tope de líneas, flujo cortado, cola ajena sin terminador, lectura).
  Un flujo que es válido hasta la última línea completa y termina en medio de una línea firmada (un kill o un timeout pueden
  cortar una escritura mayor que el buffer del pipe) conserva el prefijo verificado, para que una suite en `TIMEOUT` u `OOM`
  siga informando los tests que descubrió, pero queda marcado como truncado y nunca da `COMPLETED`; conservarlo no permite
  falsificar nada, porque cada línea conservada tiene HMAC válido y la secuencia exacta, un corte solo quita líneas y el
  estado no puede ser `COMPLETED`. Una cola sin terminador que no puede ser el comienzo de la línea firmada siguiente es
  ruido en el descriptor 1 y descarta toda la corrida (`ERROR`, sin invocaciones). Siguen abiertas las
  rutas que llegan a la memoria de la propia JVM (volcado de heap, reflexión avanzada, `Unsafe`); además el alumno puede
  leer el bytecode de los tests ocultos (el classloader tiene que leer los `.class`) y que puede escribir en `/output`
  (mismo usuario). Un proceso que haga doble *fork* queda colgado del `init` del contenedor, deja de ser descendiente de la
  suite y podría reescribir `results.json` entre que el runner lo escribe y que el contenedor termina; la ventana es chica y
  la raíz es la misma. Un lanzador aparte tampoco lo cierra mientras corra con el mismo usuario. El detalle del canal y del
  riesgo residual está en `03-aislamiento.md`, sección 10. Se acepta para este sprint.
- **Efecto sobre la nota (decidido por Agustín y Martín).** Un protocolo borrado, ilegible o inconsistente deja la suite en
  `ERROR`: cero en esos tests y **sin reintento**. El runner terminó con 0, así que la causa es el código del alumno; si
  diera reintento, el alumno podría forzar reintentos y gastar minutos de CI cuando quiera. Un resultado de un test que la
  suite no descubrió también deja la suite en `ERROR`.
- **Los `.class` de los tests ocultos quedan legibles.** El runner borra los *fuentes* de los tests antes de ejecutar al
  alumno (criterio de T2), pero compila en `--work` y los `.class` tienen que estar en el classpath para correr. Un código
  de alumno que lea archivos de `--work` puede leer el bytecode de los tests ocultos. Confirmado con la imagen real: el
  caso r de `images/java21-runner/tests/run_tests.sh` lista `--work` durante la suite y encuentra los `.class` de los
  tests ocultos.
- **Ubicación del directorio del protocolo (Fix #308).** Al ser el sistema de archivos raíz de solo lectura y ser `/work`
  el único tmpfs con permisos de escritura, el directorio del protocolo de cada suite se crea dentro de `workDir` como un
  directorio oculto con permisos exclusivos de dueño (`.suite-protocol-*`, `0700` en POSIX). Un listado común no lo
  expone, pero un listado exhaustivo (como `ls -a` o `File.listFiles()`) puede descubrirlo al compartir usuario y directorio
  de trabajo, lo cual forma parte del límite aceptado de D7.
- **Sin evidencia de la corrida.** La salida estándar y de error de cada JVM de suite se descarta; más allá de
  `results.json` no queda registro de qué imprimió el código del alumno.
