# API Gateway — contrato consolidado (revisión V1.1)

> Documento consolidado a partir de los tres documentos fuente. El contenido de cada fuente se conserva completo y sin resumen.

---

## Documento fuente 1 — API-GATEWAY-2.md

# API Gateway — Tema 01, Identidad y Usuarios

La puerta por la que entra todo el tráfico de la plataforma. Este documento
explica qué hace, qué le llega a tu servicio, qué tenés que contestar, cómo se
expone un microservicio nuevo y cómo le hablás a otro.

Está escrito para **equipos que no trabajan en el gateway**. No necesitás leer
su código ni pedirnos cambios para integrarte: todo lo de acá es configuración
de tu lado más una línea nuestra en la allowlist.

> **Nomenclatura.** Donde diga `{tu}-service` va el nombre de tu servicio, y es
> **el mismo string** en cinco lugares: `spring.application.name`, tu id en
> Eureka, tu entrada en la allowlist, el `aud` de los tokens dirigidos a vos, y
> el prefijo de tu path público. Elegilo una vez.
>
> **Sale del nombre de tu repositorio.** Si el repo es `tpi-{nombre}`, el
> servicio es `{nombre}-service` y el prefijo público es `/api/{nombre}/**`.
> `tpi-cursos` → `cursos-service` → `/api/cursos/**`.

---

## 1. Dónde estás parado

```
navegador ──▶ nginx :3000 ──▶ api-gateway :8080 ──▶ lb://{tu}-service
              (mismo origen)        │                   (vía Eureka)
                                    ├──▶ Redis  (sesiones, sólo lectura)
                                    └──▶ JWKS de users-service (claves de firma)
```

- **El gateway es el único proceso que publica un puerto.** Los microservicios
  usan `expose:`, nunca `ports:`. Eso es precisamente lo que hace seguro que
  confíes en los headers `X-*`: nada puede alcanzarte salvo pasando por acá.
- nginx sólo proxea `/api/` y `/.well-known/` hacia el gateway. Cualquier otro
  path cae en la SPA de Angular.
- Puertos: el gateway es **siempre 8080** (tráfico) y **8081** (management:
  `/actuator/health`, `/prometheus`). Eureka escucha en **8761**. Tu servicio no
  publica ninguno: elegís tu propio par, tráfico y management contiguos
  —users-service usa 8082/8083— y lo confirmás antes de tomarlo, para que dos
  equipos no pisen el mismo.
- **No hay configuración de CORS, a propósito.** Front y API comparten el origen
  `:3000`, así que no existe el preflight. No es un olvido: no tener que
  configurarlo es mejor que configurarlo bien.
- **El gateway no reescribe el path.** Lo que pidió el cliente es lo que te
  llega. Si te llamaron a `/api/cursos/materias/42`, tu controller mapea
  `/api/cursos/materias/42`, completo.

---

## 2. Qué le pasa a una request

Trece pasos. No hace falta que te los aprendas, pero sí que sepas **qué está
garantizado cuando la request llega a tu servicio** — que es el último punto de
la lista.

| # | Componente | Qué hace |
|---|---|---|
| 1 | Cadena de seguridad | Extrae el JWT, lo decodifica, valida firma + `exp` + `iss` |
| 2 | `SessionGuard` | Sesión única: el `sid` del token contra Redis |
| 3 | Correlación | `X-Request-Id` y `traceparent`, preservados o generados |
| 4 | Logging | Una línea por request. Nunca cuerpos, tokens ni `Authorization` |
| 5 | Ruta pública/privada | Marca el exchange según `/api/*/public/**` |
| 6 | Forma del token | `type`, `sub`, `roles`, y el canal (cookie vs header) |
| 7 | Estado de cuenta | Gate grueso: `est`, `pwd`, `onb` |
| 8 | Audiencia | El `aud` de un token de servicio contra el destino resuelto |
| 9 | Propagación de identidad | Borra los cinco headers reservados, inyecta los derivados |
| 10 | Traza | Registro micro-a-micro, best effort, nunca bloquea |
| 11 | Rate limit | Token bucket en las rutas configuradas como caras |
| 12 | Bulkhead | Un semáforo por servicio destino |
| 13 | Retry → Circuit breaker | Reintento (sólo GET) dentro del breaker; fallback |

Dos detalles del orden que son contrato, no implementación:

- **El paso 8 corre antes del 9, siempre.** Inyectar headers de identidad desde
  un token cuya audiencia no fue verificada rompería el anti-spoofing.
- **La ruta ya está resuelta cuando empieza la cadena**, por eso los pasos 8 y
  12 pueden leer el destino.

---

## 3. Headers — lo que te llega

**Todo lo que sabés del que llama viene en headers.** No parsees el JWT: el
gateway ya lo validó y te pasa el resultado masticado.

### 3.1 Los cinco headers de identidad

| Header | Token de persona | Token de servicio |
|---|---|---|
| `X-Principal-Type` | `user` | `service` |
| `X-User-Id` | el `sub` (UUID) | — |
| `X-User-Roles` | roles separados por coma | — |
| `X-Service-Id` | — | el `sub` (client id) |
| `X-Service-Scopes` | — | primero los roles (`MS`), después los scopes |

**Formato:** coma sin espacio, sin valores vacíos, sin duplicados, sin coma
final, orden estable. `ADMIN,PROFESSOR` — nunca `ADMIN, PROFESSOR`.

### 3.2 Los roles que existen hoy

Son los únicos valores que pueden aparecer en `X-User-Roles`:

| Rol | Alcance |
|---|---|
| `ADMIN` | Administración completa de la plataforma |
| `GESTOR` | Gestiona cuentas `PROFESSOR` y `GESTOR` — alta, cambio de rol, baja. **Nunca** toca una cuenta `ADMIN` |
| `PROFESSOR` | Docente |
| `STUDENT` | Alumno |

Y uno que **no** es de persona:

| Rol | Alcance |
|---|---|
| `MS` | Exclusivo de tokens de **servicio**. No se le puede asignar a una persona. Llega en `X-Service-Scopes`, nunca en `X-User-Roles` |

> **No hardcodees la lista.** Si tu dominio sólo distingue docente de alumno,
> chequeá esos dos y tratá el resto como sin permiso. Un rol nuevo en la
> plataforma no debería obligarte a un deploy.

### 3.3 Por qué podés confiar en ellos

El gateway hace dos operaciones **en este orden**, y el orden es el contrato:

1. **Borra los cinco headers**, vengan de donde vengan, en **toda** request —
   incluidas las públicas, donde no hay token que inyectar.
2. **Inyecta** el conjunto derivado *únicamente* del JWT validado.

Nunca copia un valor del request entrante a un header de identidad.

Si `X-User-Id` llega con un valor, ese valor sale de un token con firma válida,
`exp` vigente y emisor correcto. Podés confiar en él sin verificar nada. Y al
revés: alguien que mande `X-User-Roles: ADMIN` a mano desde afuera se lo comen,
porque el paso 1 lo borra antes del paso 2.

### 3.4 Request anónima

En una ruta pública sin token, los cinco se borran y **no se inyecta ninguno**.

> Si no ves `X-Principal-Type`, no recibiste identidad. Tratalo como anónimo, o
> rechazá con 401 si tu endpoint la necesita. Nunca asumas un default.

### 3.5 Headers de traza

| Header | Comportamiento |
|---|---|
| `X-Request-Id` | Se preserva si matchea `[A-Za-z0-9._:-]{1,128}`; si no, se regenera como UUID. **Vuelve en la respuesta.** |
| `traceparent` | Se preserva si es W3C estricto (`00-{32 hex}-{16 hex}-0[01]`); si no, se genera. **No se borra** — pisarlo partiría la traza en el borde. |

Los dos son input no confiable: cualquier cosa malformada se descarta y se
regenera, que es lo que corta la inyección de líneas de log.

**Logueá el `X-Request-Id` en cada línea.** Es el id que un usuario te va a
reportar y el que cruza tus logs con los del gateway.

#### Qué tenés que configurar de tu lado

La traza **no** es automática del todo: el gateway te manda el `traceparent`,
pero si tu micro no tiene con qué leerlo, ahí muere. Cuatro cosas, las mismas
que tiene users-service:

**1 · La dependencia del bridge de tracing** (además de Actuator):

```xml
<dependency>
  <groupId>io.micrometer</groupId>
  <artifactId>micrometer-tracing-bridge-otel</artifactId>
</dependency>
```

Con eso Micrometer lee el `traceparent` entrante y **cuelga tus spans del span
del gateway** en vez de empezar una traza nueva. No armes el header a mano.

**2 · El sampling al 100%:** `management.tracing.sampling.probability: 1.0`. El
default es `0.1` y nueve de cada diez requests salen sin `traceId`.

**3 · El patrón de log, con los cuatro ids:**

```xml
<springProperty scope="context" name="appName" source="spring.application.name"/>
<pattern>%d{HH:mm:ss.SSS} %5p [${appName:-},%X{traceId:-},%X{spanId:-},%X{requestId:-}] %logger{36} - %msg%n</pattern>
```

`traceId` y `spanId` los pone Micrometer solo; `requestId` lo ponés vos.

**4 · Un filtro que meta el `X-Request-Id` en el MDC** y saque una línea por
request. Es el único código que hay que escribir:

```java
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLogFilter extends OncePerRequestFilter {

    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
                                    FilterChain chain) throws ServletException, IOException {
        String id = req.getHeader("X-Request-Id");
        if (id != null && VALID_ID.matcher(id).matches()) {
            MDC.put("requestId", id);       // validalo: es input externo
        }
        try {
            chain.doFilter(req, res);
        } finally {
            // Nunca el body ni el Authorization: un token en un log es un token robado.
            log.info("{} {} -> {}", req.getMethod(), req.getRequestURI(), res.getStatus());
            MDC.remove("requestId");
        }
    }
}
```

Y dos reglas para que la traza no se corte cuando vos llamás a otro micro:

- Usá el `RestClient.Builder` / `WebClient.Builder` **autoconfigurado por
  Spring** (inyectado, no `WebClient.create()`): es el que propaga el
  `traceparent` solo. Un cliente construido a mano arranca una traza nueva.
