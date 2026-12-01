# Aislamiento de `ms-sandbox`

> **Nota (10/10/2026, issue 205):** el `ejecutor` y el `worker` que este documento nombra como los
> que crean el contenedor y leen el sobre fueron retirados. Hoy el contenedor lo crea `grader-agent`
> (`RunnerContainer`, `RunnerSpec`) dentro de una corrida de GitHub Actions. **Este documento no se
> revisó sección por sección después del retiro:** lo que describe del ejecutor, del worker y de los
> relojes entre ellos es histórico, y no está verificado cuánto de la spec del contenedor, las
> imágenes de `images/` y el contrato del sobre sigue valiendo para el camino nuevo.
>
> Qué defiende el aislamiento del código del alumno, la especificación fija del contenedor, el
> diseño de imagen en dos capas, el catálogo de perfiles, los relojes y el contrato entre las dos
> capas de la imagen, incluido el sobre que sale por `stdout`.

## Decisiones

| # | Decisión | Por qué | Descartado |
|---|---|---|---|
| **D5** | El bundle entra al contenedor por `stdin`, como un tar, nunca por `docker cp` ni por red | Saca del camino el endpoint más peligroso de Docker | Montar una carpeta del host; `docker cp` (falla contra el rootfs de solo lectura, y aunque se permitiera, el montaje de `/work` tapa lo copiado) |
| **D8** | Distinción de timeout del alumno vs. infraestructura vía `cpu.pressure` (HU-12.1-T1) | Históricamente D8 proponía medir en CPU pura en el ejecutor retirado. En la arquitectura actual (`grader-agent` + `runner`), los relojes son de pared (`waitFor` por suite y deadline del contenedor). Para no calificar con 0 una lentitud del host, se mide el stall de CPU (`cpu.pressure` de cgroup v2): si el stall es $\ge 30\%$ del tiempo de pared, es falla de infraestructura (`INFRA_ERROR`, causa `wall_clock_exceeded`, reintentable). Con stall $< 30\%$ es timeout del alumno (`TIMEOUT` calificado). | Calificar con cero cualquier timeout de pared sin discriminar contención del host |
| **D15** | 2 CPU por contenedor en `java21-junit` | Medido de punta a punta: el mismo bundle tarda 3,3 s con 2 CPU y 8,4 s con 1 | 1 CPU |
| **D17** | **(Superada por la decisión 1 de la propuesta v3.3 / HU-8.1: el catálogo pasa a una tabla en base de datos; ver `02-arquitectura.md` §5)** Catálogo estático de tres perfiles (`java21-junit`, `java21-pmd`, `java21-checkstyle`), cargado al arranque, sin CRUD | Alcanza para el MVP y no expone administración | CRUD dinámico de perfiles |
| **D18** | Los límites viven en el perfil, nunca en el request. Presupuestos separados de compilación y de tests | T05 no puede pedir más recursos de los que el sandbox decide dar | Que el request proponga límites y el sandbox los recorte |
| **D22** | El sandbox devuelve salida cruda y no emite un resultado de negocio | Ejecutar es dominio del sandbox; interpretar el resultado académico es dominio de T05 | Que el sandbox parsee el reporte de la herramienta y decida si el alumno aprobó |
| **D28** | No se suma un proxy del motor de contenedores con lista blanca de operaciones entre el ejecutor y el daemon (T-06-13, §10) | El ejecutor ya es esa lista blanca —ocho llamadas escritas en su código—, y frenar un `create` malicioso exigiría validar su cuerpo, que es reimplementar P1 afuera | Un proxy con lista blanca por operación entre el ejecutor y el daemon |
| **A1** *(cerrada)* | El `ulimit cpu` del contenedor es un freno anti-descontrol por proceso, no un presupuesto agregado | `RLIMIT_CPU` se hereda a los hijos pero el contador no: cada programa nuevo arranca en cero. El techo agregado real son los relojes de pared del contenedor y la discriminación por presión de CPU (HU-12.1-T1) | Tratar el `ulimit cpu` como el presupuesto del alumno |

## 1. Qué protege

El código del alumno no puede llegar a la red, al host ni a otros servicios de la plataforma
(HU-06). Esta es la defensa central del diseño, y no una buena práctica genérica: en una
arquitectura con service discovery, cualquier proceso con red puede resolver otro servicio por
nombre y explotar sus endpoints, con lo que un contenedor comprometido podría, por ejemplo,
acreditarse monedas o experiencia sin haber resuelto nada. La mayoría de los escapes reales de un
entorno de este tipo necesitan un canal de red o un servicio del host al que llegar; sin ese canal,
el peor código imaginable no alcanza a nadie.

Una lista corta de lo que el aislamiento tiene que contener, con el motivo de cada una:

| Amenaza | Por qué importa |
|---|---|
| Que el código del alumno abra una conexión saliente | Es el canal por el que un contenedor comprometido alcanzaría a otro servicio de la plataforma |
| Que el código del alumno lea o modifique archivos fuera de su propio directorio de trabajo | Protege tanto al host como al reporte que la ejecución tiene que devolver intacto |
| Que un proceso del alumno sobreviva a la ejecución y siga corriendo después | Un proceso vivo después de que terminó la herramienta puede reescribir el buzón de reportes |
| Que la entrega, como archivo, contenga una entrada capaz de escribir fuera del árbol donde se extrae | Un tar es entrada hostil: una ruta absoluta, un `..` o un enlace pueden convertir la extracción en una escritura arbitraria |
| Que el código del alumno consuma memoria o procesos sin límite | Una entrega puede afectar a las demás ejecuciones del mismo host si comparte el límite de recursos |

El riesgo de un exploit de kernel —dos contenedores comparten el mismo kernel del host— existe en
cualquier diseño basado en contenedores y se acepta como residual (§10); lo que el aislamiento de
red cierra es el vector que más importa para esta plataforma: que el código no confiable alcance a
otro servicio.

## 2. La spec del contenedor, en síntesis

Cada ejecución corre en un contenedor con esta especificación fija:

| Campo | Por qué |
|---|---|
| Sin interfaz de red | La defensa central: sin red no hay exfiltración ni alcance a otro servicio de la plataforma |
| Rootfs de solo lectura | Que un path traversal exitoso en el tar igual falle al escribir |
| Todas las capabilities de Linux quitadas | El proceso no puede hacer ninguna operación privilegiada |
| `no-new-privileges` | Cierra la vía de recuperar privilegios vía un binario `setuid` |
| Usuario no root | El proceso no corre con el usuario privilegiado del contenedor |
| `tmpfs` en `/work` | Único punto escribible; vive en memoria y muere con el contenedor |
| Límite de PIDs | Frena una bomba de procesos (`fork`, o `Runtime.exec` en Java) |
| Memoria, CPU y `ulimit cpu` del perfil | Vienen del perfil elegido, nunca del request (§4) |

Ningún byte de esta especificación viene de quien llama (I2): el request solo elige un perfil de un
catálogo cerrado (§4), y un perfil únicamente puede mover memoria, CPU, el `ulimit cpu` y la imagen.
El JSON completo que arma el ejecutor, campo por campo y con el detalle de por qué cada uno está ahí,
vive en [`04-ejecutor.md`](./04-ejecutor.md) (spec del contenedor); esta sección no lo duplica.

Tres consecuencias de esta lista, que conviene dejar explícitas:

- **La diferencia entre un menú y un formulario.** T05 no puede pedir 8 GiB de memoria ni un tiempo
  de ejecución mayor al de su perfil: elige `java21-junit`, `java21-pmd` o `java21-checkstyle`, y qué
  significa cada uno lo decide un archivo versionado en el repositorio del sandbox, revisado como se
  revisa cualquier otro cambio de código.
