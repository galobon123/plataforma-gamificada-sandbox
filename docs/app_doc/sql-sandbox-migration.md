# Migracion de ejecucion SQL a Sandbox

## Bases e inventario verificado

- Practical: origin/develop `3223090b300daae9900ced00e3971ef6303ea70d`.
- Sandbox: origin/develop `d07369cf99c45095a1b21da040b57a6e63f01999`.
- Ramas aisladas: `feature/sql-sandbox-execution` en ambos repositorios.
- Sandbox develop no incluye aun PR C#670; no se incorpora una rama ajena.

H2 original: 2.4.240 de Spring Boot4.0.8, MODE MSSQLServer,
DATABASE_TO_UPPER=FALSE, CASE_INSENSITIVE_IDENTIFIERS=TRUE, schema DBO,
usuario STUDENT sin privilegios, base mem nueva por ejecucion. Hasta5 datasets,
primero visible. QUERY, DML y DDL; DML/DDL observan estado con verify_query.

| Camino original | Antes | Ahora |
| --- | --- | --- |
| Completitud/certificacion docente | SqlKeyReadiness -> SqlEngine | CERTIFY |
| Tablas visibles | SqlVisibleTables -> SqlCatalogReader -> H2 | PREVIEW sin respuesta |
| Prueba interactiva | SqlAttemptService -> SqlEngine | PREVIEW con respuesta |
| Entrega/deadline | InlineAttemptGrader -> SqlGrader -> SqlEngine/comparador | GRADE |
| Demos/autoria | Validacion de completitud compartida | CERTIFY |

SqlKeyValidator/SqlPolicy/SqlTokenizer/SqlSchemaTypes quedan como validacion
estructural sin JDBC. Comparador, normalizacion y motor pasan al runner.
El motor anterior se conserva exclusivamente en src/test como oraculo de equivalencia.
No cambia el JDBC de persistencia interna de Practical.

## Ciclo y responsabilidades

Practical conserva permisos, versiones, congelado y reglas academicas/Motor.
Sandbox API autoriza/persiste; worker separado usa RunnerContainer/supervisor.
El motor y comparador SQL del ejercicio viven solo en la imagen sql-runner.
Solo worker recibe proxy Docker; ni Practical ni Sandbox API ejecutan material SQL.

No se fuerza una prueba interactiva al cierre academico. Operaciones durables
CERTIFY/PREVIEW/GRADE con polling INTERNO mantienen HTTP publico sincronico.
La transaccion existente congela respuesta antes de GRADE, publica solo evidencia
completa correlacionada y revierte cierre ante indisponibilidad. No hay callbacks
SQL academicos nuevos; un resultado tardio no puede sobrescribir otro intento.

## Contract v1

El contrato ejecutable esta en `sqlcontract/SqlOperationInput`, `SqlOperationResult`,
`SqlExecutionLimits`, `SqlCancelVisible` y `SqlReportGuard`. Sandbox tiene los mismos
DTO en el modulo `sql-contract`; ambos repos verifican nombres snake_case y reportes.
No se agrega dependencia Maven publicada entre repos. Cambiar el contrato requiere
actualizar ambos adaptadores y sus fixtures antes de habilitar la capacidad.

Practical llama al Gateway con su proveedor M2M existente, audience `sandbox-service`,
scope `sandbox.executions.use`. Sandbox exige principal service, MS y ese scope,
ademas de `app.sql.allowed-clients`. Cada handler declara
`@RequirePermission(serviceScopes = "sandbox.executions.use")`: `sandbox.execution.read`
para los GET y `sandbox.execution.write` para crear, reintentar y cancelar. Las
operaciones pertenecen al servicio llamante; no tienen `organization_id`. Los headers de identidad solo son confiables
si Gateway los limpia e inyecta; Sandbox no debe quedar accesible publicamente.
El alumno nunca recibe credenciales ni decide la operacion oficial/material oculto.