- **Reenviá el mismo `X-Request-Id`** que recibiste. El gateway lo preserva si
  es válido, así que un único id cruza toda la cadena y un "no me anda" se sigue
  de punta a punta.

### 3.6 `Authorization`

Se reenvía tal cual. Desde que las sesiones son por cookie, un token de persona
**nunca** lo popula — sólo un token de servicio.

Qué significa en concreto, que es el punto que más confunde:

- **Una request de persona te llega sin `Authorization`.** El token viaja en la
  cookie `fu_at`, `HttpOnly`, y el gateway ya lo validó. La cookie **sí** te
  llega —el gateway no toca las cookies— pero no la mires: no la parsees, no la
  reenvíe, no la loguees. Tu identidad son los headers.
- **Una request de otro micro te llega con `Authorization: Bearer`**, con firma
  y `aud` ya verificados. Tampoco hace falta que lo abras.
- **No configures un resource server, ni un `JwtDecoder`, ni un cliente de
  JWKS** en tu servicio. Todo lo que necesitás saber del que llama está en
  `X-Principal-Type`, `X-User-Id` y `X-User-Roles`.
- Si tenés que llamar a otro micro por una request de persona, **no reenviás la
  cookie**: pedís tu propio token de servicio.

---

## 4. Contratos

Son tres contratos separados, y confundirlos es la fuente habitual de
malentendidos.

### 4.1 Contrato de rutas

Tu servicio se expone en **un solo prefijo**, derivado del nombre:

```
{tu}-service    ──▶  /api/{tu}/**
cursos-service  ──▶  /api/cursos/**
```

Y dentro hay **una** convención, la única que el gateway interpreta:

| Patrón | Quién entra |
|---|---|
| `/api/{tu}/public/**` | Cualquiera, sin token |
| `/api/{tu}/**` (todo lo demás) | Sólo con identidad válida |

> El segmento es literalmente `public`. No hay otra forma de marcar una ruta
> como abierta: ni una anotación, ni una lista, ni un header. Si tu endpoint
> tiene que ser anónimo, va bajo `/public/`.

### 4.2 Contrato de errores — RFC 9457

Todo rechazo que escribe el gateway es `application/problem+json`, con la misma
forma para toda la plataforma:

```jsonc
{
  "type": "https://tpi.utn.frc/errors/session-superseded",
  "title": "Session superseded",
  "status": 401,
  "detail": "Another device signed in with this account.",
  "instance": "/api/users/me",   // el path que pidió el CLIENTE
  "requestId": "..."             // cuando está presente
}
```

**Ramificá por `type`, nunca por `title` ni por `detail`.** El `type` es el
contrato; los otros dos son texto para humanos y pueden cambiar.

| `type` | HTTP | Qué pasó |
|---|---|---|
| `not-authenticated` | 401 | Sin identidad válida, o token malformado |
| `session-closed` | 401 | No hay sesión en Redis para ese usuario |
| `session-superseded` | 401 | Hay un login más nuevo en otro dispositivo |
| `pending-account` | 403 | Cuenta no `ACTIVE`; trae `accountStatus` |
| `password-change-required` | 403 | Debe cambiar la contraseña |
| `onboarding-pending` | 403 | Onboarding incompleto |
| `invalid-audience` | 403 | Token de servicio usado contra otro destino |
| `access-denied` | 403 | Sin permiso |
| `route-not-found` | 404 | Path fuera de la allowlist |
| `method-not-allowed` | 405 | Verbo no permitido |
| `too-many-attempts` | 429 | Rate limit. Trae `Retry-After` |
| `unexpected-error` | 500 | Algo se escapó del pipeline |
| `service-unavailable` | 503 | Redis, saturación o destino caído. Trae `Retry-After` |

Cuatro detalles que ahorran horas:

- **`503` se reintenta, nunca se manda al login.** Mandar a alguien a
  reloguearse porque Redis parpadeó es el error más caro de esta lista: la
  sesión estaba perfecta.
- **`instance` es el path que pidió el cliente**, no el que se está sirviendo.
- **Una ruta inexistente da `404` sólo con token válido.** Sin token da `401`,
  porque la cadena de seguridad corre antes del ruteo y todavía no sabe que la
  ruta no existe. No es un bug.
- **El mensaje de una excepción nunca se copia al cuerpo.** Sólo el `type` y un
  `detail` fijo y saneado.

**Te conviene devolver `problem+json` vos también.** El frontend tiene una sola
rama de manejo de errores; si tu servicio contesta otra forma, le agregás una
rama por cada micro.

### 4.3 Contrato de autorización — la parte que te toca

> **El gateway NO autoriza por rol.** Cero `hasRole` / `hasAuthority`. Todo lo
> privado es `authenticated()` y nada más.

Lo que el gateway **garantiza** cuando una request te llega:

- La firma, el `exp` y el emisor del token son válidos
- La sesión está viva — **sólo para tokens de persona**: uno de servicio no
  lleva `sid` y saltea el chequeo
- Si es persona, la cuenta está **habilitada** — `ACTIVE`, sin cambio de
  password pendiente, sin onboarding pendiente
- Si es servicio, el `aud` del token nombra a **tu** servicio

Lo que queda **de tu lado**: decidir si ese principal puede hacer esa operación.
Eso es tu `@PreAuthorize`, tus reglas, tu problema de dominio. El gateway no
sabe qué significa "editar una materia" en tu contexto y no debería saberlo.

Corolario práctico: **nunca vas a recibir una request de una cuenta a medio
habilitar.** No tenés que manejar estados de cuenta.

---

## 5. Qué espera el gateway en un token

Las claves salen del JWKS de users-service, RS256. Siempre se validan, sin
flag: firma, `exp`/`nbf`, y que el emisor sea `users-service`.

**Token de persona** — tiene que llegar en la cookie `fu_at`. Si llega en el
header `Authorization`, se rechaza.

| Claim | Requisito |
|---|---|
| `type` | `user` |
| `sub` | no vacío |
| `roles` | no vacío |
| `sid` | requerido — se chequea contra la sesión en Redis |
| `est` | requerido — `ACTIVE`, o la request queda gateada |
| `pwd` | booleano requerido — `true` gatea |
| `onb` | booleano requerido — `true` gatea |

**Token de servicio** — tiene que llegar en `Authorization: Bearer`. Si llega en
una cookie, se rechaza.

| Claim | Requisito |
|---|---|
| `type` | `service` |
| `sub` | no vacío — el client id |
| `roles` | tiene que contener `MS` |
| `aud` | tiene que nombrar al destino resuelto, o 403 `invalid-audience` |
| `scope` | separado por espacios o comas; te llega en `X-Service-Scopes` |

El canal es parte de la validación, no una costumbre: un token de persona
pegado a mano en un header deja de funcionar, que es el punto de haber pasado a
cookies `HttpOnly`.

---

## 6. Cómo exponer tu servicio

Seis pasos. Ninguno toca el código del gateway.

**1 · Nombre y prefijo.** `spring.application.name={tu}-service`, derivado del
repo: `tpi-{nombre}` → `{nombre}-service` → `/api/{nombre}/**`.

El prefijo va en properties, **nunca** como literal en un `@RequestMapping`:

```yaml
app:
  api:
    public-path: /api/{tu}/public
    private-path: /api/{tu}
```

```java
@RequestMapping("${app.api.private-path}/materias")   // privado
@RequestMapping("${app.api.public-path}/catalogo")    // anónimo
```

Con el literal repartido por los controllers, mover el prefijo es un
find-and-replace, y alcanza con que a uno se le escape el `/public/` para que un
endpoint que tenía que ser anónimo empiece a pedir token. Con las dos properties
es una línea.

**2 · Registrate en Eureka.**

```yaml
spring:
  application:
    name: {tu}-service              # id en Eureka, entrada en la allowlist, `aud` de tus tokens

server:
  port: ${SERVER_PORT:8084}         # tu puerto de tráfico

management:
  server:
    port: ${MANAGEMENT_PORT:8085}   # management separado del tráfico
  tracing:
    sampling:
      probability: 1.0              # el default es 0.1: nueve de cada diez requests sin traceId
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
  endpoint:
    health:
      probes:
        enabled: true               # habilita /actuator/health/readiness
      show-details: never

eureka:
  client:
    service-url:
      # En el compose: http://eureka:8761/eureka/
      # Desde el IDE:  http://localhost:8761/eureka/  (el default de abajo)
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka/}
    register-with-eureka: true      # sin esto no te registrás y el gateway nunca te encuentra
    fetch-registry: false           # el registro ENTERO sólo lo necesita el gateway
    healthcheck:
      enabled: true                 # publica el readiness de Actuator, no el latido
  instance:
    prefer-ip-address: true         # en Docker el hostname del contenedor no resuelve desde afuera

app:
  api:
    public-path: /api/{tu}/public
    private-path: /api/{tu}
```

`healthcheck.enabled: true` es lo que mantiene una instancia a medio arrancar
fuera del balanceador. Sin eso Eureka te marca UP con el solo latido, que dice
"el proceso vive", no "puede atender".

Es el mismo bloque que usa users-service, con tus puertos y tu nombre.

Qué hace cada una, porque ninguna es decorativa:

| Property | Por qué |
|---|---|
| `spring.application.name` | Es tu id en Eureka **y** el string exacto que va en la allowlist. Si no coinciden, el gateway no te rutea |
| `defaultZone` | Dónde vive Eureka: **8761**. En el compose es `http://eureka:8761/eureka/`; desde el IDE, `localhost` |
| `register-with-eureka: true` | Te registrás. En `false` arrancás bien y no te encuentra nadie |
| `fetch-registry: false` | No te bajás el registro entero. El único que necesita `true` es el gateway, que es el que balancea |
| `healthcheck.enabled: true` | Eureka publica tu **readiness**, no el latido. Requiere `health.probes.enabled: true`: sin las probes no hay readiness que publicar |
| `prefer-ip-address: true` | El gateway te llama por IP. Con el hostname del contenedor, el balanceo falla apenas cambia la red |
| `management.server.port` | Management en otro puerto que el tráfico: `/actuator/**` nunca sale por la puerta pública |