- **El `tmpfs` de `/work` no es gratis.** Tiene un tope de tamaño explícito, porque sin él una
  entrega que intenta llenar el disco terminaría llenando la memoria del host: las páginas del
  `tmpfs` se cobran al mismo cgroup de memoria que el resto del contenedor.
- **Cambiar cualquiera de estos valores implica reconstruir y redesplegar la imagen o el catálogo de
  perfiles**, nunca un parámetro del request. Es el costo que se acepta a cambio de que la spec de
  seguridad sea, de verdad, invariable.

## 3. La imagen en dos capas

Un solo contenedor, dos capas de software adentro.

**Supervisor — aislamiento, idéntico para cualquier perfil.** Es nuestro entrypoint. En orden:

1. Lee del `stdin` del contenedor el nonce, el guion del runner y el tar del bundle, en ese orden
   y sin separadores (D5).
2. Valida el tar antes de extraerlo: solo acepta un tar sin comprimir (`04-ejecutor.md`) de
   archivos regulares y directorios; rechaza symlinks, hard links, FIFOs, dispositivos, sockets,
   entradas dispersas (sparse), entradas repetidas, modos setuid/setgid, rutas absolutas, rutas con
   `..` y nombres con caracteres de control; aplica topes de **500 entradas, 256 caracteres de
   ruta y 10 niveles de profundidad** (HU-06). Los nombres los lista el mismo `tar` de GNU que
   después extrae; el escaneo de typeflags es propio y deliberadamente más estricto que `tar`, así
   que si algo discrepa, el bundle se rechaza. Si algo de esto falla, el bundle se rechaza con `INVALID_BUNDLE` (código de salida 22) antes de invocar
   el runner. Esta validación vive **solo en el supervisor**: el worker no la duplica (decisión del
   equipo, que cierra A10).
3. Corre el runner con un entorno limpio, parado en el directorio donde extrajo el tar.
4. Al terminar el runner, barre los procesos que quedaron vivos y los cuenta. No es una defensa
   preventiva: un proceso que reescribe el buzón de reportes en bucle gana igual aunque después se
   lo mate, porque la escritura ya ocurrió. Lo que sí se puede es detectar que la reescritura pudo
   haber pasado, contando cuántos procesos sobrevivieron.
5. Empaqueta el buzón de reportes sin leer su contenido.
6. Emite el sobre entre los marcadores del nonce (§6) y termina.

> **Estado actual.** Lo descrito en esta sección y en §7 (acumuladores de salida, `PID 1` no volcable,
> validación del tar) está implementado en las tres imágenes (`java21-junit`, `java21-pmd` y
> `java21-checkstyle`), que comparten un único `images/common/supervisor.sh` (T-08-11).

> **`java21-pmd` ya no sigue este contrato (HU-12.3-T1).** La imagen se rehízo: no usa el supervisor, ni
> `runner.sh` por `stdin`, ni sobre, ni archivo de reglas dentro del bundle. `grader-agent` la corre
> directamente (`AnalysisSpec`, mismo `hostConfig` que `RunnerSpec`, más `ulimit cpu=20:20`), con
> argumentos `--student`, `--output`, `--max-methods` y `--max-class-lines`, y lee
> `analysis-summary.json` y `pmd-report.xml`. Las reglas son fijas y viven en la imagen; los dos límites
> salen solo del pedido (D61). Un fallo de la herramienta es un error técnico, nunca una nota (D63).
> El contrato vigente está en [`images/java21-pmd/README.md`](../../images/java21-pmd/README.md) y las
> decisiones en [`README.md`](./README.md) (D60 a D64). Lo que esta sección dice del supervisor, del
> `runner.sh` y del sobre sigue valiendo, como histórico, para `java21-junit` y `java21-checkstyle`.

**Runner — la herramienta del perfil, la escribimos nosotros.** No es código de un tercero: cada uno
de los tres perfiles del catálogo (§4) trae su propio guion de runner, versionado junto con la
imagen. Para `java21-junit` compila y corre los tests con JUnit, con ArchUnit disponible en el
classpath de tests. Para `java21-pmd` y `java21-checkstyle` corre la herramienta de análisis
estático con las reglas o la configuración que trae el bundle; estos dos perfiles no ejecutan código
del alumno, pero corren bajo el mismo aislamiento que los demás porque el archivo de reglas y el de
configuración son entrada del bundle, y ambas herramientas la parsean sin haberla escrito nosotros.
No ejecutar código del alumno reduce la superficie de ataque, pero no la elimina: un archivo de
reglas o de configuración sigue siendo texto que llega de afuera, y eso alcanza para justificar el
mismo nivel de aislamiento que el perfil que sí corre código.

**Dónde vive cada runner (T-08-01).** La fuente canónica es `images/<perfil>/runner.sh`, al lado de la
imagen del perfil. El runner no se copia dentro de la imagen: el ejecutor lo lleva como la cadena
`script` del catálogo (`04-ejecutor.md` §4.4) y lo manda por `stdin` en cada ejecución. Un test del
ejecutor exige que el `script` de cada perfil sea idéntico a su `runner.sh`, así que no hay dos
fuentes de verdad que puedan separarse. Los tres runners dejan su reporte en `$SANDBOX_REPORTS`
tal como lo escribe la herramienta (`TEST-*.xml` de JUnit, `pmd-report.xml`, `checkstyle-result.xml`)
y el código de salida de la herramienta en `$SANDBOX_STATUS/tool-exit-code`, sin interpretarlo
(HU-08). Los dos perfiles estáticos comparten dos códigos propios para un bundle que no se puede
analizar: `50` si no hay exactamente un `*.xml` en la raíz (el ruleset o la configuración) y `51` si
no hay ningún `.java`. Una JVM sin memoria termina el runner con `43` (`OUT_OF_MEMORY`) en los tres
perfiles; en los dos estáticos se detecta por una marca que deja `-XX:OnOutOfMemoryError`, porque el
código de salida de Checkstyle es su cantidad de violaciones y ningún número se puede reservar. Por
la misma razón, en Checkstyle una JVM terminada por una señal no se reconoce por su código (`137` o
`152` también pueden ser violaciones) sino por cómo terminó el proceso: el runner la arranca a través
de un envoltorio mínimo en `perl` que lo registra. En los dos estáticos, SIGKILL sale como `137` (`KILLED`) y
cualquier otra señal como error del runner (`INTERNAL_ERROR`); ninguna llega como `toolExitCode` de
una ejecución `FINISHED`. SIGKILL cubre tanto el OOM killer del cgroup sobre memoria nativa como el
freno de CPU del contenedor (A1): con `--ulimit cpu=20:20` (blando = duro) el kernel manda SIGKILL y
no SIGXCPU.

Las tres imágenes se versionan y se construyen en el pipeline junto con el resto del servicio
(T-07-13); qué esquema de versión usan es un detalle de despliegue que no fija esta sección.

### Secuencia de una ejecución

De punta a punta, con el runner ocupando un único paso de toda la secuencia:

| Momento | Quién actúa | Qué pasa |
|---|---|---|
| t0 | El ejecutor, afuera del contenedor | Crea el contenedor con la spec fija del perfil elegido y lo arranca (§2) |
| t1 | supervisor | Lee la primera línea de `stdin`: el nonce. Lo guarda en una variable de shell no exportada |
| t2 | supervisor | Lee el largo declarado y esa cantidad exacta de bytes: el guion del runner |
| t3 | supervisor | Lee el resto del stream: el tar. Lo valida (tipos de entrada, rutas) antes de extraerlo |
| t4 | supervisor | Extrae el bundle, prepara las carpetas del contrato (§6) y desvía la salida del runner a un acumulador por flujo (§7) |
| t5 | runner | Compila, ejecuta o analiza según el perfil, y deja lo suyo en el buzón de reportes |
| t6 | supervisor | Barre los procesos que quedaron vivos y los cuenta |
| t7 | supervisor | Empaqueta el buzón de reportes y espera, con plazo, a que los acumuladores terminen (§7); si una salida superó el tope, lo informa |
| t8 | supervisor | Emite el sobre entre los marcadores del nonce y termina; el contenedor muere |