- `POST /api/sandbox/sql/operations`: 202, admite o recupera la misma operacion.
- `GET /api/sandbox/sql/operations/{operation_id}`: estado y resultado filtrado.
- `DELETE /api/sandbox/sql/operations/{operation_id}`: cancelacion idempotente.
- `POST /api/sandbox/sql/operations/{operation_id}/retry`: reintento explicito,
  conserva input e imagen; respeta capacidad global y no reabre completadas.
- `POST /api/sandbox/sql/operations/cancel-visible`: `{"context_id":"attempt:version"}`;
  solo PREVIEW del servicio propietario, nunca CERTIFY/GRADE.
- `GET /api/sandbox/sql/operations/capability`: `enabled`, `available`, `engine_version`.
  Usa heartbeats locales, no ejecuta SQL ni consulta otro servicio por request.

Ejemplo exacto de forma de request CERTIFY (los hashes/UUID de ejemplo se sustituyen
por los calculados por `SandboxSqlExecution`; no representan artefactos publicados):

```json
{
  "schema_version": 1,
  "operation_id": "6ea1e874-46ea-4d4f-9497-1738f672e080",
  "operation": "CERTIFY",
  "exercise_snapshot": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "response_snapshot": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
  "context_id": "certify",
  "engine_version": "h2-2.4.240-mssql-v1",
  "material": {
    "kind": "QUERY",
    "schema": "CREATE TABLE t(id INT)",
    "datasets": [{"id":"visible","seed":"INSERT INTO t VALUES(1)"}],
    "reference": "SELECT id FROM t",
    "verify_query": null,
    "compare": {"ordered":false,"column_names":"MATCH","numeric_tolerance":0}
  },
  "answer": null,
  "limits": {
    "statement_timeout_ms":3000,"dataset_timeout_ms":6000,"work_timeout_ms":10000,
    "max_rows":1000,"max_cells":20000,"max_value_chars":1000
  }
}
```

PREVIEW: `operation=PREVIEW`, exactamente primer dataset, `reference=null`,
`answer` consulta del alumno, `max_rows=200`. `answer=null` pide catalogo visible.
QUERY compara el ultimo resultado SELECT permitido. DML/DDL comparan la consulta
de verificacion del estado final, conservando las sentencias permitidas existentes.
GRADE: todos los datasets y referencia autoritativa, respuesta congelada, contexto
`attempt_id:inline_grading_version_id`; `max_rows=1000`. DML/DDL conservan `verify_query`
para observar el estado final. No se aceptan URLs JDBC ni fuentes de red.

El SHA-256 del material serializado y el de la respuesta identifican snapshots.
CERTIFY, catalogo y GRADE tienen UUID determinista por proposito/contexto/hashes/
motor/limites; cada prueba interactiva tiene UUID nuevo. El almacen verifica tambien
el hash del request completo: mismo UUID con otro material => 409. Otro owner => 404.
Cambiar una configuracion no cambia una operacion ya admitida ni su imagen.
Antes de cambiar un digest, drenar la cola anterior o conservar un worker para ese
digest hasta que sus operaciones terminen. Un cambio de motor/politica requiere
versionar la semantica y mantener adaptadores capaces de leer evidencia anterior;
no reutilizar v1 con otro significado ni reemplazar ciegamente el decoder historico.

View: `operation_id`, `state`, `engine_version`, `runner_image`, `attempts`,
`created_at`, `updated_at`, `result`. Nunca incluye input/material/scripts.
Estados: QUEUED -> RUNNING -> COMPLETED; fallos de infraestructura reencolan hasta
`max_attempts`, despues FAILED. CANCELLED y FAILED admiten retry autorizado.
Cada claim tiene lease UUID propio; completado y fallo usan compare-and-set.
Una lease vieja no puede sobrescribir otra, y su cancelacion no mata el contenedor
identificado por la lease nueva. No hay callback SQL academico ni grading Git ficticio.

## Resultados, privacidad y semantica

Todos los resultados incluyen `schema_version`, `operation_id`, `engine_version`,
`exercise_snapshot`, `response_snapshot`, `status`, `body`. `SqlReportGuard` verifica
correlacion, forma cerrada, completitud y ausencia de diagnosticos ocultos antes de
persistir y antes de consumir academicamente.