**3 · Red.** `expose:`, nunca `ports:`, en la red externa `tpi-platform`.

**4 · Readiness.** `GET /actuator/health/readiness` tiene que contestar en el
puerto de management.

**5 · Pedí tu entrada en la allowlist**, con el service id exacto. Es una
variable de entorno en el contenedor del gateway y requiere reiniciarlo — nunca
es en caliente.

**6 · (Opcional) Sumá tu spec al desplegable de documentación.** Estar en el
desplegable **no** expone tu API; eso sigue siendo la allowlist.

### ⚠️ La trampa que frena a todos los equipos nuevos

**Registrarte en Eureka NO te expone.** Son dos cosas distintas:

| | |
|---|---|
| **Descubrimiento** (Eureka) | El gateway sabe dónde estás |
| **Exposición** (allowlist) | El gateway acepta rutearte |

Estar en Eureka y no en la allowlist = **404 a todo**, y el log del gateway no
dice nada raro porque no pasó nada raro. Es fricción a propósito, con doce
equipos sumando servicios.

Dos cosas más sobre el ruteo, que evitan diagnósticos equivocados:

- Un servicio en la allowlist **sin instancias UP da 503**, nunca 404. La ruta
  existe aunque la instancia no.
- `api-gateway` y `eureka-server` en la allowlist se rechazan **al arranque** —
  rutear la infraestructura por el gateway es un bucle.

### ¿Mi servicio está ruteado?

Preguntale a la puerta:

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:3000/api/{tu}/cualquier-cosa
#   404 -> no estás en la allowlist
#   503 -> estás en la allowlist, sin instancias UP
#   401 -> ruteado (sin token, que es lo esperado)
```

Y para ver quién está registrado: `http://localhost:8761/eureka/apps`.

---

## 7. Cómo consumir los headers

No parsees el JWT. Un filtro que lee los headers y arma el `Authentication` de
Spring Security alcanza:

```java
String tipo = req.getHeader("X-Principal-Type");

if ("user".equals(tipo)) {
    String userId = req.getHeader("X-User-Id");
    // "ADMIN,PROFESSOR" -> ROLE_ADMIN, ROLE_PROFESSOR
    var authorities = split(req.getHeader("X-User-Roles")).stream()
            .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
            .toList();
    autenticar(userId, authorities);

} else if ("service".equals(tipo)) {
    String serviceId = req.getHeader("X-Service-Id");
    // "MS,cursos.read" -> ROLE_MS + cursos.read
    var authorities = split(req.getHeader("X-Service-Scopes")).stream()
            .map(s -> new SimpleGrantedAuthority("MS".equals(s) ? "ROLE_MS" : s))
            .toList();
    autenticar(serviceId, authorities);
}
// sin X-Principal-Type: anónimo, no autentiques nada
```

Y tu configuración de seguridad:

```java
.authorizeHttpRequests(a -> a
    .requestMatchers("/api/{tu}/public/**").permitAll()
    .requestMatchers("/actuator/health/**").permitAll()
    .anyRequest().authenticated())
```

Y la autorización propiamente dicha, con `@EnableMethodSecurity` en la config y
la anotación en cada endpoint:

```java
@EnableMethodSecurity   // sin esto los @PreAuthorize no se evalúan

@PreAuthorize("hasRole('ADMIN')")
@PreAuthorize("hasAnyRole('ADMIN', 'GESTOR')")
@PreAuthorize("hasRole('MS')")          // sólo otro microservicio
```

`hasRole('ADMIN')` matchea la authority `ROLE_ADMIN`: el prefijo lo agregás al
construir las authorities, no dentro de la anotación. Y un endpoint sin
anotación queda abierto a **cualquier** principal autenticado, incluido otro
micro con token de servicio.

> El filtro tiene que correr **antes** de la cadena de autorización, y no debe
> autenticar nada cuando `X-Principal-Type` viene vacío: ahí es donde una ruta
> pública se convierte sin querer en una privada con principal fantasma.

---

## 8. Cómo hablarle a otro microservicio

Tu servicio no usa el token de la persona para llamar a otro. Pide **su propio
token de servicio**, con `client_credentials`.

### 8.1 Pedir el token

```bash
POST /api/users/public/auth/token
Content-Type: application/json

{
  "clientId":     "{tu}-service",
  "clientSecret": "...",
  "grantType":    "client_credentials",
  "scope":        "users.profile.read",
  "audience":     "users-service"
}
```

Respuesta:

```json
{ "accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 300 }
```

`expiresIn` viene en segundos: el token de servicio dura **cinco minutos**.
Pedilo por llamada o cacheálo con ese vencimiento; no lo guardes para siempre.

Los cuatro campos además de las credenciales son **obligatorios**:

| Falta | Respuesta |
|---|---|
| `grantType` o `scope` | `400` · `grantType: must not be blank` |
| `audience` | `400` · `Missing 'audience'. It must identify the destination service; there is no default.` |
| Scope no habilitado para tu cliente | `400` · `Scope 'x' is not allowed for this client.` |

### 8.2 Usarlo

```bash
GET /api/users/profile/{id}
Authorization: Bearer eyJ...
```

**Por header, siempre.** Un token de servicio mandado por cookie se rechaza con
`401`.

### 8.3 Un token, un destino

El `audience` nombra al servicio destino, y el gateway lo compara contra la ruta
resuelta. Un token pedido para `users-service` usado contra `/api/cursos/**` da
`403 invalid-audience`.

No hay default y no hay comodín. **Si tu servicio le habla a tres micros, pedís
tres tokens.** Es a propósito: un token robado sirve contra un solo destino.

> **Hoy el catálogo de scopes emitibles tiene una sola entrada**:
> `users.profile.read`, con destino `users-service`. Además, el `audience` que
> declarás tiene que coincidir con el destino que se deriva del scope: pedir un
> token para otro destino da `400` hasta que ese servicio publique sus scopes.

---

## 9. Los límites bajo los que operás

No los configurás vos, pero condicionan cómo diseñás tus endpoints.

| Mecanismo | Valor | Qué implica |
|---|---|---|
| **Timeout** | 3 s | Si tardás más, el cliente recibe `503`. No hay forma de pedir más tiempo |
| **Retry** | 1 reintento, **sólo GET** | Tus GET tienen que ser idempotentes. POST/PATCH/DELETE no se reintentan nunca |
| **Circuit breaker** | abre al 50% de fallas en 20 requests, espera 10 s | Si devolvés 500 sistemáticamente, el gateway deja de llamarte un rato |
| **Bulkhead** | 64 concurrentes por destino | Un destino lento no se come el pool de los demás |
| **Rate limit** | sólo en rutas marcadas como caras | Hoy: login y registro, por IP. El resto no tiene tope |

> **El timeout de 3 s es el número a tener en cuenta al diseñar endpoints.** Si
> una operación puede tardar más, hacela asíncrona: aceptá con `202`, devolvé un
> id y que el cliente consulte el estado.

El orden de las capas es `rate limit → bulkhead → timeout → retry → circuit
breaker → fallback`, y cada una cubre una falla distinta.

### Dos ventanas de inconsistencia, declaradas

**El estado de sesión se cachea 3 segundos.** Un token revocado sobrevive ese
tiempo, y uno recién emitido puede ser rechazado dentro de la misma ventana. El
caché existe porque el gateway es fail-closed: sin él, un hipo de Redis tira la
plataforma entera. El estado "no disponible" **no** se cachea — cachear una
falla de Redis convierte un hipo en tres segundos garantizados de caída.

**Una falla de Redis es 503, no 401.** Decirle a alguien que su sesión expiró
porque Redis se cayó lo manda a reloguearse al pedo. "Clave ausente" y "Redis
inalcanzable" son estados distintos y siguen distintos hasta la respuesta.

---

## 10. Diagnóstico

Empezá siempre por el `type` del cuerpo y el `X-Request-Id` de la respuesta.

| Síntoma | Causa más probable |
|---|---|
| `404 route-not-found` en todo | No estás en la allowlist |
| `503` con `Retry-After` | Sin instancias UP, o readiness en DOWN |
| `401 not-authenticated` donde esperabas anónimo | Tu ruta no cuelga de `/public/` |
| `403 invalid-audience` | El `aud` del token no nombra al destino |
| `401` mandando token de servicio | Lo mandaste por cookie en vez de por header |
| `401` mandando token de persona | Lo mandaste por header en vez de cookie |
| Llega `200` con HTML en vez de JSON | Tu path no arranca con `/api/` y nginx lo mandó a la SPA |

El último merece explicación porque **no parece un problema de ruteo**: nginx
sólo proxea `/api/` y `/.well-known/` hacia el gateway. Cualquier otro path cae
en la SPA de Angular, que devuelve su `index.html` con **200**. Una llamada de
API contestada con una página web se lee como "el endpoint anda" para cualquier
cosa que mire el status code. Si te pasa, revisá el prefijo antes que nada.

---

## 11. Checklist de integración

- [ ] `spring.application.name = {tu}-service`
- [ ] Registrado en Eureka con `healthcheck.enabled: true`
- [ ] `expose:`, no `ports:`, en la red `tpi-platform`
- [ ] `/actuator/health/readiness` contesta
- [ ] **Pedida la entrada en la allowlist** ← el paso que todos olvidan
- [ ] Endpoints anónimos bajo `/api/{tu}/public/**`
- [ ] Prefijos en `app.api.public-path` / `app.api.private-path`, no literales
- [ ] Filtro que lee los cinco headers y arma el `Authentication`
- [ ] `@EnableMethodSecurity` activado y `@PreAuthorize` en tus endpoints — el
      gateway no autoriza por rol
- [ ] `micrometer-tracing-bridge-otel`, sampling en `1.0` y el patrón de log con
      `traceId`/`spanId`/`requestId`
- [ ] `X-Request-Id` en el MDC y logueado en cada línea, y reenviado cuando
      llamás a otro micro
