# SQL_QUERY: contrato para la proxima integracion Desktop

Estado: backend remoto implementado en Practical/Sandbox; Desktop no modificado.
SQL_QUERY es un intento inline independiente, no un workspace Maven/Node/.NET.
No necesita Git, contenedor local ni URLs JDBC. Usa identidad y sesion Gateway
existentes; nunca headers de servicio enviados por el renderer/alumno.

## Flujo remoto

Base Gateway de Practical: `/api/practical-challenge/attempts/{attempt_id}`.
El alumno debe ser propietario y tener STUDENT. Mantener revision por autosave.

1. `GET /sql`: `attempt_id`, `challenge_id`, `title`, `statement`, `kind`
   (QUERY/DML/DDL), `schema`, `visible_dataset:{id,seed}`, `visible_tables`,
   `starter`, `sql`, `revision`, `saved_at`, `status`, `deadline`, `submitted_at`,
   `limits:{max_script_chars,max_run_rows,run_timeout_ms,runs_per_minute}`.
   Cada tabla visible contiene `name`, `columns`, `rows`, `row_count`, `truncated`.
   Columnas: `name`, `type`, `primary_key`, `nullable`, `references:{table,column}`
   o null. Mostrar SQL guardado si existe; si no, starter. Nunca pedir referencia,
   verify_query, datasets ocultos ni credenciales del motor.
2. `POST /sql/run`, body `{"sql":"SELECT id FROM t"}`. Respuesta sincronica
   200 `{"status":"OK","columns":["id"],"rows":[[1]],"row_count":1,
   "truncated":false,"duration_ms":12}`. Mantener tipos JSON/NULL, no strings
   de tablas ni conversion de NULL a vacio. NaN e infinitos de punto flotante llegan
   como los textos `NaN`, `Infinity` y `-Infinity` (JSON no tiene esos numeros). `truncated=true` exige indicarlo.
   DML/DDL muestran el resultado de verify_query autoritativa, no una base de
   sesion retenida. No hay job/polling publico nuevo.
3. Error controlado del script: 200, `status=ERROR`, `duration_ms`,
   `error:{kind,code,message,params,position}`; position opcional.
   kind REJECTED/SCRIPT_ERROR/TIMEOUT/MEMORY. Mostrar code traducido cuando exista,
   message tecnico seguro como fallback; no interpretar ERROR como infraestructura.
4. `POST /sql/cancel`, sin body: 204 idempotente, cancela pruebas visibles activas
   del contexto intento/version. No entrega ni cancela GRADE. Un run cancelado
   termina con ERROR y mensaje cancelado. Abort HTTP solo no garantiza cancelar el
   trabajo remoto: usar esta ruta si el usuario pide Stop. Carrera con nueva prueba:
   esperar confirmacion del Stop antes de iniciar otra del mismo contexto.
5. `PUT /answer`, `{"revision":0,"sql":"SELECT id FROM t"}`: conservar revision
   devuelta, resolver 409 por edicion concurrente mediante relectura, no overwrite
   ciego. No confundir prueba con guardado.
6. `POST /answer/submit`, sin body: congela ultimo autosave y corrige todos los sets.
   Esperar guardado exitoso antes de enviar. `GET /inline/result` devuelve correccion
   academica y nota existente; GRADE oficial queda en servidor. Un error remoto503
   no es nota cero: autosave queda intacto, cierre se revierte para reintento.

Infraestructura503: mostrar indisponibilidad y permitir reintentar; nunca calcular
nota localmente. 429 respeta Retry-After y evita loop; 403 ownership, 404 missing,
409 frozen/deadline, 422 lenguaje deshabilitado mantienen contrato actual.
El cliente/proxy debe permitir espera sincronica Practical default45s mas transporte.
`limits.run_timeout_ms` es presupuesto del motor, no latencia HTTP de cola completa.
No agregar timeout de3s usando ese campo como si fuera timeout de red.

Cada prueba usa una base NUEVA con schema+dataset visible. No existe sesion SQL:
Reset vuelve a cargar texto inicial o consigna segun UX, la proxima prueba ya crea
estado limpio. Entrega usa respuesta guardada, no estado mutable de un trial.

## Imagen local futura (no implementada ni requerida aqui)

Para modo offline/equivalencia: reutilizar SQL runner/protocolo y H2 2.4.240 MODE
MSSQLServer, UTC, limites y politica versionados, sin ocultos ni referencia oficial.
Necesita distribucion/pinning de imagen, aislamiento Docker local, disponibilidad,
actualizacion y comparacion de fixtures con servidor. No reutilizar fallback Maven,
ni afirmar que el runner de Desktop actual soporta SQL por tener Docker instalado.
La nota oficial permanece remota aun si en el futuro hay preview local.

## Limites con composicion

- SQL_QUERY: scripts y comparacion en una base limpia por dataset/trial, sin servidor
  de DB publico ni credenciales; este contrato.
- H2 embebida en tests de una aplicacion Java: dependencia privada del proceso Java,
  migraciones y ciclo de tests de esa aplicacion; no es el runner SQL_QUERY.
- Base como servicio multiproceso: requiere proveedor, red privada, credenciales,
  health, volumen/ciclo y aislamiento propios; H2 no se impone a futuros backends.

No crear imagen por combinacion Java/Angular/SQL ni selector multilenguaje ahora.
Proximo equipo Desktop: implementar vista/editor/tablas/autosave/Stop/submit usando
estas rutas, mas pruebas contra Gateway e identidad reales. FE web actual ya usa
el flujo sincronico; no necesita cambios obligatorios para esta migracion.