El punto que sostiene toda la defensa contra la falsificación del sobre es t4: antes de invocar a la
runner, la salida real del contenedor deja de estar conectada a su proceso. Todo lo que el runner y
el código del alumno impriman pasa por un acumulador que retiene los primeros 65.536 + 1 bytes de
cada flujo y descarta el resto; lo que retuvo cae en un archivo que el supervisor lee recién en t7. El
único que escribe en la salida real del contenedor es el supervisor, en t8.

## 4. Catálogo de perfiles

El catálogo tiene exactamente tres perfiles, cargados al arrancar, sin alta ni baja en caliente
(D17, **superada por HU-8.1**: el catálogo pasa a ser una tabla en base de datos, ver `02-arquitectura.md` §5;
esta sección describe el diseño original):

| `profileId` | Ejecuta código del alumno | Roles del bundle |
|---|---|---|
| `java21-junit` | Sí | `solution` (`.java`) y `test` (`.java`) |
| `java21-pmd` | No | Histórico: `solution` (`.java`) y `config` (`.xml`). Hoy solo fuentes `.java`; las reglas son fijas en la imagen (D60) |
| `java21-checkstyle` | No | `solution` (`.java`) y `config` (`.xml`, configuración de Checkstyle) |

El formato exacto del archivo de catálogo y el mecanismo de búsqueda por `profileId` están
especificados en [`04-ejecutor.md`](./04-ejecutor.md) (catálogo de perfiles); acá solo se listan los
límites por perfil:

| Perfil | Memoria | CPU | Timeouts |
|---|---|---|---|
| `java21-junit` | 512 MB | 2 (D15) | Compilación: 20 s de pared. Tests: 10 s de CPU (suave, 15 s duro). Respaldo de pared de tests: 30 s |
| `java21-pmd` | 512 MB | 1 | 20 s de CPU (freno por fase, A1) y 20 s de pared dentro de la imagen (D64) |
| `java21-checkstyle` | 512 MB | 1 | 20 s de CPU (freno por fase, A1) |

**Dimensionamiento de los perfiles estáticos (A2 — cerrada).** Los límites de `java21-pmd` y
`java21-checkstyle` se fijaron por medición con las versiones exactas de las imágenes (PMD 7.10.0 y
Checkstyle 14.1.0, medidas con los binarios reales de cada herramienta) y el
ruleset/config real del repositorio. Medido sobre código del proyecto: un bundle típico (14 archivos, 19 KB) y uno grande
(68 archivos, 117 KB) completan el análisis con 64 MB de heap, en 2,1–7,4 s de CPU. El peor caso
**verificado** —un archivo único de 854 KB / 18.363 líneas, medido en el sandbox por fuera de la
API; con el tope de admisión actual (64 KiB por archivo y 1 MiB por bundle, T-05-22) ya no
puede entrar en una entrega— es:
**PMD revienta con heap de 96, 128 y 192 MB (OOM en `SaxonXPathRuleQuery`), y completa recién con
384 MB de heap; Checkstyle completa con 384 MB y revienta con 128 MB.** Ese heap de 384 MB se
alcanza con `-XX:MaxRAMPercentage=75.0` (mismo patrón que `java21-junit`) sobre un contenedor de
512 MB, y **los tres runners pasan ese flag** (T-08-01): sin él, la JVM toma el 25% por defecto
(128 MB de heap), justo el valor con el que la medición revienta. Las pruebas de cada perfil estático
(`images/java21-pmd/tests/pmd.sh`, `images/java21-checkstyle/tests/checkstyle.sh`) verifican que el
heap resultante sobre 512 MB sea de 384 MB. 512 MB no es holgura: es el
mínimo que cubre el peor caso verificado; 256 MB (192 MB de heap) negaría análisis legítimos con un
`MEMORY_LIMIT` falso que penaliza al alumno sin culpa.