Ejemplos de `status`/`body` (el envelope anterior es obligatorio):

```json
{"status":"COMPLETED","body":{"problems":[],"run":null,"tables":null,"items":null}}
{"status":"COMPLETED","body":{"run":{"status":"OK","columns":["id"],"rows":[[1]],"row_count":1,"truncated":false,"duration_ms":12,"error":null}}}
{"status":"COMPLETED","body":{"items":[{"dataset_id":"visible","correct":true,"feedback":{"verdict":"MATCH","message":null,"reason":"MATCH","params":{},"expected":null,"actual":null}},{"dataset_id":"hidden","correct":false,"feedback":{"verdict":"DIFFERS","message":"Your result differs on a hidden dataset","reason":"HIDDEN_DIFFERS","params":{},"expected":null,"actual":null}}]}}
{"status":"REFERENCE_INVALID","body":{"problems":["The exercise setup failed"]}}
{"status":"LIMIT_EXCEEDED","body":{"message":"SQL report exceeds the byte limit"}}
{"status":"INFRA_ERROR","body":{"message":"SQL execution did not produce complete evidence"}}
```

El primer ejemplo corresponde a CERTIFY correcto. Un script del alumno con error
produce COMPLETED con `run.status=ERROR` en PREVIEW, o items con verdict ERROR y reason SCRIPT_ERROR en GRADE.
Se preservan `error.kind`, `message`, `code`, `params`, `position` existentes. Un
TIMEOUT/MEMORY del alumno es fallo controlado del script. Una referencia invalida,
reporte ausente/corrupto/incompleto, proceso muerto o infraestructura no disponible
no produce cero ni nota definitiva: Practical responde indisponibilidad y revierte
la transaccion de cierre. El deadline sweep puede reintentar el mismo snapshot.

Nunca hay aprobacion por cero resultados: referencia vacia en TODOS los datasets
es REFERENCE_INVALID, y GRADE exige un item por dataset, mismo orden e identidad.
Resultados vacios en un dataset siguen siendo comparables si otro discrimina.
Un resultado truncado no se compara como completo. En PREVIEW `truncated=true`
permanece visible; referencia truncada no certifica. Exceso global de bytes/catalogo
es LIMIT_EXCEEDED sin tablas parciales. Practical traduce el limite de una prueba a
su ERROR publico existente; GRADE incompleto nunca se publica.

Se conserva el comparador: multiconjuntos con multiplicidad si `ordered=false`,
orden estricto si true; orden de columnas siempre cuenta; nombres MATCH ignoran
mayusculas o IGNORE; NULL sigue siendo NULL; numeros BigDecimal y tolerancia absoluta,
texto/Unicode exactos; fechas con la normalizacion H2 existente. No se comparan
strings de tablas. NaN e infinitos de punto flotante (`SQRT(-1)`, `POWER(10, 400)`) no tienen
forma BigDecimal: se conservan como el texto `NaN`, `Infinity` o `-Infinity` y comparan por
igualdad exacta. Antes rompian la lectura del resultado y una consulta valida del alumno
terminaba en INFRA_ERROR, reintentos y FAILED. La imagen fija timezone UTC y UTF-8: ejercicios dependientes de
hora/zona del host deben validarse antes de activar, no se promete equivalencia con
una zona local arbitraria. Se conserva el subconjunto H2 MODE MSSQLServer, no SQL Server completo.
ALL_OR_NOTHING y PROPORTIONAL siguen aplicados por Practical sin cambiar pesos/notas.

Los datasets ocultos solo entregan veredicto y mensaje fijo, sin expected/actual,
filas, SQL, params ni diferencias detalladas. Referencia se compara DENTRO de la imagen.
Los errores de certificacion solo llegan a autorias autorizadas; en rutas del alumno
se convierten en indisponibilidad. Logs del runner: fase/tiempo, nunca scripts/filas.

## Imagen, aislamiento y limites