- [ ] Errores en `problem+json`
- [ ] Endpoints por debajo de 3 s, o asíncronos
- [ ] Un token de servicio por cada destino al que le hablás

---

## 12. Dónde mirar

| | |
|---|---|
| Documentación de todas las APIs, con un spec por servicio | `http://localhost:3000/api/docs/ui` |
| Quién está registrado en Eureka | `http://localhost:8761/eureka/apps` |

Esos dos alcanzan para resolver casi todo solo: el primero te dice qué endpoints
expone cada servicio, el segundo si el tuyo está descubierto.

Si algo no encaja con lo que dice este documento, mandanos el **`X-Request-Id`**
de la respuesta: con eso cruzamos los logs del gateway y te decimos en qué paso
del pipeline se cortó. Es el dato que convierte un "no me anda" en un
diagnóstico, así que logueálo de tu lado desde el día uno.

---

## Documento fuente 2 — INTEGRAR-CON-EL-API-GATEWAY.md

# Integrarse con el API Gateway — Tema 01, Identidad y Usuarios

Guía para equipos de **otros** microservicios. Qué te llega, qué tenés que
contestar, cómo se expone tu servicio y cómo le hablás a otro.

No necesitás leer el código del gateway ni pedirnos cambios en él para
integrarte: todo lo de acá es configuración de tu lado más una línea nuestra en
la allowlist.

> **Nomenclatura.** Donde diga `{tu}-service` va el nombre de tu servicio, y es
> **el mismo string** en cinco lugares: `spring.application.name`, tu id en
> Eureka, tu entrada en la allowlist, el `aud` de los tokens dirigidos a vos, y
> el prefijo de tu path público. Elegilo una vez.
>
> **Sale del nombre de tu repositorio.** Si el repo es `tpi-{nombre}`, el
> servicio es `{nombre}-service` y el prefijo público es `/api/{nombre}/**`.
> `tpi-cursos` → `cursos-service` → `/api/cursos/**`.

---

## 1. Dónde estás parado

```
navegador ──▶ nginx :3000 ──▶ api-gateway :8080 ──▶ lb://{tu}-service
              (única puerta)         │                  (vía Eureka)
                                     └──▶ Redis (sesiones, sólo lectura)
```

Tres cosas que se deducen de ese dibujo y conviene tener claras desde el principio:

- **Tu servicio no publica puerto.** Sólo el gateway te habla, por la red
  interna. Si exponés un puerto al host, estás creando una puerta que saltea
  toda la autenticación.
- **El gateway no reescribe el path.** Lo que pidió el cliente es lo que te
  llega. Si te llamaron a `/api/cursos/materias/42`, tu controller mapea
  `/api/cursos/materias/42`, completo.
- **El navegador nunca te ve.** Todo entra por nginx en el puerto 3000.
- **Los puertos fijos son dos:** el gateway siempre en **8080** (management
  8081) y Eureka en **8761**. Tu par lo elegís vos —users-service usa 8082 de
  tráfico y 8083 de management— y lo confirmás antes de tomarlo.

---

## 2. Headers — lo que te llega

Esta es la sección que más importa. **Todo lo que sabés del que llama viene en
headers.** No parsees el JWT: el gateway ya lo validó y te pasa el resultado
masticado.

### 2.1 Los cinco headers de identidad

| Header | Token de persona | Token de servicio |
|---|---|---|
| `X-Principal-Type` | `user` | `service` |
| `X-User-Id` | el `sub` (UUID) | — |
| `X-User-Roles` | roles separados por coma | — |
| `X-Service-Id` | — | el `sub` (client id) |
| `X-Service-Scopes` | — | primero los roles (`MS`), después los scopes, por coma |

**Formato:** coma sin espacio, sin valores vacíos, sin duplicados, sin coma
final, orden estable. `ADMIN,PROFESSOR` — nunca `ADMIN, PROFESSOR`.

#### Los roles que existen hoy

Son cuatro, y son los únicos valores que pueden aparecer en `X-User-Roles`:

| Rol | Alcance |
|---|---|
| `ADMIN` | Administración completa de la plataforma |
| `GESTOR` | Gestiona cuentas `PROFESSOR` y `GESTOR` — alta en whitelist, cambio de rol, baja. **Nunca** toca una cuenta `ADMIN` ni configuración exclusiva de `ADMIN` |
| `PROFESSOR` | Docente |
| `STUDENT` | Alumno |

`GESTOR` está deliberadamente entre `ADMIN` y `PROFESSOR`: tiene atribuciones
administrativas acotadas a los dos roles de abajo.

Y un quinto valor que **no** es de persona:

| Rol | Alcance |
|---|---|
| `MS` | Exclusivo de tokens de **servicio**. No se le puede asignar a una persona. Llega en `X-Service-Scopes`, nunca en `X-User-Roles` |

> **No hardcodees la lista.** Si tu dominio sólo distingue "docente" de
> "alumno", chequeá los dos que te importan y tratá el resto como sin permiso.
> Un rol nuevo en la plataforma no debería obligarte a un deploy.

### 2.2 La garantía anti-spoofing

El gateway hace dos operaciones **en este orden**, y el orden es el contrato:

1. **Borra los cinco headers**, vengan de donde vengan, en **toda** request —
   incluidas las rutas públicas, donde no hay token que inyectar.
2. **Inyecta** el conjunto derivado *únicamente* del JWT validado.

Nunca copia un valor del request entrante a un header de identidad.

**Lo que significa para vos:** si `X-User-Id` llega con un valor, ese valor sale
de un token con firma válida, `exp` vigente y emisor correcto. Podés confiar en
él sin verificar nada. Y a la inversa: alguien que mande `X-User-Roles: ADMIN` a
mano desde afuera se lo comen, porque el paso 1 lo borra antes del paso 2.

### 2.3 Request anónima

En una ruta pública sin token, los cinco se borran y **no se inyecta ninguno**.

> Si no ves `X-Principal-Type`, no recibiste identidad. Tratalo como anónimo, o
> rechazá con 401 si tu endpoint la necesita. Nunca asumas un default.

### 2.4 Headers de traza

| Header | Comportamiento |
|---|---|
| `X-Request-Id` | Se preserva si matchea `[A-Za-z0-9._:-]{1,128}`; si no, se regenera como UUID. **Vuelve en la respuesta.** |
| `traceparent` | Se preserva si es W3C estricto (`00-{32 hex}-{16 hex}-0[01]`); si no, se genera. **No se borra** — pisarlo partiría la traza en el borde. |

Los dos son input no confiable: cualquier cosa malformada se descarta y se
regenera, que es lo que corta la inyección de líneas de log.

**Logueá el `X-Request-Id` en cada línea.** Es el id que un usuario te va a
reportar y el que cruza tus logs con los del gateway.

#### Qué tenés que configurar de tu lado

La traza **no** es automática del todo: el gateway te manda el `traceparent`,
pero si tu micro no tiene con qué leerlo, ahí muere. Cuatro cosas, las mismas
que tiene users-service:

**1 · La dependencia del bridge de tracing** (además de Actuator):

```xml
<dependency>
  <groupId>io.micrometer</groupId>
  <artifactId>micrometer-tracing-bridge-otel</artifactId>
</dependency>
```

Con eso Micrometer lee el `traceparent` entrante y **cuelga tus spans del span
del gateway** en vez de empezar una traza nueva. No armes el header a mano.

**2 · El sampling al 100%:** `management.tracing.sampling.probability: 1.0`. El
default es `0.1` y nueve de cada diez requests salen sin `traceId`.

**3 · El patrón de log, con los cuatro ids:**

```xml
<springProperty scope="context" name="appName" source="spring.application.name"/>
<pattern>%d{HH:mm:ss.SSS} %5p [${appName:-},%X{traceId:-},%X{spanId:-},%X{requestId:-}] %logger{36} - %msg%n</pattern>
```

`traceId` y `spanId` los pone Micrometer solo; `requestId` lo ponés vos.

**4 · Un filtro que meta el `X-Request-Id` en el MDC** y saque una línea por
request. Es el único código que hay que escribir:

```java
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLogFilter extends OncePerRequestFilter {

    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
                                    FilterChain chain) throws ServletException, IOException {
        String id = req.getHeader("X-Request-Id");
        if (id != null && VALID_ID.matcher(id).matches()) {
            MDC.put("requestId", id);       // validalo: es input externo
        }
        try {
            chain.doFilter(req, res);
        } finally {
            // Nunca el body ni el Authorization: un token en un log es un token robado.
            log.info("{} {} -> {}", req.getMethod(), req.getRequestURI(), res.getStatus());
            MDC.remove("requestId");
        }
    }
}
```

Y dos reglas para que la traza no se corte cuando vos llamás a otro micro:

- Usá el `RestClient.Builder` / `WebClient.Builder` **autoconfigurado por
  Spring** (inyectado, no `WebClient.create()`): es el que propaga el
  `traceparent` solo. Un cliente construido a mano arranca una traza nueva.
- **Reenviá el mismo `X-Request-Id`** que recibiste. El gateway lo preserva si
  es válido, así que un único id cruza toda la cadena y un "no me anda" se sigue
  de punta a punta.

### 2.5 `Authorization` y `on_behalf_of`

`Authorization` se reenvía tal cual. Desde que las sesiones son por cookie, un
token de persona **nunca** lo popula — sólo un token de servicio.

Qué significa en concreto, que es el punto que más confunde:

- **Una request de persona te llega sin `Authorization`.** El token viaja en la
  cookie `fu_at`, `HttpOnly`, y el gateway ya lo validó. La cookie **sí** te
  llega —el gateway no toca las cookies— pero no la mires: no la parsees, no la
  reenvíe, no la loguees. Tu identidad son los headers.
- **Una request de otro micro te llega con `Authorization: Bearer`**, con firma
  y `aud` ya verificados. Tampoco hace falta que lo abras.
- **No configures un resource server, ni un `JwtDecoder`, ni un cliente de
  JWKS** en tu servicio. Todo lo que necesitás saber del que llama está en
  `X-Principal-Type`, `X-User-Id` y `X-User-Roles`.
