# C# de consola/biblioteca: Sandbox .NET 10 + MSTest

Esta entrega implementa el perfil de ejecución `dotnet10-mstest`. No publica una
imagen en GHCR ni registra/activa el perfil en un entorno remoto. Practical debe
mantener C# apagado hasta completar publicación e integración en producción.

## Componentes y contrato

- Imagen: `images/dotnet10-mstest/Dockerfile`, SDK 10.0.401 y target net10.0.
  Base oficial fijada por digest; se comprueba la versión durante build.
- Tests: Microsoft.NET.Test.Sdk 18.0.1, MSTest.TestAdapter y TestFramework 4.0.2.
  Cache NuGet precargada desde proyectos y lockfiles revisados; sin restore de red
  durante la ejecución. No se agregan dependencias Java al backend.
- API: formatos `dotnet-type-name` y `dotnet-method-name`, familia DOTNET,
  manifest `runner.kind: dotnet`. Los nombres públicos nuevos son snake_case.
  Se conservan `select.classes`/`select.methods`, suites y resultados existentes.
- Persistencia: el ToolSnapshot congela DOTNET, imagen, límites y tool version.
  Un job congelado no vuelve a elegir runtime leyendo el catálogo actual.
- Agente: `DotnetBundle`, `DotnetResults` y `TrxNormalizer`. Se utiliza el supervisor layer1/v3 existente, no otro executor.
- El runner confiable viaja desde los recursos del agente en stdin. El nonce de
  framing no llega al entorno del código del alumno.

Los nombres admitidos en esta primera entrega son tipos simples calificados por
namespace, por ejemplo `Exercise.Hidden.AdditionTests`, y métodos identificadores
simples, por ejemplo `AddsNegativeOperands`. No incluye clases genéricas, ASP.NET,
databases, composición de proyectos, otro framework de tests ni layout libre.
Una suite puede seleccionar una clase completa o métodos de esa clase. El perfil
no puede mezclar formatos dotnet con Java/Vitest.

## Layout y selección de archivos

El bundle del alumno solo conserva .cs, .resx y .txt dentro de `src/Exercise/`.
Se excluyen bin, obj y TestResults. No se ejecuta su .csproj ni se incorporan sus
locks, JSON, props o targets. La imagen provee Exercise.csproj, packages.lock.json,
global.json y NuGet.Config confiables; el runner sobrescribe proyecto y lock incluso
si recibe un bundle antiguo. Usa net10.0: biblioteca por defecto y consola cuando
existe `src/Exercise/Program.cs`. No admite paquetes ni MSBuild personalizados.
Los proyectos privados son material docente autorizado y solo se ejecutan aislados.

El repositorio docente tiene este wrapper, con `tests_path: tests`:

```text
tests/grading.yml
tests/hidden/HiddenTests.csproj
tests/hidden/packages.lock.json
tests/hidden/AdditionTests.cs
tests/reference/Solution.cs
```

TestsArchive toma únicamente `hidden/` con extensiones permitidas. DotnetBundle
restaura el prefijo `tests/`, de modo que el ProjectReference
`../../src/Exercise/Exercise.csproj` conserve su significado. Los tests del alumno,
tests visibles, grading.yml y tests/reference no se incorporan a la ejecución.
El proyecto privado reemplaza la suite pública: nunca se corre lo que el alumno
declara como sus propios tests.

Se mantienen los caps del supervisor: 500 entradas, 256 bytes por nombre,
profundidad 10 y tar final 2 MiB. Los lectores rechazan traversal, entradas repetidas,
links/archivos especiales seleccionados, truncamiento y proyectos/locks faltantes.
No se corta silenciosamente un proyecto para que quepa. Estos límites acotan el
primer caso de uso; un proyecto mayor necesita otro diseño, no desactivar checks.

El fixture completo y compilable está en `test-fixtures/csharp`. Su starter resta
en vez de sumar deliberadamente; `tests/reference/Solution.cs` es la respuesta
correcta privada. Nunca publicar esa carpeta tests como workspace del alumno.

## Restore, build y resultados

El runner restaura `tests/hidden/HiddenTests.csproj` en modo locked usando la
configuración de imagen sin fuentes remotas, cache `/libs/nuget` de solo lectura,
HOME/cache mutable en scratch, telemetría deshabilitada y locale en-US. Se desactiva
el acceso de auditoría NuGet a la red durante este restore offline; actualizar y
revisar dependencias sigue siendo responsabilidad del build/publicación de imagen.