Sandbox: `images/sql-h2/Dockerfile`; build desde raiz:
`docker build -f images/sql-h2/Dockerfile -t sandbox-sql-h2:local .`.
H2 2.4.240, checksum SHA-256 verificado en Dockerfile, Java21 y Maven base fijados
por digest; dependencias se resuelven al construir, no durante ejercicios.
No publicar el tag local como si fuera un digest de registro. Despues de publicar
por un responsable autorizado, resolver el digest real y fijarlo en `app.sql.image`.
Los Dockerfiles API/agent/java runner conocen los nuevos POMs del reactor.

Procedimiento de publicacion para un operador autorizado (NO ejecutado en esta tarea;
los valores entre <> son datos a elegir, no imagenes/SHAs ya publicados):

```powershell
$registry_image = '<registry>/<namespace>/sandbox-sql-h2'
$release_tag = '<verified-commit>'
docker tag sandbox-sql-h2:local "${registry_image}:$release_tag"
docker push "${registry_image}:$release_tag"
docker buildx imagetools inspect "${registry_image}:$release_tag"
# Tomar el Digest real de la salida y configurar app.sql.image como registry_image@digest.
# Precargar ese mismo pin en cada worker con docker pull, luego verificar el canary.
```

No modificar los workflows fijados por profesores ni suponer que un push a develop
publica esta imagen. El operador debe usar el mecanismo de registro autorizado.
Cada referencia, alumno, dataset y trabajo abre otra base mem y usuario aislados:
`MODE=MSSQLServer;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE`, schema DBO.
El setup del profesor pasa politica estructural y se ejecuta como admin solo dentro
de esa base desechable; alumno sin privilegios. Ninguna base compartida o servidor H2.
Politica/tokenizer son defensa adicional, no el aislamiento.

Que acota la politica antes de ejecutar (motivo: operaciones que el motor no cancela o
memoria que se agota en un solo paso, antes de que mire el watchdog):

- Patron de LIKE e ILIKE: literal en el script (con a lo sumo 3 comodines `%` en scripts del alumno); nunca una
  columna, una funcion ni una concatenacion. El motor hace backtracking sin chequear la
  cancelacion.
- REPEAT, SPACE, REPLICATE, LPAD y RPAD: una llamada por sentencia, con cantidad literal de a
  lo sumo 1000. SYSTEM_RANGE y GENERATE_SERIES: limites literales, rango de a lo sumo 10000.
  Un nombre entre comillas o corchetes (`[SPACE]`, `"REPEAT"`) llama a la misma funcion y
  respeta las mismas cotas.
- REPLACE: el reemplazo debe ser un texto literal, y el crecimiento de cada REPLACE (largo del
  reemplazo) multiplicado por el de la llamada de la familia REPEAT de la sentencia no supera
  1000. `REPLACE(REPLACE(tel, '-', ''), ' ', '')` sigue permitido; tres REPLACE anidados con
  una columna como reemplazo agotaban el heap del runner.
- Numeros escritos con exponente mayor a 100, funciones fuera de la lista blanca, catalogo
  del motor, recursion y anidamiento profundo se rechazan como antes.

Riesgos residuales conocidos (no los cierra la politica, los acotan guard y contenedor):
un valor amplificado guardado por una sentencia DML y amplificado de nuevo en otra (el
presupuesto de crecimiento es por sentencia; lo frena el largo de columna del docente), y un
texto numerico construido en ejecucion (`CAST(CONCAT('1e', '99999999') AS DECIMAL)`), que el
motor tampoco cancela. En ambos casos el guard abandona el hilo y devuelve TIMEOUT o MEMORY al
alumno; el hilo zombie sigue usando la CPU hasta que termina el trabajo, y si el JVM se queda
sin heap el contenedor termina con 43, que para trabajo del alumno es un reporte LIMIT_EXCEEDED (no infraestructura).

Reutiliza RunnerContainer/SupervisedSpec: UID1000, rootfs read-only, sin red, sin
binds del host ni socket Docker, capabilities removidas, no-new-privileges, tmpfs
noexec y supervisor confiable. El worker externo accede al proxy Docker; el codigo
SQL no lo recibe. No montar secretos ni credenciales en imagen/bundle.