- Si tenés que llamar a otro micro por una request de persona, **no reenviás la
  cookie**: pedís tu propio token de servicio.

`on_behalf_of` queda en el log del gateway (`ON_BEHALF_OF service=… actor=…
path=…`). **No se crea ningún header con eso.** Esa línea de log es el único
registro.

---

## 3. Contratos

La segunda sección que importa. Son tres contratos separados: el de rutas, el de
errores y el de autorización.

### 3.1 Contrato de rutas

Tu servicio se expone en **un solo prefijo**, derivado del nombre:

```
{tu}-service  ──▶  /api/{tu}/**
cursos-service ──▶ /api/cursos/**
```

Y dentro de ese prefijo hay **una** convención, la única que el gateway
interpreta:

| Patrón | Quién entra |
|---|---|
| `/api/{tu}/public/**` | Cualquiera, sin token |
| `/api/{tu}/**` (todo lo demás) | Sólo con identidad válida |

> El segmento es literalmente `public`. No hay otra forma de marcar una ruta como
> abierta: ni una anotación, ni una lista, ni un header. Si tu endpoint tiene que
> ser anónimo, va bajo `/public/`.

### 3.2 Contrato de errores — RFC 9457

Todo rechazo que escribe el gateway es `application/problem+json`, con la misma
forma para toda la plataforma:

```jsonc
{
  "type": "https://tpi.utn.frc/errors/session-superseded",
  "title": "Session superseded",
  "status": 401,
  "detail": "Another device signed in with this account.",
  "instance": "/api/users/me",   // el path que pidió el CLIENTE
  "requestId": "..."             // cuando está presente
}
```

**Ramificá por `type`, nunca por `title` ni por `detail`.** El `type` es el
contrato; los otros dos son texto para humanos y pueden cambiar.

| `type` | HTTP | Qué pasó |
|---|---|---|
| `not-authenticated` | 401 | Sin identidad válida, o token malformado |
| `session-closed` | 401 | No hay sesión en Redis para ese usuario |
| `session-superseded` | 401 | Hay un login más nuevo en otro dispositivo |
| `pending-account` | 403 | Cuenta no `ACTIVE`; trae `accountStatus` |
| `password-change-required` | 403 | Debe cambiar la contraseña |
| `onboarding-pending` | 403 | Onboarding incompleto |
| `invalid-audience` | 403 | Token de servicio usado contra otro destino |
| `access-denied` | 403 | Sin permiso |
| `route-not-found` | 404 | Path fuera de la allowlist |
| `method-not-allowed` | 405 | Verbo no permitido |
| `too-many-attempts` | 429 | Rate limit. Trae `Retry-After` |
| `unexpected-error` | 500 | Algo se escapó del pipeline |
| `service-unavailable` | 503 | Redis, saturación o destino caído. Trae `Retry-After` |

Tres detalles que ahorran horas:

- **`503` se reintenta, nunca se manda al login.** Mandar a alguien a
  reloguearse porque Redis parpadeó es el error más caro de esta lista: la
  sesión estaba perfecta.
- **`instance` es el path que pidió el cliente**, no el que se está sirviendo.
  Cuando el breaker deriva a `/fallback/servicio`, el cliente igual ve su propio
  path.
- **Una ruta inexistente da `404` sólo con token válido.** Sin token da `401`,
  porque la cadena de seguridad corre antes del ruteo y todavía no sabe que la
  ruta no existe. No es un bug.

**Te conviene devolver `problem+json` vos también.** El frontend tiene una sola
rama de manejo de errores; si tu servicio contesta otra forma, le agregás una
rama por cada micro.

### 3.3 Contrato de autorización — la parte que te toca a vos

> **El gateway NO autoriza por rol.** Cero `hasRole` / `hasAuthority`. Todo lo
> privado es `authenticated()` y nada más.

Lo que el gateway garantiza cuando una request te llega:

- La firma, el `exp` y el emisor del token son válidos
- La sesión está viva (el `sid` coincide con Redis) — **sólo para tokens de
  persona**: uno de servicio no lleva `sid` y saltea el chequeo
- Si es persona, la cuenta está **habilitada** — `ACTIVE`, sin cambio de
  password pendiente, sin onboarding pendiente
- Si es servicio, el `aud` del token nombra a **tu** servicio

Lo que queda de tu lado: **decidir si ese principal puede hacer esa operación.**
Eso es tu `@PreAuthorize`, tus reglas, tu problema de dominio. El gateway no
sabe qué significa "editar una materia" en tu contexto y no debería saberlo.

Corolario práctico: **nunca vas a recibir una request de una cuenta a medio
habilitar.** No tenés que manejar estados de cuenta.

---

## 4. Cómo exponer tu servicio

Seis pasos. Ninguno toca el código del gateway.

**1 · Nombre y prefijo.** `spring.application.name={tu}-service`, derivado del
repo: `tpi-{nombre}` → `{nombre}-service` → `/api/{nombre}/**`.

El prefijo va en properties, **nunca** como literal en un `@RequestMapping`:

```yaml
app:
  api:
    public-path: /api/{tu}/public
    private-path: /api/{tu}
```

```java
@RequestMapping("${app.api.private-path}/materias")   // privado
@RequestMapping("${app.api.public-path}/catalogo")    // anónimo
```

Con el literal repartido por los controllers, mover el prefijo es un
find-and-replace, y alcanza con que a uno se le escape el `/public/` para que un
endpoint que tenía que ser anónimo empiece a pedir token. Con las dos properties
es una línea.

**2 · Registrate en Eureka.**

```yaml
spring:
  application:
    name: {tu}-service              # id en Eureka, entrada en la allowlist, `aud` de tus tokens

server:
  port: ${SERVER_PORT:8084}         # tu puerto de tráfico

management:
  server:
    port: ${MANAGEMENT_PORT:8085}   # management separado del tráfico
  tracing:
    sampling:
      probability: 1.0              # el default es 0.1: nueve de cada diez requests sin traceId
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
  endpoint:
    health:
      probes:
        enabled: true               # habilita /actuator/health/readiness
      show-details: never

eureka:
  client:
    service-url:
      # En el compose: http://eureka:8761/eureka/
      # Desde el IDE:  http://localhost:8761/eureka/  (el default de abajo)
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka/}
    register-with-eureka: true      # sin esto no te registrás y el gateway nunca te encuentra
    fetch-registry: false           # el registro ENTERO sólo lo necesita el gateway
    healthcheck:
      enabled: true                 # publica el readiness de Actuator, no el latido
  instance:
    prefer-ip-address: true         # en Docker el hostname del contenedor no resuelve desde afuera

app:
  api:
    public-path: /api/{tu}/public
    private-path: /api/{tu}
```

`healthcheck.enabled: true` es lo que mantiene una instancia a medio arrancar
fuera del balanceador. Sin eso Eureka te marca UP con el solo latido, que dice
"el proceso vive", no "puede atender".

Es el mismo bloque que usa users-service, con tus puertos y tu nombre.

Qué hace cada una, porque ninguna es decorativa:

| Property | Por qué |
|---|---|
| `spring.application.name` | Es tu id en Eureka **y** el string exacto que va en la allowlist. Si no coinciden, el gateway no te rutea |
| `defaultZone` | Dónde vive Eureka: **8761**. En el compose es `http://eureka:8761/eureka/`; desde el IDE, `localhost` |
| `register-with-eureka: true` | Te registrás. En `false` arrancás bien y no te encuentra nadie |
| `fetch-registry: false` | No te bajás el registro entero. El único que necesita `true` es el gateway, que es el que balancea |
| `healthcheck.enabled: true` | Eureka publica tu **readiness**, no el latido. Requiere `health.probes.enabled: true`: sin las probes no hay readiness que publicar |
| `prefer-ip-address: true` | El gateway te llama por IP. Con el hostname del contenedor, el balanceo falla apenas cambia la red |
| `management.server.port` | Management en otro puerto que el tráfico: `/actuator/**` nunca sale por la puerta pública |

**3 · Red.** `expose:`, nunca `ports:`, en la red externa `tpi-platform`.

**4 · Readiness.** `GET /actuator/health/readiness` tiene que contestar.

**5 · Pedí tu entrada en la allowlist**, con el service id exacto.

**6 · (Opcional) Sumá tu spec al desplegable de documentación.**

### ⚠️ La trampa que frena a todos los equipos nuevos

**Registrarte en Eureka NO te expone.** Son dos cosas distintas:

| | |
|---|---|
| **Descubrimiento** (Eureka) | El gateway sabe dónde estás |
| **Exposición** (allowlist) | El gateway acepta rutearte |

Estar en Eureka y no en la allowlist = **404 a todo**, y el log del gateway no
dice nada raro porque no pasó nada raro. Es fricción a propósito, con doce
equipos sumando servicios.

Para saber en cuál de las dos estás parado, preguntale a la puerta:

| Respuesta | Significa |
|---|---|
| `404 route-not-found` | No estás en la allowlist |
| `503 service-unavailable` | Estás en la allowlist, sin instancias UP |
| Cualquier otra cosa | Estás ruteado y contestó tu servicio |

Y para ver quién está registrado: `http://localhost:8761/eureka/apps`.

---

## 5. Cómo consumir los headers

No parsees el JWT. Un filtro que lee los headers y arma el `Authentication` de
Spring Security alcanza:

```java
String tipo = req.getHeader("X-Principal-Type");

if ("user".equals(tipo)) {
    String userId = req.getHeader("X-User-Id");
    // "ADMIN,PROFESSOR" -> ROLE_ADMIN, ROLE_PROFESSOR
    var authorities = split(req.getHeader("X-User-Roles")).stream()
            .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
            .toList();
    autenticar(userId, authorities);

} else if ("service".equals(tipo)) {
    String serviceId = req.getHeader("X-Service-Id");
    // "MS,cursos.read" -> ROLE_MS + cursos.read
    var authorities = split(req.getHeader("X-Service-Scopes")).stream()
            .map(s -> new SimpleGrantedAuthority("MS".equals(s) ? "ROLE_MS" : s))
            .toList();
    autenticar(serviceId, authorities);
}
// sin X-Principal-Type: anónimo, no autentiques nada
```