La CPU se fija en 1 porque ambas herramientas son de ejecución single-thread dominante en este uso
(Checkstyle corre su `TreeWalker` en un hilo; PMD 7 solo paraleliza con opción explícita), y las
series medidas tardan 2,1–7,4 s de CPU en los bundles típicos y grandes; 1 CPU minimiza la
contención en el pool sin penalizar la latencia del análisis. El `cpuS` de 20 es un freno por fase
(A1), no un presupuesto: cumple R4.1 con holgura (20 s << 70 s de `EXECUTION_TIMEOUT_MS`) y corta un
análisis colgado a los 20 s de CPU, sin que el reloj de pared del ejecutor llegue a dispararse antes.
Se mantiene en 20 y **no se sube**: el único caso medido que lo excede —el bundle verificado de
854 KB / 18 K líneas— alcanza 26 s de CPU en PMD y termina en `INTERNAL_ERROR` por freno (el
comportamiento de diseño anti-descontrol, A1), y el techo duro de plataforma es `MAX_CPU_S = 30`
(`04-ejecutor.md` §4.3), así que subirlo dejaría casi sin margen. El peor caso ya no es alcanzable
desde la API: el tope de admisión de T-05-22 (#80) —64 KiB por archivo y 1 MiB por bundle, rechazo
`413 BUNDLE_TOO_LARGE` sin leer el cuerpo— lo deja fuera, así que la regla de admisión por tamaño
que este párrafo dejaba como issue aparte ya existe y el caso verificado queda fuera del alcance de
una entrega real.

El catálogo falla al arrancar el proceso, nunca en una ejecución individual, si cualquiera de los
tres perfiles tiene memoria, CPU o versión ausente, en cero, negativa o por encima del techo de
plataforma (HU-07 CA5). Un perfil mal cargado que aceptara memoria en cero, por ejemplo, podría
significar "sin límite" para el motor de contenedores, y eso anularía el propósito completo de esta
historia sin que nadie lo note hasta que fuera tarde: por eso la validación se hace una sola vez, al
arrancar, y es ruidosa e inmediata en vez de manifestarse como una falla intermitente en producción.

Un `profileId` que no está en este catálogo se rechaza antes de tocar Docker, reutilizando el mismo
código de error estable con el que el resto del servicio señala un perfil no soportado (HU-07 CA6);
no crea ningún contenedor ni consume ningún recurso del pool.

## 5. Relojes

> **Actualización (HU-12.1-T1):** tras el retiro del ejecutor anterior, los relojes pasaron a ser de
> pared tanto a nivel suite (`SuiteRunner` usando `process.waitFor(timeoutMillis)`) como a nivel contenedor
> (`RunnerContainer.supervise` con `timeoutSec + allowance`). Medir en pared era necesario para cortar
> procesos que se cuelgan sin gastar CPU (`Thread.sleep`), pero reintroducía el riesgo de calificar con 0
> (`TIMEOUT`) un código de alumno cuando el host estaba saturado en un entorno compartido.
>
> Para resolverlo, el runner mide la **presión de CPU del cgroup v2** (`/sys/fs/cgroup/cpu.pressure`, línea
> `some ... total=<µs>`) antes y después de cada suite. Al vencer una suite:
> - Si el tiempo acumulado de contención/stall de CPU es **$\ge 30\%$ del tiempo de pared de la suite**
>   (`HOST_STALL_PERCENT = 30`), la falla se atribuye a contención del host. `ResultPipeline` en el agente
>   la mapea a `INFRA_ERROR` con causa `wall_clock_exceeded`. La API reintenta automáticamente el job una
>   vez (issue #555); si vuelve a fallar, cierra como `INTERNAL_ERROR` sin nota.
> - Si el stall es **$< 30\%$** (o si `cpu.pressure` no existe, como en entornos fuera de Linux o cgroup v1),
>   el timeout se atribuye al alumno y se mantiene como `TIMEOUT` calificado (tests faltantes cuentan como NOT_RUN).
>
> Asimismo, un vencimiento del reloj general del contenedor (`RunnerOutcome.TimedOut`) se trata como
> `INFRA_ERROR` con causa `wall_clock_exceeded`, ya que los tests tienen su propio reloj y vencer el contenedor
> indica un host, arranque o descarga anormalmente lentos (la compilación cuenta con su propio tope de 20 s en
> `JavaCompilation` que falla como `FAILED` calificado si se excede).

Los cinco relojes históricos de `java21-junit`, de adentro hacia afuera, más el reloj final del ejecutor:

| # | Reloj | Naturaleza | Valor | Dónde vive |
|---|---|---|---|---|
| 1 | Compilación | Pared | 20 s | runner |
| 2 | Tests | **CPU** | 10 s | runner — el presupuesto del alumno |
| 3 | Tests, respaldo | Pared | 30 s | runner |
| 4 | Contenedor (`ulimit cpu`) | CPU, por proceso | 20 s por proceso | Spec del contenedor — freno anti-descontrol por fase, ver A1 más abajo |
| 5 | Respaldo del supervisor | Pared | 55 s | supervisor — debe superar 20 + 30 |
| 6 | Ejecutor | Pared | 70 s | Ejecutor (`EXECUTION_TIMEOUT_MS`) — debe superar 55 |

El presupuesto del alumno se mide en tiempo de CPU y no en reloj de pared porque el tiempo de CPU no
cuenta el tiempo en que el sistema operativo le dio el procesador a otra ejecución del pool: dos
corridas idénticas del mismo bundle dan el mismo número aunque el host esté saturado. Medido: la
misma entrega, en corridas seguidas, varió entre 1,8 y 5,2 segundos por contención del host. Un
reloj de pared convertiría esa varianza en `TIMEOUT` intermitentes sobre código correcto, que es el
peor modo de falla posible porque no es reproducible y el alumno no puede distinguirlo de un error
propio. Medir en CPU elimina la causa en vez de acolcharla con margen.

La compilación no se le cobra al alumno porque su costo depende de cuántos archivos trae el
ejercicio del profesor, no de si el alumno resolvió bien el problema: dos alumnos igual de buenos
tendrían presupuestos distintos según el tamaño del ejercicio si compilar saliera de su reloj.

Cada vencimiento se mapea a un estado técnico. El mapeo completo, con todas las causas que llevan a
cada estado, está en [`05-worker.md`](./05-worker.md) §5; en resumen: el reloj 2 y el 3 llevan a
`TIMEOUT`; el reloj 1, el 4 (visto como freno, no como presupuesto), el 5 y el 6 son costo de
plataforma y llevan a `INTERNAL_ERROR` cuando son ellos los que vencen.

Hacen falta dos naturalezas de reloj, no una, porque hay dos formas distintas de no terminar nunca:
un proceso que quema procesador sin parar, y un proceso que espera sin hacer nada (por ejemplo, un
`Thread.sleep` con un valor enorme). Un reloj de CPU solo no corta al segundo, porque no consume
nada que ese reloj esté midiendo; un reloj de pared solo vuelve a exponer al primero a la varianza
por contención que el reloj 2 existe justamente para evitar. Por eso el reloj 3 (respaldo de pared de
los tests) convive con el reloj 2 (CPU de los tests): cada uno tapa la mitad del problema que el otro
no ve.

**A1 — cerrada.** `RLIMIT_CPU` (`ulimit -t`) es por proceso: el límite se hereda a los hijos, pero el
contador no, y cada programa nuevo arranca en cero. Con tres fases en `java21-junit` (dos
invocaciones de `javac` y la JVM de los tests), el consumo total de CPU puede llegar a
aproximadamente 3 veces el valor del `ulimit`. El techo agregado real no es el `ulimit`: es el reloj
de pared del ejecutor multiplicado por las CPU del perfil (70 s × 2 CPU). El `ulimit cpu` del
contenedor es entonces un freno anti-descontrol por fase, no un presupuesto; el presupuesto del
alumno es el reloj 2, aplicado por el runner solo a la fase de tests. Esto queda verificado de punta
a punta en `images/java21-runner/tests/run_tests.sh` (caso `w`): cuatro procesos consecutivos queman
CPU acumulada por encima del valor del `ulimit cpu` sin caer y al cuarto proceso lo corta el reloj de
pared (`TIMEOUT`), mientras que un único proceso que supera el `ulimit cpu` antes del reloj de pared
cae por `RLIMIT_CPU` (`ERROR`).

Vale la pena decirlo con todas las letras porque es fácil de leer al revés: que el `ulimit cpu` sea
por fase y no agregado no es una debilidad del diseño, es la razón de ser del reloj 6. Uno cubre lo
que el otro no puede cubrir, y ninguno de los dos reemplaza al otro.

## 6. Contrato supervisor ↔ runner y el sobre

### Qué encuentra el runner al arrancar

El supervisor lo invoca con un entorno limpio y estas variables exportadas:

| Variable | Para qué |
|---|---|
| `SANDBOX_IN` | Directorio donde se extrajo el bundle; el runner arranca parado ahí |
| `SANDBOX_REPORTS` | El buzón de salida: todo lo que quede ahí vuelve en el sobre |
| `SANDBOX_TMP` | Borradores; se pierde con el contenedor |
| `SANDBOX_STATUS` | Avisos opcionales del runner, incluido el archivo del código de la herramienta (ver abajo) |
| `SANDBOX_LIBS` | Herramientas de solo lectura (el jar de JUnit, PMD, Checkstyle) |
| `SANDBOX_MEM_MB` | Memoria del contenedor, para que el runner dimensione la JVM |

Ninguna de estas variables es secreta: saber dónde queda el buzón de reportes no le sirve de nada a
quien quiere hacer trampa, y por eso viajan como variables exportadas y no como el nonce, que sí
viaja fuera de cualquier canal que el alumno pueda leer.

### Dónde deja lo que produce, y cómo avisa cómo le fue

Todo lo que quede en `$SANDBOX_REPORTS` vuelve empaquetado; todo lo demás se pierde con el
contenedor. El runner escribe además el código de salida de la herramienta que corrió en un archivo
bajo `$SANDBOX_STATUS` (por ejemplo, `tool-exit-code`), que el supervisor copia al sobre como
`toolExitCode`.

`toolExitCode` es, para `java21-junit`, el código de salida de la **última** herramienta que corrió:
el de `javac` si la solución o los tests no compilaron, o el del lanzador de JUnit en caso
contrario. Con ese código, más `stderr` y los reportes (que no existen en el primer caso), T05
distingue "no compila" de "fallaron los tests". Para `java21-pmd` y `java21-checkstyle`,
`toolExitCode` es directamente el código de salida de la herramienta.

El propio proceso del runner termina con un código de un conjunto fijo, que es lo que el supervisor
traduce a `result` en el sobre: `0` significa que la herramienta corrió hasta el final, sea cual sea
su código de salida — eso ya quedó capturado en `toolExitCode`, no en el código del runner —, y hay
un puñado de códigos fijos para las condiciones que el runner detecta él mismo por sus propios
mecanismos de reloj: presupuesto de CPU de los tests agotado, respaldo de pared de los tests vencido,
la JVM sin memoria y el reloj de compilación vencido. Cualquier otro código del runner es un error
del runner. Los números concretos, consistentes con el guion de referencia de `java21-junit`
(`javac` con reloj de plataforma, `ulimit -t` para el reloj del alumno, `timeout` como respaldo de
pared, y `-XX:+ExitOnOutOfMemoryError` para que el agotamiento de memoria de la JVM termine el
proceso con un código reconocible):

| Código del runner | Condición |
|---|---|
| `0` | La herramienta corrió hasta el final |
| `42` | Venció el reloj de compilación |
| `43` | La JVM se quedó sin memoria (`ExitOnOutOfMemoryError`) |
| `44` | Se agotó el reloj de CPU de los tests |
| `45` | Venció el respaldo de pared de los tests |
| cualquier otro | Error del runner |

### El sobre: `sandbox.layer1/v3`

Un único objeto JSON en una línea, entre los marcadores del nonce, con estos campos en este orden:

```json
{"schema":"sandbox.layer1/v3","result":"FINISHED","detail":"",
 "toolExitCode":0,"survivingProcesses":0,
 "resources":{"evalMs":3810,"cpuEvalMs":5120},
 "reportsTarGzB64":"H4sI...","stdoutB64":"","stderrB64":"","truncated":false}
```

| Campo | Tipo | Significado |
|---|---|---|
| `schema` | string | Siempre `"sandbox.layer1/v3"` |
| `result` | enum, tabla abajo | Cómo terminó el proceso del runner, visto desde el supervisor |
| `detail` | string | Texto de diagnóstico del supervisor, escapado, ≤ 512 B |
| `toolExitCode` | int \| null | Código de salida de la herramienta (ver arriba). `null` si el runner no llegó a correrla |
| `survivingProcesses` | int | Procesos vivos después del runner, ya matados por el supervisor |
| `resources.evalMs` | int | Reloj de pared del runner, en milisegundos |
| `resources.cpuEvalMs` | int | CPU de usuario más sistema de los hijos del runner, en milisegundos |
| `reportsTarGzB64` | string | `$SANDBOX_REPORTS` entero, empaquetado sin mirar adentro, `tar.gz` en base64. `""` si el buzón quedó vacío |
| `stdoutB64` / `stderrB64` | string | Streams del runner, truncados adentro del contenedor a 65.536 B, en base64 |
| `truncated` | bool | `true` si alguno de los dos streams superó ese tope |

Y los valores de `result`, con el estado al que los mapea el worker:

| Qué pasó en el runner | `result` | Estado en el worker |
|---|---|---|
| La herramienta corrió hasta el final (cualquier código de salida) | `FINISHED` | `COMPLETED` |
| Presupuesto de CPU de los tests agotado | `CPU_LIMIT` | `TIMEOUT` |
| Respaldo de pared de los tests | `WALL_LIMIT` | `TIMEOUT` |
| La JVM se quedó sin memoria | `OUT_OF_MEMORY` | `MEMORY_LIMIT` |
| Venció el reloj de compilación | `COMPILE_TIMEOUT` | `INTERNAL_ERROR` |
| Tar o guion inválidos | `INVALID_BUNDLE` | `INTERNAL_ERROR` |
| Saltó el respaldo de 55 s del supervisor | `LAYER1_TIMEOUT` | `INTERNAL_ERROR` |
| SIGKILL sin respaldo | `KILLED` | `MEMORY_LIMIT` si `oomKilled`, si no `INTERNAL_ERROR` |
| el runner salió con un código inesperado | `LAYER2_ERROR` | `INTERNAL_ERROR` |

Un buzón vacío es `FINISHED` con reportes vacíos: no es un valor especial. Los procesos
sobrevivientes no cambian `result` — se matan y el conteo va a logs. Un sobreviviente abre otra
ventana para reescribir el buzón, dentro de la misma deuda de autenticidad de la salida cruda
(05-worker.md §5): el sandbox devuelve los reportes sin tocarlos (D22), y un sobreviviente puede
venir tanto del código del alumno como de los tests del bundle o del propio runner. El
worker tolera campos desconocidos del sobre y trata un `result` desconocido o ausente como
`INTERNAL_ERROR`; un cambio incompatible del sobre sube la versión del `schema`.

**El código de salida del contenedor** es una tabla operativa simple, no la fuente de verdad:

| `result` | Código de salida del contenedor |
|---|---|
| `FINISHED` | `0` |
| `COMPILE_TIMEOUT` | `42` |
| `OUT_OF_MEMORY` | `43` |
| `CPU_LIMIT` | `44` |
| `WALL_LIMIT` | `45` |
| `INVALID_BUNDLE` | `22` |
| `LAYER1_TIMEOUT` | `27` |
| `KILLED` | `31` |
| `LAYER2_ERROR` | `23` |

Los códigos evitan a propósito `137` y `1`. `137` es lo que Docker informa cuando el cgroup mata el
contenedor por memoria, y `1` es el código genérico de cualquier programa que falla, incluida la
propio supervisor. Usarlos haría ambiguo el diagnóstico.

El worker lee el sobre, nunca el código de salida del contenedor, para decidir el estado técnico: el
código de salida es diagnóstico de operación, no protocolo.

### Un ejemplo de punta a punta

Una entrega de `java21-junit` cuya solución compila pero falla dos de cinco tests. La secuencia,
siguiendo los pasos de §3:

1. El runner compila la solución y los tests, y corre el lanzador de JUnit. El lanzador termina con
   un código de salida distinto de cero, porque hubo fallas, y deja el reporte en el buzón.
2. El runner escribe ese código de salida en `$SANDBOX_STATUS/tool-exit-code` y termina su propio
   proceso con `0`: la herramienta corrió hasta el final.
3. El supervisor no ve procesos sobrevivientes, empaqueta el buzón de reportes y arma el sobre con
   `result: "FINISHED"` y `toolExitCode` igual al código que dejó el lanzador de JUnit.
4. El worker mapea `FINISHED` a `COMPLETED`. El estado técnico de la ejecución es `COMPLETED`: la
   herramienta terminó. Que dos tests hayan fallado no es un dato que el sandbox interprete.
5. T05 abre el reporte adjunto al sobre y decide, con esa información, cómo mostrarle el resultado
   al alumno.

Si en cambio la solución no hubiera compilado, la secuencia es la misma hasta el paso 1, salvo que
ahí quien deja su código de salida es `javac`, no el lanzador de JUnit, y el buzón de reportes queda
vacío porque nunca se llegó a correr nada. El estado técnico sigue siendo `COMPLETED` — la
herramienta (en este caso, `javac`) también corrió hasta el final —, y es la combinación de
`toolExitCode` distinto de cero con la ausencia de reportes lo que le permite a T05 distinguir esta
situación de la anterior.

## 7. Salida

Se capturan 65.536 bytes por flujo (`stdout` y `stderr`); cualquier descriptor de archivo heredado
por el proceso de la herramienta se cierra antes de invocarla, para que un alumno no pueda evadir ese
tope escribiendo directamente a un canal heredado (HU-08 CA2). Sin ese cierre, un descriptor abierto
heredado del proceso padre sería un canal de escritura que no pasa por el acumulador de salida con
tope, y el límite de 65.536 bytes dejaría de servir de nada frente a una entrega que lo conoce y lo
evita a propósito.

**El `PID 1` no se puede usar como canal.** El runner corre con el mismo usuario que el supervisor, y un
proceso del mismo usuario puede abrir `/proc/1/fd/1` y escribir directo en la salida real del
contenedor, salteándose el acumulador. Se midió: sin protección, 3.146.201 bytes en la salida real
con el inicio del sobre en el byte 3.145.728, fuera del primer MiB que conserva el ejecutor (R6.7),
o sea, sobre perdido. Por eso `supervisor.sh` se relanza solo con `exec` a través de `/opt/sandbox/bash-nd`,
una copia de `bash` sin permiso de lectura (modo 0111): el kernel marca no volcable a un proceso que
ejecuta un binario ilegible, y desde el runner dejan de poder abrirse `/proc/1/fd/*`, `/proc/1/mem` y
`/proc/1/environ`. El relanzamiento es necesario aunque la imagen ya declare ese entrypoint, porque el
ejecutor crea el contenedor con `Entrypoint: ["/opt/sandbox/supervisor.sh"]` (`04-ejecutor.md`), que
reemplaza el de la imagen. Se detecta con `$BASH` y no con una variable de entorno, así que nada lo
puede apagar. Si la copia falta, `supervisor.sh` termina con código 70 **sin emitir sobre**, que el worker
ve como sobre ilegible (`INTERNAL_ERROR`, `05-worker.md` §5).

**Plazos.** Después del runner, el supervisor espera a los acumuladores como máximo 5 segundos y nunca
más allá de 63 segundos desde que arrancó el runner, para que un proceso que se escapó del barrido y
sigue reteniendo una salida no atrase el sobre más allá de los 70 segundos del ejecutor. Peor caso
medido (el runner llega a su respaldo de 55 s con un proceso que se reproduce y retiene las salidas):
sobre a los 59 s, resultado `LAYER1_TIMEOUT`, código 27. Los 5 s y los 63 s se fijaron al implementar
T-08-02; los docs fijaban solo los 55 s y los 70 s.

**Topes de la validación del tar (supervisor).** Los docs piden topes de entradas, largo de nombre y
profundidad sin fijar los números; el equipo dejó estos:

| Tope | Valor | Por qué ese valor | Dónde cambiarlo |
|---|---|---|---|
| Entradas | 500 | Un bundle pesa como máximo 2 MiB (unas 4.000 cabeceras): 500 entradas cubren con holgura un proyecto real (fuentes, tests y configuración) y cortan una bomba de entradas vacías mucho antes del máximo físico | `MAX_TAR_ENTRIES` al inicio de `supervisor.sh` |
| Largo de ruta | 256 caracteres | Supera cualquier estructura de paquetes Java habitual | `MAX_PATH_LEN` |
| Profundidad | 10 niveles | Ídem | `MAX_PATH_DEPTH` |

Los tres valores están en `images/common/supervisor.sh` y sus límites exactos (256/257, 10/11,
500/501) los prueba `images/java21-junit/tests/tar-validation.sh`: si se cambian, hay que cambiar
también esa prueba.

El paquete de reportes tiene un tope de 8 MiB, y el worker lo desempaqueta con falla cerrada: tope de
cantidad de entradas, de largo de nombre y de profundidad, y solo acepta archivos regulares y
directorios (HU-08 CA3). Los directorios se aceptan porque el empaquetador del supervisor
(`tar -czf - -C "$SANDBOX_REPORTS" .`) siempre escribe una entrada `./` y una por cada subcarpeta:
no llevan datos, no se devuelven y cuentan contra el tope de entradas. Un paquete que exceda
cualquiera de esos topes, o que contenga una entrada de otro tipo, se
rechaza entero — no se procesa parcialmente ni se recorta a lo que entra en el tope. Ni el ejecutor
ni el worker interpretan el contenido de ese paquete (D22): lo entregan crudo, y es T05 quien decide
qué significa. Este desempaquetado es una operación distinta de la validación del bundle de entrada
que hace el supervisor en §3: una pasa código y tests hacia adentro del contenedor, la otra saca el
resultado hacia afuera, y las dos aplican el mismo criterio de lista blanca por un motivo idéntico —
la entrada, en los dos sentidos, no la escribimos nosotros.

## 8. Amenazas contenidas y mediciones

| Amenaza | Cómo se contiene |
|---|---|
| Intento de conexión de red | El contenedor no tiene interfaz de red |
| Bomba de procesos (fork bomb) | Límite de PIDs del contenedor |
| Llenar `/work` | El `tmpfs` tiene un tope de tamaño; sus páginas se cobran al cgroup de memoria |
| Path traversal en el tar | Rechazo de rutas absolutas y con `..` antes de extraer, más rootfs de solo lectura como respaldo |
| Symlink, hard link o FIFO en el tar | Lista blanca de tipos de entrada: solo archivos regulares y directorios |
| Falsificar los marcadores del sobre sin el nonce | El alumno no puede producir el nonce: no lo ve, viaja por una variable de shell no exportada |
| Leer el nonce desde `/proc` | La variable del nonce nunca se exporta, así que no queda en el entorno de ningún proceso hijo |
| Sombrear una clase de soporte del profesor | Orden del classpath: los `.class` del profesor van primero. Segunda barrera: rechazo por paquete reservado (`RESERVED_PACKAGE`), configurado con el paquete real `ar.edu.utn.sandbox.support` que declaró T05 (D12, cerrada) |

Mediciones que respaldan estas decisiones:

- **D15**: el mismo bundle tarda 3,3 s con 2 CPU contra 8,4 s con 1 CPU.
- **Los dos caminos de memoria agotada**: con la JVM bien configurada (`-XX:+ExitOnOutOfMemoryError`),
  quien se queda sin memoria es la JVM antes que el cgroup, y el contenedor termina con código `3` y
  `OOMKilled: false`; sin esa configuración, el cgroup mata al proceso y el contenedor termina con
  `OOMKilled: true`. El estado `MEMORY_LIMIT` tiene que contemplar los dos caminos.
- **Varianza del reloj de CPU**: la misma entrega, en corridas seguidas, varió entre 1,8 y 5,2
  segundos por contención del host — ver §5.

Sobre la última fila de la tabla: el orden del classpath (tests primero) ya cierra la mayoría de los
casos de sombreado, porque el `.class` del profesor gana la resolución. Lo que queda pendiente es la
segunda barrera —rechazar de entrada un archivo del alumno que declare el paquete reservado de los
tests— porque hoy no existe una definición de cuál es ese paquete: es información que tiene que
declarar T05, no algo que el sandbox pueda inventar.

## 9. Tropiezos específicos de Java

Desde la versión 10, la JVM respeta el límite de memoria del contenedor y toma por defecto el 25 %
como heap máximo. Con el límite de memoria de `java21-junit`, eso deja poco margen para heap,
metaspace y las pilas de los hilos, así que el perfil configura un porcentaje de heap más alto sobre
el límite del contenedor (`MaxRAMPercentage`), en vez de dejar el valor por defecto de la JVM
(T-07-10).

**Heap de la JVM de cada suite en `java21-runner` (#549).** El `memory_mb` del perfil limita el
contenedor y también fija el heap de la JVM que corre cada suite: el agente pasa
la variable de entorno `SUITE_HEAP_MB = memory_mb - 160` (mínimo 16) y el runner la aplica como `-Xmx`
(un flag habría roto las imágenes ya fijadas por digest; con la variable, una imagen anterior la ignora y
conserva sus 256 MB). Los 160 MB son la
reserva para la JVM del propio runner (acotada con `-Xmx64m` en el `ENTRYPOINT` de la imagen) y la
memoria nativa de la JVM de la suite (metaspace, código, pilas). Con 256, 512 y 1024 MB, el heap es de
96, 352 y 864 MB. Sin el flag el runner usa 256 MB, como antes. La reserva de 160 MB está medida (tabla
más abajo): el consumo fuera del heap fue de 52 a 73 MB, así que queda holgada. **Piso de `memory_mb` en `GradingProfile` (`MIN_MEMORY_MB = 256`).** Sale de la reserva (160 MB) más un
heap mínimo útil para JUnit (64 MB) = 224 MB, redondeado a 256, la opción más chica del catálogo. Con 256 MB
el heap es de 96 MB. La medición lo confirma: con 256 MB (heap de 96) una suite
que retiene 70 MB vivos pasa y una de 90 MB da `OOM` limpio, sin que el kernel mate nada. Se valida en el dominio y llega como `400` por la
`ProfileInvariantException` de siempre (campos `default_memory_mb`, `max_memory_mb`, `memory_options_mb`). No
requirió migrar los datos: el perfil sembrado (`V21`, `data.sql`) ya tiene `[256, 512, 1024]`, pero un perfil
creado por la API con menos de 256 MB antes de este cambio haría fallar `findActive()` (el adaptador construye el
dominio de todas las filas). La migración `V41` lleva a 256 `default_memory_mb` y `max_memory_mb` cuando son
menores, reemplaza por 256 las opciones menores (sin duplicados y en orden ascendente) y sube el `CHECK` de la base
a `>= 256`, para que base y dominio coincidan. Una fila con 128 MB pasa a 256 MB: sube el límite del contenedor,
nunca lo baja. El
`limits.memoryMb` de `grading.yml` sigue sin piso propio (solo el tope del perfil); el agente nunca baja el
heap de 16 MB.

**Medición de la reserva (#549, 22/10/2026).** Docker Desktop con motor Linux (cgroup v2), imagen
`java21-runner` construida desde la rama, con la spec del agente (`--read-only`, `--network none`,
`--cap-drop ALL`, `/work` tmpfs de 64 MB, `-m` igual a `--memory-swap`, `--cpus 2`, `--pids-limit 512`) y el
`ENTRYPOINT` real (`-Xmx64m`). La suite retiene N MB vivos en bloques de 1 MB. El pico es `memory.peak`
del cgroup al final de la corrida (incluye caché de archivos y el `/work` en memoria).

| Contenedor | `SUITE_HEAP_MB` | Suite | Resultado | `memory.peak` | `oom_kill` |
|---|---|---|---|---|---|
| 1024 MB | 864 | 90 MB | `PASSED` | 257 MB | 0 |
| 1024 MB | 864 | 600 MB | `PASSED` | 713 MB | 0 |
| 1024 MB | 256 (comportamiento anterior) | 600 MB | `OOM` | 325 MB | 0 |
| 1024 MB | 864 | 850 MB | `OOM` (heap lleno) | 916 MB | 0 |
| 256 MB | 96 | 50 MB | `PASSED` | 151 MB | 0 |
| 256 MB | 96 | 70 MB | `PASSED` | 150 MB | 0 |
| 256 MB | 96 | 90 MB | `OOM` | 168 MB | 0 |
| 256 MB | 96 | 600 MB | `OOM` | 169 MB | 0 |
| 256 MB | 160 | 600 MB | `OOM` | 229 MB | 0 |
| 256 MB | 256 (comportamiento anterior) | 600 MB | `OOM` | 256 MB | **1** (`OOMKilled=true`) |

Lectura: (1) el defecto del issue se reproduce: con 256 MB y heap fijo de 256 MB, el kernel mata el proceso
(`oom_kill 1`) en vez de que la JVM lance la excepción. (2) Con el heap lleno, el consumo fuera del heap es el pico
menos el heap: 916 - 864 = 52 MB con 1024 MB y 229 - 160 = 69 MB, 169 - 96 = 73 MB con 256 MB. La reserva de 160 MB
deja al menos unos 85 MB de margen. (3) Con 1024 MB, una suite de 600 MB pasa; con el heap viejo de 256 MB da `OOM`.
Con la reserva medida se podría bajar a unos 128 MB y dar más heap a 256 MB, pero se deja en 160 por margen ante
suites con más hilos, metaspace o archivos; se puede revisar con datos de producción.

## 10. Deuda conocida y riesgo residual

En `java21-junit`, el código del alumno corre en el mismo proceso y con el mismo usuario que el
runner de los tests. Eso significa que ese mismo código puede leer el código fuente de los tests
ocultos, y que un alumno adversarial con acceso a la memoria de su propia JVM puede forjar la salida
cruda. Un verificador de bytecode contra una lista blanca de APIs permitidas cerraría esta brecha, y
queda fuera de alcance del MVP por el esfuerzo que implica. Consecuencia directa: T05 no debe tratar
la salida cruda que devuelve el sandbox como una calificación auténtica todavía; es evidencia sin
verificar, y el MVP está pensado para una demo, no para calificar a un alumno que intenta activamente
hacer trampa.

### Canal de resultados del runner (HU-12.4-T1)

Antes de esta mitigación, el listener del hijo escribía los eventos en un archivo cuya ruta era el primer argumento de la
JVM del propio alumno: bastaba leer `ProcessHandle.current().info().arguments()` y agregar líneas válidas para
fabricar un `PASSED` (`ValidForgeSample`). Ahora el canal tiene tres capas:

| Capa | Qué hace | Amenaza que cubre |
|---|---|---|
| Canal sin ruta | Los eventos salen por un pipe anónimo (la salida estándar del hijo, que el runner lee mientras la suite corre). No hay archivo de resultados ni ruta en los argumentos o el entorno. `System.out` del hijo se reemplaza por un sumidero antes de cargar clases del alumno, así que un `println` honesto no ensucia el protocolo | Buscar el archivo en los argumentos, en `/proc/self/fd` o en el directorio de trabajo |
| HMAC por línea | Cada línea es `<hmac>:<secuencia>:<json>`, con HMAC-SHA256 y una clave aleatoria por corrida que genera el runner y entrega al hijo por la entrada estándar (no por argumento ni por entorno). El hijo la lee antes de cargar cualquier clase del alumno directamente del descriptor 0 (no de `System.in`, cuyo buffer interno no se puede limpiar) y el runner cierra el stdin enseguida, de modo que el alumno lee EOF de `System.in` | Escribir líneas válidas sin conocer la clave, también directo al descriptor 1 |
| Verificación estricta y resultado seguro | El runner verifica todas las líneas: HMAC, secuencia estrictamente creciente sin saltos ni repetidos, límites de tamaño y de líneas, sin líneas en blanco. **Una línea mala (sin firma, firma inválida, fuera de secuencia o evento mal formado) descarta la corrida entera**: la suite queda en `ERROR` y sin invocaciones, nunca en `PASSED` forjado. Un corte honesto al final del flujo (la última línea firmada queda a medias) conserva el prefijo verificado pero lo marca como truncado: nunca da `COMPLETED`. Una cola ajena sin terminador descarta todo. Se mantienen las validaciones previas (descubiertos, `Finished` al final, todo descubierto con resultado, código de salida 0) | Repetir, reordenar o saltear líneas auténticas; forjar un cierre normal. Cortar el final no permite aprobar: el flujo truncado nunca completa |

Si el flujo es válido hasta la última línea completa y termina en medio de **una línea firmada** (el corte honesto de un kill o
un timeout), el runner conserva el prefijo verificado y lo marca como truncado: una suite que venció por tiempo o memoria sigue
informando los tests que descubrió, pero un flujo truncado nunca produce `COMPLETED`. Conservar el prefijo no abre una vía de
falsificación: cada línea conservada lleva un HMAC válido y exactamente el número de secuencia esperado; un corte solo puede
quitar líneas, nunca agregar una; y el estado no puede ser `COMPLETED`, así que no hay crédito más allá de lo que el prefijo
firmado ya probó. Un alumno que escriba una cola con pinta de prefijo de una línea firmada solo consigue el estado
`TRUNCATED`, nunca `COMPLETED`.

Una cola sin terminador que **no** puede ser el comienzo de la próxima línea firmada (ni etiqueta hexadecimal en minúsculas, ni
el separador, ni el número de secuencia esperado) no es un corte: es salida ajena en el descriptor 1. Se trata como cualquier
otra anomalía y descarta todo (la suite queda en `ERROR` y sin invocaciones). Lo mismo vale para el ruido de la JVM o de una
biblioteca nativa en el descriptor 1: invalida la corrida. El runner registra en el log el motivo (línea sin firma o ajena,
firma inválida, secuencia, evento mal formado, tamaño, tope de líneas, flujo cortado, cola ajena sin terminador o error de
lectura), sin bytes del alumno. Solo el corte honesto de una suite que venció por tiempo o memoria se registra en nivel INFO;
el resto, incluida una cola ajena, en WARNING.

La JVM del hijo arranca además con `-XX:+DisableAttachMechanism`, para que nada pueda engancharse a ella con la API de *attach*
y leer la clave de su heap.

**Riesgo residual (no cerrado).** La clave vive en el heap de la misma JVM donde corre el código del alumno, y el alumno es el
mismo usuario del contenedor. Un alumno que llegue a ella puede firmar líneas válidas. El hijo reduce la exposición: lee la línea
hexadecimal del descriptor 0 en buffers propios (bytes y caracteres) y los pone en cero apenas decodifica (en el mejor de los casos: no se puede garantizar que no queden restos, porque la lectura nativa pasa por un buffer que no se limpia y, según la JDK, el decodificador hexadecimal puede materializar un `String`), y pone en cero el
arreglo de bytes de la clave apenas crea el escritor. Quedan copias de la clave: la del `Mac` y la del `SecretKeySpec` con que se
inicializó, mientras el escritor vive (y el *heap* puede conservar restos hasta que el GC los reutilice). No se elimina, solo
hay menos copias. Rutas conocidas:

- *Heap dump* desde dentro del proceso (`HotSpotDiagnosticMXBean.dumpHeap`, módulo `jdk.management`) y lectura del volcado.
- Reflexión avanzada sobre el listener y el escritor (`setAccessible`, o `sun.misc.Unsafe` del módulo `jdk.unsupported`),
  porque todas las clases del hijo están en el módulo sin nombre del classpath.
- Hilos o procesos que sobreviven con doble *fork* y siguen escribiendo, o `/proc/<pid>/mem` de un proceso del mismo UID
  (ptrace del mismo usuario, según la configuración del kernel del host).
- Un alumno que escriba basura en el descriptor 1 solo consigue un `ERROR` para sí mismo: el canal no tiene confidencialidad
  ni disponibilidad frente a él, solo autenticidad.

**Lo que no se implementó y por qué.** El diseño pedía encapsular la clave y el escritor en un módulo con nombre y arrancar el
hijo con `--limit-modules` sin `jdk.unsupported`, `jdk.management` ni `jdk.attach`. No se hizo: el hijo corre en el classpath
con la librería JUnit Platform del contenedor (módulo sin nombre), un módulo con nombre no lee el módulo sin nombre sin
`--add-reads` y el listener tiene que registrarse en el Launcher; además quitar esos módulos rompe bibliotecas legítimas de
tests (Mockito/ByteBuddy usan `jdk.unsupported`/attach), y el runner no conoce las dependencias del alumno. Se dejó
`-XX:+DisableAttachMechanism`, que no tiene ese costo, y las rutas de arriba quedan como riesgo aceptado. Cerrarlas de verdad
exige sacar la firma del proceso del alumno (un proceso lanzador con otro usuario o un verificador de bytecode), lo que cambia
la imagen del runner y queda fuera de este alcance.

El riesgo de kernel compartido —dos ejecuciones en contenedores distintos comparten el mismo
kernel— es residual y queda documentado, no cerrado. Es un riesgo distinto del de la falsificación
de la salida: uno vive en el motor de contenedores y afecta a cualquier perfil por igual, el otro
vive en que `java21-junit` comparte proceso y usuario entre el código evaluado y quien lo evalúa, y
solo hay una mitigación de fondo para el segundo.

Alternativas de aislamiento más fuerte, evaluadas y descartadas para el MVP:

| Alternativa | Por qué se descarta acá |
|---|---|
| gVisor | Cambio de runtime con buen costo/beneficio, pero no forma parte del alcance del MVP |
| Kata Containers / Firecracker (microVMs) | El aislamiento más fuerte disponible, pero necesitan virtualización anidada que probablemente no esté disponible en el entorno de despliegue |

Ninguna de las dos cierra, además, el problema descrito arriba: aíslan mejor el contenedor del host,
pero el código del alumno seguiría corriendo en el mismo proceso que el runner de tests dentro de
`java21-junit`. Es un aislamiento distinto del que hace falta para esa deuda en particular, y por eso
no está en el camino crítico para cerrarla.

### El proxy del motor de contenedores (D28, T-06-13)

«Proxy» nombra dos cosas distintas en estos documentos, y conviene separarlas antes de decidir
cualquiera de las dos:

| | La pregunta | Estado |
|---|---|---|
| **Proxy A** | ¿El componente que tiene el socket es un *proxy* —el worker le manda la spec del contenedor y él la reenvía filtrada— o un *ejecutor* que arma la spec él mismo y solo acepta «corré este tar»? | **Cerrada (D1).** Es un ejecutor; se descartó `tecnativa/docker-socket-proxy` |
| **Proxy B** | ¿Se suma **además** un proxy entre el ejecutor y el daemon, que solo deje pasar las operaciones de una lista blanca? | **Cerrada acá (D28): no** |

Proxy B se descarta por cuatro razones, en orden de peso:

**El ejecutor ya es una lista blanca de operaciones.** Usa exactamente ocho llamadas de la API de
Docker —`create`, `attach`, `start`, `wait`, `inspect`, `logs`, `delete` y el listado del barrido—,
escritas en su código y sin ninguna vía para invocar otra. Proxy B no crea esa lista blanca: la muda
de nuestro código a un proceso aparte. La garantía es la misma; lo que cambia es dónde vive.

**Contra el único escenario en el que serviría, no alcanza.** Proxy B aporta algo solo si alguien
compromete el ejecutor. Pero el ejecutor *legítimamente* crea contenedores, así que un filtro por
operación le seguiría permitiendo el `create`. Para frenar un `create` malicioso —privilegiado, o
con el disco del host montado— el proxy tendría que validar el **cuerpo** del pedido, que es
reimplementar afuera el invariante **P1** que el ejecutor ya garantiza adentro (`04-ejecutor.md`).
Serían dos copias de la misma garantía, con el costo de que puedan divergir.

**No es la mitigación del riesgo de kernel compartido.** Los dos temas aparecen juntos en el
enunciado de T-06-13, pero uno no resuelve el otro: el kernel compartido es que un escape del
contenedor llegue al host, y eso se mitiga con gVisor o microVMs —evaluados y descartados en la
tabla de arriba—. Proxy B limita lo que el ejecutor le puede pedir al daemon, no lo que un
contenedor fugado puede hacerle al host.

**Costo de defensa.** Un contenedor más, una dependencia más y una pieza que nadie del equipo podría
explicar oralmente. Para 120 usuarios sobre un solo nodo no se paga.

**Lo que queda aceptado y declarado:** el ejecutor es el proceso con el socket del daemon, y
comprometerlo equivale a comprometer el host; eso no lo cierra ningún diseño de sidecar
(`07-patrones.md`). Lo que sí está acotado es quién puede llegar a él: el contenedor del alumno no
lo alcanza —sin red y sin el socket montado— y el worker sí, pero solo puede pedirle «corré este
tar», nunca una spec distinta.

**Cuándo se reabre D28.** Si P1 dejara de valer, es decir si el ejecutor pasara a aceptar del
request algún campo que llegue a la spec del contenedor; si apareciera una vulnerabilidad del Engine
que una lista blanca por operación frene y P1 no; o si el sandbox dejara de ser un MVP de
demostración y pasara a calificar con alumnos intentando activamente hacer trampa.

## Abierto

| # | Pregunta | Quién la cierra |
|---|---|---|
| **D21** | Catálogo de imágenes base: quién las nombra, las versiona y aprueba una nueva | Nosotros |

Solo D21 queda abierta en esta tabla, y no necesita rehacer código escrito para cerrarse: se resuelve
decidiendo. A2 (memoria, CPU y timeouts de `java21-pmd` y `java21-checkstyle`) se cerró por medición
más arriba (§4), igual que A10 (dónde vive la validación estructural del bundle), que vive solo en el
supervisor (§3), y D12 (paquete reservado de los tests del profesor): T05 declaró
`ar.edu.utn.sandbox.support`, ya configurado en `sandbox.security.reserved-package`.