Default: statement 3000ms (limite conservador de una ejecucion sobre base fresca,
incluye setup), dataset 6000ms acumulado referencia+alumno, work 10000ms; hard cap
30000ms. El contenedor deriva wall-time `ceil(work_ms/1000)+5s`; no timeout fijo que
contradiga el request. CPU1, RAM512MiB, JVM256MiB, watchdog128MiB, PIDs128,
FS/file backstop32MiB; salida/reporte1MiB, input1MiB, 512 columnas, 20000 celdas,
1000 caracteres por valor por defecto. Consulta visible200 filas, grading1000,
catalogo50 filas por tabla con truncamiento declarado. Excesos no aprueban.
Guard cancela JDBC, cierra DB y el supervisor mata el proceso si no coopera.
Codigos de salida del contenedor, iguales a los del supervisor: 45 reloj de pared, 43 memoria
(kill del kernel o exit 3 del JVM por `-XX:+ExitOnOutOfMemoryError`), 44 CPU, 70 sin reporte.
En GRADE/PREVIEW (trabajo del alumno) 43, 44, 45 y el kill por memoria del ciclo de vida se
convierten en un reporte LIMIT_EXCEEDED correlacionado: no consume intento de infraestructura,
no es FAILED y no desmarca al worker. En CERTIFY (referencia del docente, canary incluido) y
para cualquier otra salida distinta de 0 (70, timeout del ciclo de vida) sigue siendo falla de
infraestructura; el mensaje y el log del worker
nombran el codigo o el veredicto del ciclo de vida, nunca la salida del proceso.

Cancelacion durable se observa cada250ms y elimina forzadamente el contenedor de
esa lease, ademas de interrumpir el hilo; RunnerContainer tambien limpia en finally.
Lease90s, sweep orfanos SQL cada30s, solo labels SQL de mas90s; sin borrar contenedores
ajenos. Si daemon/proxy cae, expiracion y reaper recuperan; fallos de cleanup tienen
metrica y requieren alerta. Conservar permisos list/create/start/attach/wait/logs/
inspect/kill/remove del proxy. Probarlos en el ambiente real antes de habilitar.

## Activacion, recuperacion y rollback

1. Aplicar Sandbox V50, desplegar API con SQL off; no borrar ejercicios, versiones ni notas.
2. Construir, probar y publicar imagen mediante proceso autorizado (esta tarea no la publica).
3. Sandbox API y worker: `app.sql.enabled=true`, `app.sql.image=<registry>@sha256:<digest real>`,
   `app.sql.allowed-clients=<service id Practical real>`, `app.sql.capacity=32`,
   `app.sql.max-attempts=2`. API `app.sql.worker-enabled=false` y sin acceso Docker.
   Worker separado mismo artefacto/DB (mismas credenciales de datasource que la API; V50 no otorga
   permisos a `sandbox_worker`, retirado por V16), `app.sql.worker-enabled=true`, `app.sql.concurrency=2`,
   proxyDocker existente y puerto no publico. No mezclarlo con codigo de ejercicios.
   Configuracion exacta, verificacion del canary y rollback: [sql-worker-deployment](sql-worker-deployment.md).
4. Worker ejecuta canary real antes del heartbeat. `capability.available=true` exige
   heartbeat compatible reciente (15s). Probe fallido reintenta a30s. Fijar imagen
   identica en API y worker: se encola para ese digest, no otro.
5. Practical: `APP_SQL_ENABLED=true`, `APP_SQL_SANDBOX_ENABLED=true` (equivale a
   `app.sql.enabled=true`, `app.sql.sandbox.enabled=true`), path por defecto
   `/api/sandbox/sql/operations`, wait45000ms, poll100ms. Si Gateway restringe rutas, permitir GET/POST/DELETE de
   `/api/sandbox/sql/operations/**` exclusivamente al servicio autorizado. Gateway/read timeouts de
   consumidores y balanceador deben permitir esa espera y margen HTTP. No cambiar
   de dialecto ni activar un fallback local. Si Sandbox falta: 503 explicito.