Y tu `SecurityConfig` queda:

```java
.authorizeHttpRequests(a -> a
    .requestMatchers("/api/{tu}/public/**").permitAll()
    .requestMatchers("/actuator/health/**").permitAll()
    .anyRequest().authenticated())
```

Y la autorización propiamente dicha, con `@EnableMethodSecurity` en la config y
la anotación en cada endpoint:

```java
@EnableMethodSecurity   // sin esto los @PreAuthorize no se evalúan

@PreAuthorize("hasRole('ADMIN')")
@PreAuthorize("hasAnyRole('ADMIN', 'GESTOR')")
@PreAuthorize("hasRole('MS')")          // sólo otro microservicio
```

`hasRole('ADMIN')` matchea la authority `ROLE_ADMIN`: el prefijo lo agregás al
construir las authorities, no dentro de la anotación. Y un endpoint sin
anotación queda abierto a **cualquier** principal autenticado, incluido otro
micro con token de servicio.

> El filtro tiene que correr **antes** de la cadena de autorización, y no debe
> autenticar nada cuando `X-Principal-Type` viene vacío: ahí es donde una ruta
> pública se convierte sin querer en una privada con principal fantasma.

---

## 6. Cómo hablarle a otro microservicio

Tu servicio no usa el token de la persona para llamar a otro. Pide **su propio
token de servicio**, con `client_credentials`.

### 6.1 Pedir el token

```bash
POST /api/users/public/auth/token
Content-Type: application/json

{
  "clientId":     "{tu}-service",
  "clientSecret": "...",
  "grantType":    "client_credentials",
  "scope":        "users.profile.read",
  "audience":     "users-service"
}
```

Respuesta:

```json
{ "accessToken": "eyJ...", "tokenType": "Bearer", "expiresIn": 300 }
```

`expiresIn` viene en segundos: el token de servicio dura **cinco minutos**.
Pedilo por llamada o cacheálo con ese vencimiento; no lo guardes para siempre.

Los cuatro campos además de las credenciales son **obligatorios**. Errores
reales que vas a ver si falta alguno:

| Falta | Respuesta |
|---|---|
| `grantType` o `scope` | `400` · `grantType: must not be blank` |
| `audience` | `400` · `Missing 'audience'. It must identify the destination service; there is no default.` |
| Scope no habilitado para tu cliente | `400` · `Scope 'x' is not allowed for this client.` |

### 6.2 Usarlo

```bash
GET /api/users/profile/{id}
Authorization: Bearer eyJ...
```

**Por header, siempre.** Un token de servicio mandado por cookie se rechaza con
`401`. Y al revés: un token de persona mandado por header también. El canal es
parte de la validación, no una costumbre.

### 6.3 Un token, un destino

El `audience` nombra al servicio destino, y el gateway lo compara contra la ruta
resuelta. Un token pedido para `users-service` usado contra `/api/cursos/**` da:

```
403  invalid-audience
```

No hay default y no hay comodín. **Si tu servicio le habla a tres micros,
pedís tres tokens.** Es a propósito: un token robado sirve contra un solo
destino.

> **Hoy el catálogo de scopes emitibles tiene una sola entrada**:
> `users.profile.read`, con destino `users-service`. Además, el `audience` que
> declarás tiene que coincidir con el destino que se deriva del scope: pedir un
> token para otro destino da `400` hasta que ese servicio publique sus scopes.

### 6.4 Requisitos del token de servicio

| Claim | Requisito |
|---|---|
| `type` | `service` |
| `sub` | tu client id |
| `roles` | tiene que contener `MS` |
| `aud` | tiene que nombrar al destino resuelto |
| `scope` | separado por espacios o comas; te llega en `X-Service-Scopes` |

---

## 7. Resiliencia — qué te hace el gateway

Cada capa cubre una falla distinta, y todas corren:

```
rate limit → bulkhead → timeout → retry → circuit breaker → fallback
```

Lo que te afecta directamente:

| Mecanismo | Valor | Qué implica para vos |
|---|---|---|
| **Timeout** | 3 s | Si tardás más, el cliente recibe `503`. No hay forma de pedir más tiempo. |
| **Retry** | 1 reintento, **sólo GET** | Tus GET tienen que ser idempotentes. POST/PATCH/DELETE no se reintentan nunca. |
| **Circuit breaker** | abre al 50% de fallas en 20 requests | Si devolvés 500 sistemáticamente, el gateway deja de llamarte ~10 s |
| **Bulkhead** | 64 concurrentes por destino | Un destino lento no se come el pool de los demás |

> **El timeout de 3 s es el número a tener en cuenta al diseñar endpoints.** Si
> una operación tuya puede tardar más, hacela asíncrona: aceptá con `202`,
> devolvé un id y que el cliente consulte el estado.

---

## 8. Diagnóstico

Empezá siempre por el `type` del cuerpo y el `X-Request-Id` de la respuesta.

| Síntoma | Causa más probable |
|---|---|
| `404 route-not-found` en todo | No estás en la allowlist |
| `503` con `Retry-After` | Sin instancias UP, o readiness en DOWN |
| `401 not-authenticated` donde esperabas anónimo | Tu ruta no cuelga de `/public/` |
| `403 invalid-audience` | El `aud` del token no nombra al destino |
| `401` mandando token de servicio | Lo mandaste por cookie en vez de por header |
| `401` mandando token de persona | Lo mandaste por header en vez de cookie |
| Llega `200` con HTML en vez de JSON | Tu path no arranca con `/api/` y nginx lo mandó a la SPA |

El último merece explicación porque **no parece un problema de ruteo**: nginx
sólo proxea `/api/` y `/.well-known/` hacia el gateway. Cualquier otro path
cae en la SPA de Angular, que devuelve su `index.html` con **200**. Una
llamada de API contestada con una página web se lee como "el endpoint anda" para
cualquier cosa que mire el status code. Si te pasa, revisá el prefijo antes que
nada.

---

## 9. Checklist de integración

- [ ] `spring.application.name = {tu}-service`
- [ ] Registrado en Eureka con `healthcheck.enabled: true`
- [ ] `expose:`, no `ports:`, en la red `tpi-platform`
- [ ] `/actuator/health/readiness` contesta
- [ ] **Pedida la entrada en la allowlist** ← el paso que todos olvidan
- [ ] Endpoints anónimos bajo `/api/{tu}/public/**`
- [ ] Prefijos en `app.api.public-path` / `app.api.private-path`, no literales
- [ ] Filtro que lee los cinco headers y arma el `Authentication`
- [ ] `@EnableMethodSecurity` activado y `@PreAuthorize` en tus endpoints — el
      gateway no autoriza por rol
- [ ] `micrometer-tracing-bridge-otel`, sampling en `1.0` y el patrón de log con
      `traceId`/`spanId`/`requestId`
- [ ] `X-Request-Id` en el MDC y logueado en cada línea, y reenviado cuando
      llamás a otro micro
- [ ] Errores en `problem+json`
- [ ] Endpoints por debajo de 3 s, o asíncronos
- [ ] Un token de servicio por cada destino al que le hablás

---

## 10. Dónde mirar

| | |
|---|---|
| Documentación de todas las APIs, con un spec por servicio | `http://localhost:3000/api/docs/ui` |
| Quién está registrado en Eureka | `http://localhost:8761/eureka/apps` |

Esos dos alcanzan para resolver casi todo solo: el primero te dice qué endpoints
expone cada servicio, el segundo si el tuyo está descubierto.

Si algo no encaja con lo que dice este documento, mandanos el **`X-Request-Id`**
de la respuesta: con eso cruzamos los logs del gateway y te decimos en qué paso
del pipeline se cortó. Es el dato que convierte un "no me anda" en un
diagnóstico, así que logueálo de tu lado desde el día uno.

---

## Documento fuente 3 — GATEWAY-REFERENCE.md

# api-gateway — operational reference

How the gateway works, what it needs from a service that wants to be routed
through it, and every knob it exposes. The reasoning behind each decision lives
in [SPEC-api-gateway.md](SPEC-api-gateway.md) (`DEC-xx`); this file is the
short, factual version.

---

## 1. Position in the topology

```
browser ──▶ nginx :3000 ──▶ api-gateway :8080 ──▶ lb://{service-id}
                (same origin)      │                  (Eureka)
                                   ├──▶ Redis        (session:{userId}, read only)
                                   └──▶ users-service JWKS (signature keys)
```

- **The gateway is the only process that publishes a port.** Microservices use
  `expose:` and never `ports:`. That is precisely what makes it safe for them to
  trust the `X-*` identity headers: nothing can reach them except through here.
- nginx proxies only `/api/` and `/.well-known/` to the gateway. Anything else
  falls into the Angular SPA.
- Ports: the gateway is always **8080** (traffic) and **8081** (management:
  `/actuator/health`, `/info`, `/prometheus`). Eureka listens on **8761**. A
  routed service publishes no port and picks its own pair (users-service uses
  8082/8083).
- There is **no CORS configuration on purpose**: front and API share the origin
  `:3000`, so there is no preflight. If the gateway is ever exposed directly,
  CORS has to be implemented then — an `OPTIONS` without `Authorization` dies on
  the guards with 401.

---

## 2. Request lifecycle

Two different orderings are in play, and they are not interchangeable:

