# Organización en Sandbox

Sandbox separa ejecuciones, trabajos de grading, outbox y asignaciones de target
por `organization_id`. La fuente de tenant en cada petición es el header
`X-Organization-Id` que el Gateway deriva del claim firmado `org_id`.

## Recepción de peticiones

- Toda ruta privada tenant-aware necesita un `X-Organization-Id` UUID válido.
  Si falta o es inválido, devuelve `403 application/problem+json` con el tipo
  `https://tpi.utn.frc/errors/organization-required`.
- `organization_id` en query nunca elige el tenant. Si aparece, se compara con
  el header; una query malformada o repetida devuelve 400 y un valor distinto
  devuelve 403 con tipo
  `https://tpi.utn.frc/errors/organization-mismatch`.
- Las rutas públicas, `/actuator/**`, OpenAPI y Swagger quedan fuera de esta
  validación.
- Las rutas de configuración global `/api/sandbox/admin/pipeline-targets/**` y
  `/api/sandbox/admin/grading/profiles/**`, junto con los diagnósticos
  `/whoami` y `/internal`, no son rutas tenant-aware y no requieren este header.
  Tampoco lo requiere `GET /api/sandbox/sql/operations/capability` (respuesta global, no datos
  de una organización); el resto de `/sql/operations` sí lo exige.
- El Gateway valida el token, la pertenencia y el estado de organización. Sandbox
  no mantiene un modo local OFF/SHADOW/ON ni consulta la proyección local
  `organization_status` para resolver el tenant ni para autorizar lecturas; solo
  la consulta al crear trabajo (ver más abajo).

## Llamadas de servicio

`authz-starter` 0.2.0 exige `serviceScopes` explícitos para cada handler que
admita servicios. Actualmente los quince handlers con `@RequirePermission` y
scope existente declaran `sandbox.executions.use`:

| Método y ruta | Permiso de persona | Scope de servicio |
|---|---|---|
| `GET /api/sandbox/executions` | `sandbox.execution.read` | `sandbox.executions.use` |
| `GET /api/sandbox/executions/{id}` | `sandbox.execution.read` | `sandbox.executions.use` |
| `POST /api/sandbox/executions` | `sandbox.execution.write` | `sandbox.executions.use` |
| `GET /api/sandbox/executions/{id}/evidence` | `sandbox.execution.read` | `sandbox.executions.use` |
| `POST /api/sandbox/admin/executions/{id}/regrade` | `sandbox.execution.regrade` | `sandbox.executions.use` |
| `POST /api/sandbox/grading/config/validate` | `sandbox.grading-config.read` | `sandbox.executions.use` |
| `GET /api/sandbox/grading/profiles` | `sandbox.grading-profile.read` | `sandbox.executions.use` |
| `GET /api/sandbox/grading/tools` | `sandbox.grading-config.read` | `sandbox.executions.use` |
| `POST /api/sandbox/grading/tools/validate` | `sandbox.grading-config.read` | `sandbox.executions.use` |
| `POST /api/sandbox/sql/operations` | `sandbox.execution.write` | `sandbox.executions.use` |
| `GET /api/sandbox/sql/operations/{id}` | `sandbox.execution.read` | `sandbox.executions.use` |
| `DELETE /api/sandbox/sql/operations/{id}` | `sandbox.execution.write` | `sandbox.executions.use` |
| `POST /api/sandbox/sql/operations/{id}/retry` | `sandbox.execution.write` | `sandbox.executions.use` |
| `POST /api/sandbox/sql/operations/cancel-visible` | `sandbox.execution.write` | `sandbox.executions.use` |
| `GET /api/sandbox/sql/operations/capability` | `sandbox.execution.read` | `sandbox.executions.use` |

La prueba `ServiceEndpointArchitectureTest` examina los mappings MVC reales y
falla si un handler que admite servicio no declara scope. El diagnóstico
`/api/sandbox/internal` todavía no tiene una declaración aprobada de
`serviceScopes` con `@RequirePermission`; permanece cerrado para toda identidad
hasta que se apruebe su alcance. Las operaciones SQL no tienen `organization_id`:
pertenecen al servicio llamante (`app.sql.allowed-clients`), no a un tenant.

Sandbox no declara `organization_assert`. El scope saliente `users.authz.read`
lo usa el starter para el recurso orgless de Users `/internal/authz/**`.

## Jobs y configuración

No hay configuración de negocio por organización ni consumidor de
`GLOBAL_CONFIGURATION_CHANGED` en Sandbox. Cada job se procesa desde su fila
persistida y usa su `organization_id`; llamadas salientes del job reciben ese
valor desde la fila, no desde un default global. El relay de outbox procesa cada
fila con su organización y mantiene el identificador en el sobre del evento.

La tabla `organization_status` no resuelve el tenant de una petición. Los
workers la consultan al reclamar jobs para no procesar filas de organizaciones
suspendidas, y el servicio la consulta al crear trabajo: `POST /executions` y
`POST /executions/dry-run` exigen que la organización esté `ACTIVE` en
`organization_status` (la fila de TUP sembrada por V46, o la cargada por el
listener de eventos de Users con `MULTI_ORG_EVENTS_ENABLED=true`). Si no hay
fila o la organización está suspendida, la petición se rechaza con 404 y no se
persiste nada, en lugar de dejar un job en `PENDING` que ningún worker
reclamaría. El listener opcional de eventos de Users mantiene esa proyección
cuando `MULTI_ORG_EVENTS_ENABLED=true`.

Las migraciones V46–V49 instalaron las columnas e índices tenant-aware. V49
quitó los defaults de TUP que había agregado V46. No se agrega backfill,
fallback ni organización por defecto en este cambio. El estado local de
organización solo participa en el reclamo de jobs y en la creación de
ejecuciones y dry-runs; el Gateway valida el estado en las peticiones.