6. Antes de activar, certificar tambien el catalogo real de ejercicios y sus tamanos
   serializados. El protocolo limita input a1MiB (igual al cap HTTP de Sandbox),
   ademas de los limites historicos de caracteres por script; Unicode/escaping
   pueden hacer que una key grande exceda bytes. No truncar material ni habilitar
   fallback; si ocurre, acordar un transporte acotado compatible antes de activar.
7. Ejecutar E2E con identidad real: docente certificar QUERY/DML/DDL, alumno prueba
   solo visible, autosave/submit/deadline, nota Motor; probar ocultos, cancelacion,
   caida worker/retry, payload corrupto y lectura de resultados historicos.

Defaults de ambos flags Practical son false; Sandbox enabled/worker-enabled false.
El catalogo SQL mantiene su politica `app.sql.enabled`, sin consultas remotas por
render. `sqlExecution` health usa capability cache5s, `local_execution=false`,
DEGRADED si capacidad remota habilitada no responde. Solo habilitar catalogo cuando
el smoke anterior y consumidores/timeouts esten verificados.

Rollback seguro: primero `APP_SQL_SANDBOX_ENABLED=false` para negar ejecuciones
nuevas, conservar persistencia/evidencia/lectura inline de notas; luego desactivar
worker tras drenar/cancelar cola y `app.sql.enabled=false` en Sandbox. No volver a
un binario que ejecute material local. `APP_SQL_ENABLED=false` tambien oculta/niega
apertura y autorias conforme a la politica previa; no elimina intentos/resultados.
No tocar JDBC de persistencia. Filas COMPLETED y sus snapshots quedan auditables.
No borrar material de operaciones pendientes ni SQL historico durante rollback.

La cola es acotada globalmente (capacity), retry respeta el mismo lock de admision.
Exceso429; sin worker503; backpressure no crea notas. Reinicios recuperan leases
vencidas; max_attempts cuenta fallos de infraestructura (un apagado ordenado o una cancelacion
durable libera el lease con `release` y devuelve el trabajo a QUEUED sin contar el intento), retry explicito reinicia
ese contador sin cambiar material. No hay promesa exactly-once de CPU; publicacion
academica y evidencia usan idempotencia/fencing.
Metricas worker: `sandbox.sql.running`, `sandbox.sql.queued`, `sandbox.sql.failed`,
`sandbox.sql.oldest_queued_seconds` (edad de la operacion QUEUED mas vieja; si crece sin parar hay
trabajo admitido para un digest sin worker vivo o ningun worker listo: alertar), `sandbox.sql.executions{outcome}`,
`sandbox.sql.duration{operation}`, `sandbox.sql.probe_failed`,
`sandbox.sql.cleanup_failed`, `sandbox.sql.orphans_removed`, `sandbox.sql.cancel_failed`, `sandbox.sql.retire_failed`,
`sandbox.sql.heartbeats_pruned`.
`outcome` es el `status` del reporte en minusculas, `infra_error`, `cancelled` (interrupcion por cancelacion,
no deja al worker sin capacidad) o `fenced` (reporte tardio descartado porque la lease ya no era la actual).
Al apagarse, el worker borra su heartbeat antes de detener el trabajo activo: la capacidad cae en el acto,
sin esperar el TTL de 15s. Un orfano que otro worker ya elimino no cuenta como `cleanup_failed`.
Un worker que muere sin retirarse (crash, OOM kill, nodo perdido) deja su fila de heartbeat; el barrido de
mantenimiento (cada 30s) borra las filas con mas de 10 min y las suma a `sandbox.sql.heartbeats_pruned`.
Ese contador distinto de cero indica paradas no limpias de workers y merece revisar sus logs.
Monitorear ademas QUEUED/RUNNING/FAILED y antiguedad via tabla `sql_operation` sin
seleccionar request_json/result_json en paneles/logs. Correlacion: operation UUID,
contexto intento/version, lease y timestamps; nunca SQL/filas en labels metricas.
Retencion/auditoria de material privado debe seguir la politica del despliegue;
no se agrega borrado automatico que pierda intentos pendientes.

## Consumidores y alcance comprobable