| # | Component | Kind / order | What it does |
|---|---|---|---|
| 1 | `SecurityConfig` chain | `WebFilter` @ -100 | Extracts the raw JWT, decodes it, validates signature + `exp` + `iss`. Public patterns are `permitAll`. |
| 2 | `SessionGuard` | `WebFilter` @ 0 | Single session: `sid` of the token vs `session:{userId}` in Redis. Skips public routes by asking `PublicRouteMatcher` itself. |
| 3 | `CorrelationIdFilter` | `GlobalFilter` @ 10 | `X-Request-Id` and `traceparent`, preserved or generated. |
| 4 | `LoggingFilter` | `GlobalFilter` @ 20 | One line per request. Never bodies, tokens or `Authorization`. |
| 5 | `PublicRouteGuard` | `GlobalFilter` @ 30 | Marks the exchange public/private (`/api/*/public/**`). |
| 6 | `PrivateRouteGuard` | `GlobalFilter` @ 40 | Token **shape**: `type`, `sub`, `roles`, and channel (cookie vs header). |
| 7 | `AccountStateGuard` | `GlobalFilter` @ 50 | Coarse account-state gate (`est`, `pwd`, `onb`). |
| 8 | `ServiceAudienceFilter` | `GlobalFilter` @ 60 | `aud` of a service token vs the resolved destination. |
| 9 | `IdentityPropagationFilter` | `GlobalFilter` @ 70 | Strips the five reserved headers, injects the derived ones. |
| 10 | `InterMicroTraceFilter` | `GlobalFilter` @ 75 | Dev-only trace into Redis. Best effort, never blocks. |
| 11 | `RateLimitFilter` | `GlobalFilter` @ 80 | Token bucket on the configured expensive routes. |
| 12 | `BulkheadFilter` | `GlobalFilter` @ 90 | One semaphore per destination service. |
| 13 | `Retry` → `CircuitBreaker` | route filters | `default-filters`: retry (GET only) inside the breaker; fallback to `/fallback/servicio`. |

Facts that are part of the contract, not implementation detail:

- **Spring Security runs before every `GlobalFilter`.** The guards hang off an
  already validated `Jwt`; without that premise none of them mean anything.
- **All `WebFilter`s run before any `GlobalFilter`.** That is why `SessionGuard`
  (step 2) is mechanically ahead of `PublicRouteGuard` (step 5), even though the
  logical reading is the other way round. `SessionGuard` therefore cannot read
  `PublicRouteGuard`'s attribute and consults `PublicRouteMatcher` directly —
  both paths share one definition of "public".
- **The route is already resolved when the `GlobalFilter` chain starts**, so
  step 8 and step 12 can read the destination.
- **Step 8 runs before step 9**, always. Injecting identity headers from a token
  whose `aud` has not been checked would break anti-spoofing.
- `PipelineOrderIT` pins all of the above. It verifies the order the filters
  *actually* run in, not the one they declare.

---

## 3. Routing and the allowlist

### The rule

Routes are generated **in Java** by `AllowlistRouteLocator`, one per entry of
`gateway.routing.allowlist`:

```
users-service  ──▶  id=allowlist-users-service
                    uri=lb://users-service
                    Path=/api/users/**
```

The path segment is derived from the service id: lowercase, minus the
`-service` suffix. The derivation goes **one way only** — the gateway never
rebuilds a service id from a path segment.

- **Registering in Eureka does not expose a service.** Until its service id is
  in the allowlist, `/api/{name}/**` returns **404**. Deliberate friction.
- `api-gateway` and `eureka-server` in the allowlist are rejected at **startup**
  — routing infrastructure through the gateway is a loop.
- **The path is not rewritten.** The destination receives the full URL, prefix
  included.
- A service on the allowlist with **no UP instances returns 503 + `Retry-After`**,
  never 404. The route exists even when the instance does not.
- There is no `/actuator/gateway/routes` endpoint (it is not registered in this
  Spring Cloud version). Ask the door instead — see §9.

### Route conventions

| Path | Token |
|---|---|
| `/api/{name}/public/**` | none — anonymous |
| `/api/{name}/**` | person token (cookie) or service token (header) |
| `/.well-known/jwks.json` | none — static route to `lb://users-service` |
| `/api/docs/**` | none — the Swagger screen for the whole subsystem |
| `/fallback/**` | none — internal circuit-breaker destination |
| `/actuator/health/**`, `/actuator/prometheus` | none |

---

## 4. Getting your service registered and routed

Six steps, in order. Nothing here needs a change in the gateway's code.

**1 · Name.** `spring.application.name = {your}-service`, derived from the
repository: `tpi-{name}` → `{name}-service` → `/api/{name}/**`. The same string
is your Eureka service id, your allowlist entry, your `aud` in a service token,
your `X-Service-Id`, and the source of your public path. Pick it once.

Keep the prefix in properties (`app.api.public-path` / `app.api.private-path`)
and reference it from every `@RequestMapping`, the way users-service does. A
literal `/api/{name}/...` spread over the controllers turns a prefix change into
a find-and-replace, and one missed `/public/` silently makes an anonymous
endpoint ask for a token.

**2 · Register in Eureka.**

```yaml
spring:
  application:
    name: {your}-service            # Eureka id, allowlist entry, `aud` of your tokens

server:
  port: ${SERVER_PORT:8084}         # your traffic port

management:
  server:
    port: ${MANAGEMENT_PORT:8085}   # management separate from traffic
  tracing:
    sampling:
      probability: 1.0              # the 0.1 default leaves nine out of ten requests with no traceId
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
  endpoint:
    health:
      probes:
        enabled: true               # enables /actuator/health/readiness
      show-details: never

eureka:
  client:
    service-url:
      # compose: http://eureka:8761/eureka/   IDE: http://localhost:8761/eureka/
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka/}
    register-with-eureka: true      # without it nothing ever finds you
    fetch-registry: false           # only the gateway needs the whole registry
    healthcheck:
      enabled: true                 # publishes readiness, not just the heartbeat
  instance:
    prefer-ip-address: true         # the gateway calls you by IP

app:
  api:
    public-path: /api/{name}/public
    private-path: /api/{name}
```

`healthcheck.enabled: true` is what keeps a half-started instance out of the
load balancer. Without it Eureka marks UP on the heartbeat alone, which says
"the process is alive", not "it can serve" — and it needs
`management.endpoint.health.probes.enabled: true`, or there is no readiness to
publish. `fetch-registry` stays `false`: the whole registry is only needed by
the gateway, which is the one that balances. `spring.application.name` is both
your Eureka id and your allowlist entry, and they must match exactly.

**3 · Network.** `expose:`, never `ports:`, on the external `tpi-platform`
network. Running from the IDE instead, Eureka is at `http://localhost:8761/eureka/`.

**4 · Readiness.** `GET /actuator/health/readiness` must answer on the
management port.

**5 · Ask for the allowlist entry**, with the exact service id. In practice this
is one environment variable on the gateway's container:

```
GATEWAY_ALLOWLIST=users-service,echo-service,cursos-service
```

It replaces the whole list and requires a gateway restart — never hot.

**6 · (Optional) Add your spec to the docs dropdown**, one line in
`springdoc.swagger-ui.urls` pointing at `/api/{name}/public/v3/api-docs`. Being
in the dropdown does **not** expose the API; that is still the allowlist.

---

## 5. Headers the gateway injects

### The five reserved headers

`X-Principal-Type`, `X-User-Id`, `X-User-Roles`, `X-Service-Id`,
`X-Service-Scopes`.

`IdentityPropagationFilter` does two things, in this order, and the order is the
contract:

1. **Strips all five**, wherever they came from, on **every** request — public
   routes included.
2. **Injects** the set derived only from the validated `Jwt`. Never a value
   copied from the incoming request.

| Header | Person token (`type: user`) | Service token (`type: service`) |
|---|---|---|
| `X-Principal-Type` | `user` | `service` |
| `X-User-Id` | the `sub` (UUID) | — |
| `X-User-Roles` | `roles`, comma-separated, no spaces | — |
| `X-Service-Id` | — | the `sub` (client id) |
| `X-Service-Scopes` | — | roles first (`MS`), then scopes, comma-separated |

Format (`DEC-05`): comma with no space, no empty values, no duplicates, no
trailing comma, stable order.

On an anonymous request (a public route with no token) the five are stripped and
**none** is injected. A destination that sees no `X-Principal-Type` did not
receive an identity — treat it as anonymous, or reject with
`401 not-authenticated` if the route needs one.

### Trace headers

| Header | Behaviour |
|---|---|
| `X-Request-Id` | Preserved if it matches `[A-Za-z0-9._:-]{1,128}`, otherwise regenerated as a UUID. Echoed back in the **response**. |
| `traceparent` | Preserved if it is strict W3C (`00-{32 hex}-{16 hex}-0[01]`), otherwise generated. **Not** stripped — overwriting it would split the trace at the edge. |

Both are untrusted input: anything malformed is discarded and regenerated, which
is what stops log-line injection. The `traceId` that travels downstream is the
one inside `traceparent`, and it is the one in the MDC.

### `Authorization`

Forwarded as is; the gateway does not touch it. Since the cookie cutover, a
person token never populates it anyway — only a service token does.

So a person's request reaches the destination with **no** `Authorization`: the
token rides in the `HttpOnly` `fu_at` cookie. The cookie is forwarded too —
cookies are not stripped — but a routed service must not read, forward or log
it. No resource server, no `JwtDecoder`, no JWKS client downstream: identity is
the headers.

### `on_behalf_of`

Stays in the gateway's log (`ON_BEHALF_OF service=… actor=… path=…`). **No
header is created for it.** That log line is the only record.

---

## 6. What the gateway expects in a token

Keys come from the JWKS of users-service (`JWKS_URI`), RS256.

**Always validated**, in the decoder, with no flag: signature, `exp`/`nbf`, and
`iss == gateway.jwt.expected-issuer` (`users-service`).

**Person token** — must arrive in the `fu_at` cookie. Arriving in the
`Authorization` header it is rejected (`person-via-header`).

| Claim | Requirement |
|---|---|
| `type` | `user` |
| `sub` | non-blank |
| `roles` | non-empty |
| `sid` | required — checked against `session:{sub}` in Redis |
| `est` | required — `ACTIVE`, or the request is gated |
| `pwd` | required boolean — `true` gates the request |
| `onb` | required boolean — `true` gates the request |

`est`, `pwd` and `onb` are mandatory (`DEC-44`): a missing one is a 401, and the
log names which one.

**Service token** — must arrive in the `Authorization: Bearer` header. Arriving
in a cookie it is rejected (`service-via-cookie`).

