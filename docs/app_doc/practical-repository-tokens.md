# Tokens de repositorio de Practical (Sandbox)

El Sandbox descarga repositorios de origen y tests durante un job de grading.
Cada repositorio recibe un token de instalación distinto. La organización para
el token de servicio sale de `organization_id` en la fila persistida del job;
el nombre del repositorio y el query no pueden establecer el tenant.

## Flujo

1. El job carga la organización persistida y la pasa al cliente de repositorios.
   El proveedor compartido de `authz-starter` pide el token a Users para la
   audiencia configurada y el scope de Practical, con `organization_id` en el
   grant. Su caché separa los tokens por audiencia, scopes, actor delegado y
   organización. La llamada al endpoint de Users `/internal/authz/**` del
   starter es orgless y usa `users.authz.read`; Sandbox no declara
   `organization_assert`.

2. Por cada repositorio, el Sandbox llama a Practical:

   `POST /api/practical-challenge/workspace/github/installation-tokens`

   ```json
   { "repository": "owner/name" }
   ```

   ```json
   { "token": "ghs_...", "expires_at": "2026-10-24T18:00:00Z" }
   ```

   El Gateway debe propagar el `org_id` firmado como `X-Organization-Id` al
   receptor tenant-aware. La llamada nunca manda dos repositorios juntos y no
   reutiliza el token de un repositorio para otro.

   Si Practical responde 401, el token de servicio cacheado puede estar vencido
   o revocado: el proveedor lo invalida, pide uno nuevo y reintenta una sola
   vez. Un segundo 401 consecutivo es permanente. La invalidación descarta el
   proveedor HTTP que `LazyServiceTokenProvider` construyó (y con él la caché
   del starter, que no expone `invalidate`); si el proveedor inyectado no es
   invalidable, el 401 es permanente desde el primer intento.

3. `GitHubContentsClientHttp` descarga el tarball con el token de esa ref. No
   reenvía `Authorization` a otro host en un redirect y valida el host y el
   protocolo del tarball.

## Clasificación de fallas del token de servicio

`TarballDownloader` distingue `ServiceTokenUnavailableException`:

- Credenciales no configuradas (secreto, URL o client id en blanco; la causa es
  un `IllegalArgumentException`): rechazo permanente (`INVALID`), porque no se
  arregla reintentando.
- Cualquier otra falla del starter: transitoria y reintentable. El starter
  envuelve todo error en una excepción sin causa ni status HTTP, así que un
  grant rechazado no se distingue de una caída de Users.

Ninguno de los dos caminos se registra como defecto inesperado ni incluye
credenciales o URLs en el mensaje.

## Configuración

`APP_CLIENT_ID`, `APP_CLIENT_SECRET`, `GATEWAY_URL` y
`USERS_TOKEN_URL` configuran el proveedor compartido mediante
`authz.service-token.*`. El endpoint de Practical se configura con
`app.github.practical.gateway-url`, su audiencia, scope y ruta. No hay un
cliente de token ni una caché propios de Sandbox.

Con Practical habilitado (`app.github.practical.enabled=true`, variable
`PRACTICAL_GITHUB_TOKEN_ENABLED`, por defecto `true` salvo en el perfil `dev`)
la aplicación se niega a arrancar si `APP_CLIENT_SECRET` (o
`APP_CLIENT_SECRET_SANDBOX_SERVICE`) está vacío, aunque `AUTHZ_MODE` sea `off`.
Con Practical deshabilitado y `AUTHZ_MODE=off` la aplicación sí arranca sin
secreto.

El token estático `app.github.token` queda para los perfiles locales explícitos
de desarrollo y pruebas; nunca es fallback en producción. Si el tenant del job
no está disponible, el proveedor de Practical falla cerrado antes de pedir una
credencial.

## Contrato externo pendiente

El contrato P3 de `sandbox-service` solo declara `users.authz.read` para la ruta
orgless `/internal/authz/**`; no declara una audiencia ni scope de Practical.
La ruta de instalación en Practical resuelve recursos tenant y necesita recibir
el contexto del job. Por eso este cambio pasa su organización persistida al
proveedor compartido, pero no agrega un need, un `organization_assert` ni un
scope nuevo. El grant de Sandbox a esa audiencia y la verificación tenant de la
ruta de Practical deben acordarse en sus contratos/registry antes de habilitar
ese flujo en un entorno real.
