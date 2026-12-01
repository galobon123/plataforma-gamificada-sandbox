# Contrato de organización para llamadas SERVICE a Sandbox

Este documento registra el contrato V4 del receptor en Sandbox. El Gateway
valida el token de servicio y propaga el `org_id` firmado como
`X-Organization-Id`. Una query `organization_id` puede acompañar la petición
solo para comprobar que coincide; nunca establece el contexto del recurso.

## Regla de recepción

- Sin `X-Organization-Id` en una ruta tenant-aware: `403 application/problem+json`,
  tipo `https://tpi.utn.frc/errors/organization-required`.
- Query `organization_id` inválida o repetida: 400 `application/problem+json`.
- Query distinta del header: 403 `application/problem+json`, tipo
  `https://tpi.utn.frc/errors/organization-mismatch`.
- El Gateway descarta headers de organización que lleguen desde el caller y
  escribe el valor derivado de la identidad firmada.
- La configuración global bajo `/api/sandbox/admin/pipeline-targets/**` y
  `/api/sandbox/admin/grading/profiles/**`, y los diagnósticos `/whoami` y
  `/internal`, quedan fuera del contrato tenant.

## Autorización M2M

Los quince endpoints actualmente autorizados por servicio tienen
`@RequirePermission.serviceScopes = "sandbox.executions.use"` y conservan el
scope en `@PreAuthorize`. Son `GET /api/sandbox/executions`,
`GET /api/sandbox/executions/{id}`, `POST /api/sandbox/executions`,
`GET /api/sandbox/executions/{id}/evidence`,
`POST /api/sandbox/admin/executions/{id}/regrade`,
`POST /api/sandbox/grading/config/validate`, `GET /api/sandbox/grading/profiles`,
`GET /api/sandbox/grading/tools` y `POST /api/sandbox/grading/tools/validate`,
más los seis del contrato SQL: `POST /api/sandbox/sql/operations`,
`GET /api/sandbox/sql/operations/{id}`, `DELETE /api/sandbox/sql/operations/{id}`,
`POST /api/sandbox/sql/operations/{id}/retry`,
`POST /api/sandbox/sql/operations/cancel-visible` y
`GET /api/sandbox/sql/operations/capability`. Los de SQL reutilizan
`sandbox.execution.read` (GET) y `sandbox.execution.write` (el resto) y además
exigen que el servicio figure en `app.sql.allowed-clients`; sus operaciones
pertenecen al servicio llamante (no tienen `organization_id`). La cobertura está en `ServiceEndpointArchitectureTest`.

El diagnóstico `/api/sandbox/internal` no declara
`@RequirePermission.serviceScopes`; sigue cerrado (`denyAll()`) para toda
identidad. No se agrega un permiso o scope nuevo aquí.

## Comportamiento por recurso

Los endpoints de Sandbox leen filas con `organization_id` y usan el header como
tenant. Los jobs de grading toman la organización de su fila persistida para
las llamadas a GitHub/Practical; ni el repo ni la query aportan ese valor. No
hay modos OFF/SHADOW/ON ni fallback a TUP en el lector de contexto.

El proveedor de token de `authz-starter` incluye la organización persistida en
el grant a Users y separa la caché por organización. El acceso de Users a
`/internal/authz/**` es orgless y usa `users.authz.read`; Sandbox no declara
`organization_assert`.

## Límite pendiente con Practical

La ruta `POST /api/practical-challenge/workspace/github/installation-tokens`
resuelve datos tenant y necesita la organización del job en el contexto del
token. El perfil P3 de `sandbox-service` solo declara el scope orgless
`users.authz.read`, y no declara audiencia/scope de Practical. El flujo usa el
proveedor compartido con el ID persistido, pero no se debe habilitar hasta que
el registry de Users y la ruta de Practical aprueben el grant tenant-aware.

La suite de contexto cubre el header, la consulta de comparación, errores 400 y
403 y excepciones públicas. `ServiceOrganizationQueryContractTest` del contrato
anterior fue reemplazada porque trataba el query como origen del tenant.

## Orden de despliegue

Sandbox exige `X-Organization-Id` en toda ruta tenant, también para servicios. Para que Practical no reciba
403 `organization-required`, tienen que estar desplegados, antes de esta versión de Sandbox:

1. Users emitiendo `org_id` en los tokens de servicio.
2. `tpi-api-gateway#82`, que propaga ese claim como `X-Organization-Id` para servicios.
3. `tpi-practical-challenge#399`, que envía la organización en sus llamadas a Sandbox.

`GET /api/sandbox/sql/operations/capability` es la única ruta privada de SQL que no exige organización. Su
respuesta es global. En el Gateway debe declararse `service-orgless`.