| Claim | Requirement |
|---|---|
| `type` | `service` |
| `sub` | non-blank — the client id |
| `roles` | must contain `MS` |
| `aud` | must contain the resolved destination service id, or 403 `invalid-audience` |
| `scope` | space- or comma-separated; forwarded in `X-Service-Scopes` |

### What the gateway does NOT do

- **It does not authorize by role.** Zero `hasRole`/`hasAuthority`: everything
  private is `authenticated()` and nothing more. `@PreAuthorize` lives in your
  service.
- It does not rewrite paths, does not validate scopes against a catalog, and
  does not parse your business payloads.

The account-state gate is not an exception to the role rule: account state is
"whether you can act", not "who you are allowed to be". An account that is not
enabled can only reach `gateway.account-gate.exempt-prefixes` and
`/api/*/public/**` — so if a request reaches your service, that person is
enabled and you never have to handle account states.

---

## 7. Error contract

Every rejection the gateway writes goes through `ProblemDetails` — RFC 9457
`application/problem+json`, one shape for the whole platform. A filter writing
its own body is a bug.

```jsonc
{
  "type": "https://tpi.utn.frc/errors/session-superseded",
  "title": "Session superseded",
  "status": 401,
  "detail": "Another device signed in with this account.",
  "instance": "/api/users/me",      // the path the CLIENT asked for
  "requestId": "..."                // when present
}
```

| `type` | HTTP | Raised by | Meaning |
|---|---|---|---|
| `not-authenticated` | 401 | Security / `PrivateRouteGuard` / `AccountStateGuard` | No valid identity, or a malformed token. |
| `session-closed` | 401 | `SessionGuard` | No session in Redis for that user. |
| `session-superseded` | 401 | `SessionGuard` | A newer login exists. |
| `pending-account` | 403 | `AccountStateGuard` | Account not `ACTIVE`; carries `accountStatus`. |
| `password-change-required` | 403 | `AccountStateGuard` | `pwd: true`. |
| `onboarding-pending` | 403 | `AccountStateGuard` | `onb: true`. |
| `invalid-audience` | 403 | `ServiceAudienceFilter` | Service token used against another destination. |
| `access-denied` | 403 | error handler | |
| `route-not-found` | 404 | error handler / fallback | Path outside the allowlist, or a direct call to `/fallback/**`. |
| `method-not-allowed` | 405 | error handler | |
| `too-many-attempts` | 429 | `RateLimitFilter` | Carries `Retry-After`. |
| `unexpected-error` | 500 | `GatewayErrorHandler` | Anything that escapes the pipeline. The stack trace goes to the log, never to the body. |
| `service-unavailable` | 503 | `SessionGuard` / `BulkheadFilter` / fallback | Redis, saturation or a down destination. Carries `Retry-After` — **retry, never send to login**. |

Four things worth knowing:

- An exception's own message is **never** copied into the body. Only the `type`
  and a fixed, sanitized `detail`.
- **A client that hung up produces no response and no `ERROR`.** A browser
  navigating away mid-request or a dropped mobile connection is routine under
  load, not a gateway failure: it is logged at `DEBUG` as `CLIENT_DISCONNECTED`
  and nothing is written, because there is nobody left to answer. The check is
  the framework's own (`DisconnectedClientHelper`), the same one WebFlux uses
  for its `DisconnectedClient` category. So an `UNEXPECTED_ERROR` in the log
  always means a real failure — that is what makes it worth alerting on.
- `instance` is the path the client asked for, not the one being served. When
  the breaker forwards to `/fallback/servicio`, the client still sees its own
  path.
- A nonexistent route gives `404 route-not-found` **only with a valid token**.
  Without one it is `401`, because the Security chain runs before routing and
  does not yet know the route does not exist.

---

## 8. Configuration reference

Everything below is read at startup. Nothing is hot-reloadable.

### Required

| Variable | Notes |
|---|---|
| `JWKS_URI` | **No default, on purpose.** Missing → the service does not start and names the placeholder. A default would boot the gateway pointing at the wrong JWKS and answer 401 to everything. |

### Routing and identity

| Variable | Property | Default |
|---|---|---|
| `GATEWAY_ALLOWLIST` | `gateway.routing.allowlist` | `users-service,echo-service` |
| — | `gateway.routing.service-id-suffix` | `-service` |
| — | `gateway.routing.path-prefix` | `/api` |
| — | `gateway.jwt.expected-issuer` | `users-service` |
| `GATEWAY_ACCOUNT_EXEMPT` | `gateway.account-gate.exempt-prefixes` | `/api/users/**` |

`gateway.identity.reserved-headers` lists the five stripped headers. Do not
invent new names — the list is the contract.

### Session

| Variable | Property | Default |
|---|---|---|
| `REDIS_HOST` / `REDIS_PORT` | `spring.data.redis.*` | `localhost` / `6379` |
| — | `spring.data.redis.timeout` | `500ms` |
| — | `gateway.session-cache.ttl` | `3s` |
| — | `gateway.session-cache.max-size` | `10000` |

The Redis timeout is not cosmetic: with Lettuce's 60s default, a Redis that goes
mute instead of refusing connections hangs every authenticated request for a
minute instead of answering 503 in half a second.

### Rate limit

| Variable | Default |
|---|---|
| `RATE_LIMIT_AUTH_CAPACITY` / `RATE_LIMIT_AUTH_REFILL` | `600` / `600` per minute, keyed by IP, on `/api/users/public/auth/**` |
| `RATE_LIMIT_REGISTRATION_CAPACITY` / `RATE_LIMIT_REGISTRATION_REFILL` | `10` / `10` per minute, keyed by IP, on `/api/users/public/registration/**` |
| `GATEWAY_TRUSTED_PROXIES` | `172.16.0.0/12,127.0.0.1/32` |

Only the routes listed in `expensive-routes` are limited; everything else is a
no-op. A route configured with a threshold of `0` **fails at startup**.

`trusted-proxies` cannot be empty behind nginx: without it the gateway ignores
`X-Forwarded-For` and buckets everyone under nginx's IP — one script hammering
`/auth` would lock out every login. The match is a real bit-level CIDR
comparison, so `/12`, `/22` and IPv6 all behave.

### Resilience

| Variable | Property | Default |
|---|---|---|
| `BULKHEAD_ENABLED` | `gateway.bulkhead.enabled` | `true` |
| `BULKHEAD_MAX_CONCURRENT` | `gateway.bulkhead.max-concurrent-calls` | `64` per destination |
| — | `gateway.bulkhead.max-wait` | `0ms` (reject immediately) |
| `GATEWAY_BREAKER_WINDOW` | sliding window size | `20` |
| `GATEWAY_BREAKER_THRESHOLD` | failure rate % | `50` |
| `GATEWAY_BREAKER_WAIT` | wait in open state | `10s` |
| `GATEWAY_BREAKER_HALF_OPEN` | calls in half-open | `3` |
| `GATEWAY_TIMEOUT` | time limiter | `3s` |
| `GATEWAY_BULKHEAD_RETRY_AFTER` | `Retry-After` on 503 | `5s` |
| `GATEWAY_FALLBACK_RETRY_AFTER` | `Retry-After` on 503 | `10s` |

Layer order: rate limit → bulkhead → timeout → retry → circuit breaker →
fallback. Each covers a different failure. The breaker needs
`statusCodes: 500,502,503,504`: without it a backend 500 is not an exception in
the reactive chain and the breaker never opens. Retry is **GET only** — retrying
a `POST /registration` duplicates a signup.

### Infrastructure

| Variable | Default |
|---|---|
| `EUREKA_URL` | `http://localhost:8761/eureka/` |
| `SERVER_PORT` | `8080` |
| `MANAGEMENT_PORT` | `8081` |
| `OPENAPI_ENABLED` | `true` |

Values in `application.yml` must stay **ASCII**: a non-ASCII value comes back
mojibake even though the file is valid UTF-8. The same character in a `.java` is
fine — the YAML loader is what fails to decode it.

---

## 9. Observability and diagnosis

- **What a routed service must configure:** the tracing bridge
  (`micrometer-tracing-bridge-otel`) so the incoming `traceparent` continues the
  trace instead of starting a new one, `management.tracing.sampling.probability:
  1.0`, the same log pattern, and one filter that validates `X-Request-Id` and
  puts it in the MDC. Calls to other services must go through the
  Spring-autoconfigured `RestClient`/`WebClient` builder — a hand-built client
  propagates nothing — and must forward the same `X-Request-Id`.
- **Log pattern:** `%5p [appName,traceId,spanId,requestId]`, on every line, with
  no filter logging the ids by hand. `spring.reactor.context-propagation: auto`
  is what carries them across Reactor's thread hops.
- **Sampling is 1.0.** At the default 10% nine out of ten requests come out with
  no `traceId`.
- **Never logged:** bodies, tokens, `Authorization`, client secrets.
- **Dev mailbox:** `InterMicroTraceFilter` pushes the last 200 routed calls into
  the Redis list `intermicro:trace` (origin `PERSON`/`MS`/`ANON`, actor,
  destination, status, ms). Development only, fire-and-forget.
- **Metrics:** `/actuator/prometheus` on the management port.
- **API reference for the whole subsystem:** `http://localhost:3000/api/docs/ui`.

### Is my service routed?

Ask the door, with the stack up:

```bash
curl -s http://localhost:8761/eureka/apps | grep -o '<name>[^<]*</name>'
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:3000/api/cursos/anything
#   404 -> not on the allowlist
#   503 -> on the allowlist, no UP instances
#   401 -> routed (no token, which is expected)
```

---

## 10. Two windows worth knowing about

**Session state is cached for 3 seconds.** A revoked token survives that long,
and a freshly issued one can be rejected inside the same window. The cache
exists because the gateway is fail-closed: without it, a brief Redis hiccup
takes the whole platform down. The "unavailable" state is deliberately **not**
cached — caching a Redis failure turns a hiccup into a guaranteed three-second
outage.

**Redis failure is 503, not 401.** Telling somebody whose session is perfectly
fine that it expired, because Redis went down, sends them to re-login for
nothing. Absent key and unreachable Redis are different states and stay
different all the way to the response.