- FE revisado bf5dbd06669ea320fa44885859df1773a85b5acf: sql-attempt.service/models
  mantienen endpoints y forma sincronica; no necesita polling. Confirmar timeout
  de Gateway en despliegue. Cancel visible es aditivo/opcional.
- Engine revisado 10cd1fabb25e897f058f9d3e8b20c97f8f67d9eb: conserva CorrectionFact
  status/quality y publicacion Motor; no recibe tablas ni secretos nuevos.
- Desktop revisado 6baa52153be9d33c6a1fb43b7a49f987afe3104d: no tiene flujo SQL_QUERY
  conectado. Contrato siguiente en `sql-desktop-contract.md`; ningun cambio Desktop
  es necesario para conservar el flujo web actual. No afirmar ejecucion SQL local.
- No existe regrade SQL en el servicio de regrade de repositorios (requiere submittedSha
  y rubric pin). Entrega/deadline se migran; ajustes academicos inline siguen existentes.
  Un futuro regrade SQL debe definir generacion autorizada y contexto nuevo, sin reutilizar
  callbacks de repositorio ni mutar una operacion completada.
- C# de Practical se conserva; base Sandbox de esta rama no incluye PR670 de C#.
  Integrar ambas ramas luego requiere resolver SupervisedReport.parse overload (mismo
  contrato) y mantener los POMs modulares; esta tarea no hace merges de ramas ajenas.

## Evidencia y comandos

Pruebas focalizadas: 379 regresiones SQL Practical; 288 del motor/politicas/comparador
trasladados; fixtures QUERY JOIN+FK, DML UPDATE, DDL CREATE; contratos snake_case,
flags, reporte incompleto, referencia invalida, rate limiting y no fallback.
`SqlExecutionBoundaryTest` inspecciona clases de produccion: sin JDBC/H2 del ejercicio
ni algoritmo comparador. El H2 anterior bajo src/test es solo oraculo y no prueba aislamiento.
`DemoSqlSeederIntegrationTest` comprueba autosave y rollback real de submit/deadline
con infraestructura no disponible. Tests de cola usan PostgreSQL real y cubren lease
vieja, duplicados, capacidad, retry, owner y cancel-visible.

`SqlContainerIntegrationTest` es opt-in, usa imagen real y RunnerContainer de produccion:
fixtures, privados, ataques archivo/red/Java, NULL/duplicados/Unicode/decimales,
query costosa, limites y cancelacion. No copia flags Docker para fingir el lifecycle.
Comando Sandbox: `mvnw.cmd -B -pl grader-agent -am test -Dtest=SqlContainerIntegrationTest
-Dsurefire.failIfNoSpecifiedTests=false -Dsandbox.sql.integration=true` (en PowerShell
entrecomillar cada argumento -D con puntos).

La prueba entre repos `SqlLocalServerTest` + `SqlSandboxIntegrationTest` paso con HTTP
real, cola, worker y contenedores: certificacion, catalogo, preview, grade correcto e
incorrecto y repeticion idempotente en las tres modalidades. Identidad Gateway y binding de imagen son fixtures de test; no prueba Users/Gateway
productivo ni publicacion/pull desde un registro. El binding de test traduce el
digest de fixture al image ID local inspeccionado y usa executeSupervised del
lifecycle real; produccion conserva el guard de imagen fijada por digest real. Arrancar server opt-in con
`sandbox.sql.server=true` y `sandbox.sql.port.file=<archivo TEMP nuevo>`; al estar ready
escribe puerto. Cliente Practical con `sandbox.sql.integration=true` y mismo port.file;
al terminar escribir `<port.file>.stop`. El servidor tiene limite5min y escucha loopback.

Reproduccion del harness en dos terminales PowerShell, con JAVA_HOME apuntando a JDK21
e imagen `sandbox-sql-h2:local` previamente construida. Elegir un nombre de archivo
nuevo por corrida; no reutilizar un handshake anterior.

Terminal Sandbox, desde su raiz:

```powershell
$sql_port_file = Join-Path $env:TEMP 'sql-check-01.port'
if (Test-Path $sql_port_file) { throw 'Choose a fresh handshake filename in both terminals' }
.\mvnw.cmd -B -pl api -am test '-Dtest=SqlLocalServerTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dsandbox.sql.server=true' "-Dsandbox.sql.port.file=$sql_port_file"
```