Luego compila sin restore, con build servers/shared compilation deshabilitados,
y ejecuta `dotnet test --no-build --no-restore --logger trx;LogFileName=results.trx`.
La configuración exacta está en `grader-agent/src/main/resources/supervised/dotnet10-mstest/runner.sh`.
Referencias oficiales: [dotnet test/VSTest](https://learn.microsoft.com/en-us/dotnet/core/tools/dotnet-test-vstest)
y [restore locked](https://learn.microsoft.com/en-us/nuget/consume-packages/package-references-in-project-files#locking-dependencies).

El supervisor transporta `results.trx` sin cambiar su envelope. El agente lee TRX
con DTD/entidades externas y XInclude deshabilitados, exige definiciones, IDs y
conteos coherentes, total positivo y selecciones completas. El reporte debe caber
en el límite existente de 8 MiB. No se publican mensajes ni stack traces de TRX
como campos del resultado académico. Filas repetidas de un método conservan el
peor estado; skipped no se convierte en passed.

| Caso | Respuesta del agente |
| --- | --- |
| Correcta / assertion fallida | Resultado normalizado COMPLETED, PASSED/FAILED por test |
| Todos ignorados | Tests SKIPPED, nunca transformados en PASSED |
| Error de compilación de las fuentes (build exit 1) | Compilation FAILED, sin tests inventados |
| Restore del proyecto confiable/privado fallido | INFRA_ERROR, sin scoring |
| Cero tests / TRX ausente o inválido | INFRA_ERROR, sin scoring |
| Timeout de tests | Suites TIMEOUT; no aprobación |
| OOM | Semántica OOM del supervisor/container existente |
| Timeout de preparación o fallo del supervisor | INFRA_ERROR |

La API aplica sus reglas existentes de suites, puntos, visibilidad e idempotencia
al resultado normalizado. No se agrega un protocolo especial para regrade:
Practical debe enviar el SHA de la copia y las referencias de tests que correspondan.

## Aislamiento y relojes

Se mantiene usuario 1000:1000 (reutilizando UID y GID si la base los trae), red none,
rootfs read-only, cap-drop ALL, no-new-privileges, límites de memoria/procesos/CPU,
scratch `/work` noexec/nosuid/nodev de 64 MiB y los caps de salida del supervisor.
La imagen enlaza `/tmp` a `/work/tmp`: .NET usa temporales y mutex con rutas /tmp
fijas además de TMPDIR. No se abre otro mount escribible ni el filesystem raíz.

El límite de archivo de .NET es 64 MiB, explícito por kind. La comparación real
con todos los demás límites idénticos reproduce Out of memory de Roslyn con 32
MiB y compila con 64 MiB. Java/Vitest conservan sus 32 MiB; nofile sigue en 256,
memoria por defecto en 512 MiB (opciones 512/1024) y el scratch agregado en 64 MiB. Los presupuestos de heap y
descriptores mayores probados durante diagnóstico no forman parte de la entrega.
No se incluye strace ni instrumentación temporal en la imagen/runner entregados.

Restore, build y tests comparten un deadline monotónico de `max(1, min(timeoutSec - 5, 50))`
segundos, suministrado por SupervisedSpec como SANDBOX_DOTNET_SECONDS. Las opciones 30/60
permiten 25/50 segundos para todas las fases; cada fase recibe el tiempo restante, con
kill-after de un segundo. No existe un corte independiente de 20 segundos para tests.
El margen de cinco segundos permite reportar antes del backstop fijo de 55 segundos.
Los límites de CPU existentes permanecen; elegir 60 segundos no garantiza 60 segundos de CPU.
Cada fase registra elapsed_ms y exit_code en evidencia diagnóstica (no es fuente de nota).
SIGKILL (137) tras agotar el deadline es timeout de pared, incluso si GNU timeout
usó kill-after porque el proceso ignoró TERM. Antes del deadline conserva OOM;
SIGXCPU (152) conserva CPU. Un exit 1 de build es compilación fallida; un restore
fallido del material confiable es infraestructura.
La cancelación externa mata el contenedor; el supervisor barre procesos
descendientes antes de producir el envelope. Nunca pasar credenciales Git/OIDC,
Docker socket ni secretos al contenedor de ejecución.

Un csproj es código ejecutable de MSBuild incluso durante restore. No ejecutarlo
en la API ni en el agente host; todo sucede dentro del contenedor aislado. No
confundir la validación de XML/TRX con una garantía de que el código del alumno es
confiable: los artefactos del runtime siguen siendo entrada hostil, igual que en
los runners existentes.

## Construcción, registro y activación

Desde la raíz de Sandbox:

```powershell
docker build --platform linux/amd64 --tag sandbox-dotnet10-mstest:csharp-local --file images/dotnet10-mstest/Dockerfile images
```

Para producción, el responsable de imágenes debe publicar esa receta y obtener
su digest real. No usar el ID de una imagen local como digest de una imagen
publicada. `images/dotnet10-mstest/profile.ps1` genera un payload admin inactivo
desde `profile.template.json`, compartido por las pruebas portables y el generador,
a partir de `-Image <referencia_publicada_por_digest>` y opcionalmente
`-DesktopImage <imagen_Desktop_publicada_por_digest>`. No realiza HTTP, no imprime
credenciales y no activa nada. Utilizar la API administrativa existente de perfiles
con ese JSON; no se inserta una fila con una URL/digest ficticios en una migración.

Orden requerido:

1. Desplegar API y grader-agent actualizados junto con la nueva imagen confiable.
   La imagen sola no corrige agentes antiguos: el script llega desde el agente.
   Ambos deben incluir la protección contra proyectos MSBuild del alumno. Agentes anteriores rechazan
   el nuevo kind; no activar el perfil durante una mezcla de versiones incompatible.
2. Publicar imagen Sandbox, registrar perfil inicialmente inactivo y verificar
   permisos de pull del ejecutor; registrar la imagen Desktop por separado.
3. Publicar/certificar plantilla con profile `dotnet10-mstest`. En grading.yml,
   limits acepta timeoutSec/memoryMb; cpus/pids pertenecen al perfil, no a ese YAML.
4. Completar Desktop PR #87 (ya fusionada), reconstruir/publicar IDE y toolchain,
   adaptar FE y pasar el E2E en producción. La imagen Desktop no es la imagen Sandbox:
   tienen entrypoints y responsabilidades distintas.
5. Configurar Practical con perfil dotnet10-mstest, repositorio/SHA reales,
   entorno dotnet e imágenes por digest; activar el perfil Sandbox y por último
   `app.toolchain.csharp.enabled` tras el E2E. No basta con agregarlo a un selector.

La PR #87 de Desktop incorporó correctamente getent para ambas identidades y el
prefijo Skipped! en su parser. Esos cambios fueron revisados como referencia para
esta integración; aquí las notas remotas provienen de TRX, no del resumen de consola.

## Pruebas reproducibles

Con JDK 21, mvnw.cmd en Windows y la imagen local construida:

```powershell
.\mvnw.cmd -B -pl grader-agent -am '-Dtest=Dotnet*,Trx*,ManifestParserTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dsandbox.dotnet.integration=true' test
```

DotnetContainerIntegrationTest es opt-in: usa el bundle, runner, supervisor y
pipeline reales en Docker, con RunnerContainer.executeSupervised y SupervisedSpec
de producción. Solo omite la exigencia de digest publicado para usar el ID real de
una imagen local inspeccionada; no copia flags de docker run.
Comprueba biblioteca y consola correctas, solución incorrecta, compilación, todos
ignorados, cero tests, exclusión de target/lock/paquete/MSBuild del alumno, 1024 MiB,
tests que superan 20 segundos y ambos presupuestos de pared. projectattack y
legacyprojectattack intentan reescribir tests privados desde MSBuild: la solución
incorrecta debe conservar ambos tests fallidos. El segundo inyecta deliberadamente
el proyecto malicioso en el bundle para comprobar el overlay del runner nuevo.
DotnetPhaseTest usa GNU timeout y señales POSIX reales en Linux: TERM ignorado en
las tres fases y KILL/XCPU antes del deadline. No mide presión real de memoria.
Los escenarios DataRow ejecutan cuatro filas reales por corrida y verifican cuatro
UnitTestResult y Counters.total=4; MSTest 4.0.2 produce resultados planos en este
entorno. El normalizador agrupa las filas en dos métodos y conserva el peor estado,
incluido un método que tiene filas aprobadas y fallidas. No se asume soporte para
otro adaptador/framework o una variante TRX no comprobada.
Inconclusive/NotExecuted son SKIPPED; Pending, Warning y Disconnected son ERROR,
nunca aprobación. Outcomes desconocidos o conteos inconsistentes se rechazan.
Los tests de API cubren el perfil, los formatos y la conservación del kind desde
un snapshot sin volver al catálogo. Los de archivo/parser cubren privacidad,
traversal, links, resultados inválidos y XML externo.

El build local y estos escenarios no son el E2E HTTP/Kafka completo: sigue faltando
profesor → certificación → alumno Desktop → entrega → Sandbox → callback → nota,
incluidos duplicado de callback, retry, regrade y publicación por los consumidores.
Los resultados de verificación de la entrega se registran en la PR.

### Mediciones después de la revisión

En la corrida focalizada de 17 escenarios con contenedores nuevos, CPU=1 y el
camino RunnerContainer real, las fases exitosas registraron:

| Fase | Mínimo observado | Máximo observado |
| --- | --- | --- |
| Restore offline | 1530 ms | 2187 ms |
| Build | 5043 ms | 7362 ms |
| Tests | 1929 ms | 24173 ms |

El máximo de tests incluye una espera deliberada de 22 segundos que aprobó,
verificando que desapareció el corte de fase de 20 segundos. El timeout del
perfil de 30 consumió ~25 segundos entre restore/build/test; el de 60 consumió
~50. Son observaciones locales, no garantías de latencia de otros hosts. El
deadline compartido deja que una fase utilice el tiempo restante sin imponer
los antiguos límites 10/20/20. Si una preparación agota el presupuesto devuelve
COMPILE_TIMEOUT; un timeout de tests devuelve WALL_LIMIT.

### Ejecución periódica a coordinar con maintainers

Las pruebas reales siguen siendo opt-in, como las de contenedor Java existentes.
Esta entrega no modifica workflows de profesores. Para una ejecución manual/nocturna,
los maintainers deben disponer de Docker con cgroup v2, construir la imagen local y ejecutar
`mvnw -B verify -Dsandbox.dotnet.integration=true`, archivando los reportes Surefire
y las mediciones `dotnet phase=... elapsed_ms=... exit_code=...`. El modo opt-in activado
no omite casos por falta de imagen/daemon: falla explícitamente. Los tests de parser,
perfil y límites se ejecutan normalmente sin ese flag; el test del generador PowerShell
requiere Windows; DotnetProfileTest también valida la plantilla compartida contra
el DTO HTTP y dominio en Linux. No se afirma cobertura CI de Docker hasta configurar esa ejecución.

## Verificación inicial (antes de la revisión)

- JDK 21: verify completo con sandbox.dotnet.integration=true: BUILD SUCCESS (9 min 49 s).
- Ocho escenarios reales en Docker: 8 ejecutados, cero fallos, cero omisiones.
- Checkstyle y PMD aprobados en el mismo verify; tests de arquitectura aprobados.
- La suite del agente registra 760 tests y 20 omisiones por condiciones de plataforma; los ocho casos C# sí se ejecutaron.
- Imagen construida localmente: sandbox-dotnet10-mstest:csharp-local. No publicada ni desplegada.

## Verificación histórica de la revisión anterior (commit 9bb65498)

- JDK 21 en Windows: mvnw.cmd -B clean verify -Dsandbox.dotnet.integration=true: BUILD SUCCESS, 16 min 23 s.
- API: 3977 tests; messaging-common: 208; cero fallos/errores.
- Runner: 482 tests, 104 omitidos por plataforma/opt-in. Grader-agent: 784 tests, 20 omitidos. Esas omisiones no se presentan como ejecución Linux de toda la suite Java.
- C#: los 19 escenarios reales sobre contenedores Linux pasaron, cero omisiones, usando el ciclo de vida y límites de producción (242.2 s).
- Checkstyle y PMD pasaron en el mismo verify. El generador PowerShell se ejecutó y su JSON pasó por el DTO HTTP real y las invariantes del dominio.
- SIGKILL/SIGXCPU se inyectaron durante un build real para verificar clasificación. No son una medición de agotamiento real de memoria.
- Sin publicación de imagen, despliegue ni E2E HTTP/Kafka completo.

## Corrección de seguridad de la segunda revisión

- Imagen reconstruida localmente; no publicada.
- Pruebas focalizadas API: 44 tests aprobados, Checkstyle y PMD aprobados.
- Pruebas focalizadas del agente: 31 tests aprobados, incluidos cinco escenarios
  reales de contenedor (biblioteca, consola, incorrecta y dos ataques MSBuild).
- El verify completo de esta revisión fue interrumpido por instrucción explícita
  del usuario antes del push. Las cifras históricas anteriores no corresponden
  a esta corrección.