Terminal Practical, desde su raiz, una vez que el servidor escriba el archivo:

```powershell
$sql_port_file = Join-Path $env:TEMP 'sql-check-01.port'
if (-not (Test-Path $sql_port_file)) { throw 'Wait for the Sandbox harness to become ready' }
try {
    .\mvnw.cmd -B test '-Dtest=SqlSandboxIntegrationTest' '-Dsandbox.sql.integration=true' "-Dsandbox.sql.port.file=$sql_port_file"
} finally {
    Set-Content -LiteralPath "$sql_port_file.stop" -Value 'finished'
}
```
Imagen construida y ejecutada localmente; no publicada/desplegada. El resumen de
verificacion se registra abajo, diferenciando pruebas reales y saltados por SO.
No confundir codigo local verificado con produccion migrada.

## Registro de verificacion de esta entrega

- Practical, `mvnw.cmd -B clean verify` JDK21: BUILD SUCCESS, 7659 tests,
  0 fallos/errores, 28 omitidos; cobertura de lineas 92.41%, gate cumplido.
- Linux, reactor runner/grader-agent y dependencias: `mvn -B -pl runner,grader-agent
  -am test -Dsurefire.useManifestOnlyJar=false -Dsandbox.sql.integration=false`
  dentro de la base Maven21 fijada: BUILD SUCCESS. sql-contract3, sql-runner293,
  runner482 (2 no aplicables: unidad Windows y fallback sin grupos de procesos),
  grader-agent756 (24 omitidos opt-in de imagenes). Las pruebas positivas de procesos
  Linux quedan ejecutadas; los casos SQL de imagen se ejecutan en la pasada real aparte.
  Es una pasada adicional de tests, no un verify simulado.
- Imagen SQL: 15 casos reales, 31 contenedores del lifecycle de produccion, sin
  fallos. Incluye setup docente invalido, NULL/duplicados/Unicode/decimales,
  query costosa, truncamiento y cancelacion forzada con limpieza.
- Identificador LOCAL de imagen probada:
  `sha256:a71110e03409b1e0f3ed01d219aa041d396c2dba6b228457a9590fab09541e8d`.
  Es image ID local, NO digest de un artefacto publicado en registro.
- Integracion final entre repos: `SqlLocalServerTest` y `SqlSandboxIntegrationTest`
  BUILD SUCCESS, 1 caso de cada lado. HTTP, cola, worker e imagen reales; Gateway
  identity/M2M y el binding de imagen a un ID local son fixtures. No verifica
  publicacion/pull de registro ni identidad real del Gateway. Cubre QUERY/DML/DDL, catalogo, prueba,
  respuesta correcta/incorrecta y recuperacion idempotente de GRADE.
- OpenAPI: se incluyeron las cinco rutas SQL en los scans de produccion/test,
  snapshot y anexo normativo. Los seis operationId SQL son explicitos, sin cambiar
  operationId de rutas previas. Material/body se documentan como objetos JSON,
  sin miembros de implementacion Jackson. SpringDocConfigTest3 y estilo/PMD pasan.
  Se actualizaron tambien OpenApiContractAlignmentTest y el registro global
  snake_case: DTOs HTTP con sufijo Response. Los43 tests de contratos y estilo/PMD
  pasan. La API Sandbox completo despues `mvnw.cmd -B verify -rf :api` con
  BUILD SUCCESS: 3985 tests segun Surefire, 0 fallos/errores, 1 omitido.
- Sandbox: los otros modulos pasaron verify completo: messaging-common208,
  sql-contract3, sql-runner293, runner482 (104 omitidos Windows/opt-in),
  grader-agent762 (20 omitidos). Se reanudo solo la API tras corregir los registros
  OpenAPI/snake_case; no se omitieron sus tests. La instalacion local intermedia
  con skipTests solo preparo dependencias ya verificadas, no se conto como evidencia.
  Total agregado Surefire de modulos:5733, 0 fallos/errores, 125 omitidos.
