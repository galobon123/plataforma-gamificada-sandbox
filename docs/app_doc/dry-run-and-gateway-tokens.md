# Dry-run: descarga de repositorios, token gateway y verificacion de versiones

## El error `download rejected: NOT_FOUND — The token gateway returned HTTP 400`

Se arma en dos pasos y ninguno habla de GitHub:

1. `PracticalM2MTokenClient.parse` (`api/.../grading/adapter/github/PracticalM2MTokenClient.java`) lanza
   `PermanentDownloadException("The token gateway returned HTTP " + status)` cuando **el pedido de token de servicio** al Gateway
   (`POST /api/users/public/auth/token`, `client_credentials`) recibe un 4xx que no es 408/429. Ese pedido solo lleva
   `client_id`, `client_secret`, `grant_type`, `scope` y `audience`: **no lleva ningun repositorio**.
2. `TarballDownloader.rejectKindOf` clasifica **toda** `PermanentDownloadException` como `NOT_FOUND`, salvo que traiga una
   `IllegalArgumentException` en la cadena (`INVALID`). `NOT_FOUND` es el balde por defecto, no un 404.
   `PendingJobStep.handleNotDownloaded` lo escribe como `download rejected: <kind> <reason>`.

Los errores del segundo salto (Practical, `POST /api/practical-challenge/workspace/github/installation-tokens`) tienen otro
texto: `Practical returned HTTP <n>` (`PracticalGitHubTokenProvider.failureOf`). Por lo tanto el mensaje observado viene del
servicio **Users**, antes de pedirle nada a Practical, y la hipotesis "la GitHub App no esta instalada en esos repos" **no es
consistente con el codigo**: con la App ausente el error seria de Practical, no de `token gateway`. Una corrida de dry-run
con cualquier repo, aunque sea de la organizacion correcta, fallaria igual.

### Que devuelve 400 en el endpoint de tokens (Users, `TokenController` / `ServiceClientService.issueServiceToken`)

Revisado en `tpi-users` `origin/develop` (refs locales, sin fetch). Todos son `400` con `type: validation`; credenciales invalidas son `401`:

| Condicion | `detail` |
| --- | --- |
| `grant_type` distinto de `client_credentials` | `Unsupported grantType: ...` |
| `scope` vacio | `Missing 'scope'.` |
| `audience` vacia | `Missing 'audience'. ...` |
| el scope no esta en los scopes permitidos del cliente `sandbox-service` | `Scope '<scope>' is not allowed for this client.` |
| el scope no esta en el catalogo emitible `users.scopes.catalog` | `Scope '<scope>' cannot be issued with client_credentials. Issuable scopes: ...` |
| la audiencia declarada no es la del scope en el catalogo | `Declared audience '<a>' does not match scope destination '<b>'.` |

Dato clave: el catalogo por defecto de Users (`users.scopes.catalog`, variable `USERS_SCOPE_CATALOG`) **no contiene**
`practical-challenge.ping.read`, el scope que Sandbox pide por defecto (`PRACTICAL_GITHUB_SCOPE`,
[practical-repository-tokens](practical-repository-tokens.md)); solo trae `assessment.*:practical-challenge-service` y
otros. Si el Users desplegado no lo agrega por entorno y no se lo otorga a `sandbox-service`, el resultado es exactamente
este 400. Es la causa mas probable, pero **no se pudo comprobar sin el entorno**.

Desde esta rama el mensaje incluye el `type` y el `detail` que devuelve el Gateway (acotados, sin caracteres de control y
descartados si citaran el secreto), por ejemplo:

```text
download rejected: NOT_FOUND — The token gateway returned HTTP 400 (type=validation; detail=Scope 'practical-challenge.ping.read' is not allowed for this client.)
```

### Segundo salto: que repos acepta Practical

`RepositoryReadTokenService.mint` (Practical) solo emite el token si el repositorio es un **recurso registrado**: el repo de un
intento aprovisionado, la plantilla de un desafio listo, o un snapshot de regrade/preview; ademas el propietario debe ser la
organizacion configurada para esa cohorte/organizacion (`organizationOrGroup`), y la GitHub App instalada ahi. Cualquier otro
repositorio, incluidos repos personales, responde `403 The repository is not a registered resource authorized for read tokens`
(Sandbox: `Practical returned HTTP 403`). Un 400 de Practical solo significa nombre `owner/name` malformado.

Consecuencia: en produccion (sin token estatico: `app.github.token` se excluye con el perfil `prod`) **un dry-run con repos
personales no puede funcionar**, aunque el 400 de arriba se arregle. Hace falta que source y tests sean repos de la
organizacion donde esta instalada la App y que Practical los tenga registrados.

## Nota para infra (corta)

1. Corregir primero el 400 de Users: confirmar que `practical-challenge.ping.read:practical-challenge-service` esta en
   `USERS_SCOPE_CATALOG` y que el cliente `sandbox-service` lo tiene en sus scopes permitidos.
   Pedir el log de Sandbox tras redeployar esta rama: ahora trae el `detail` exacto.
2. Para el dry-run usar repositorios **de la organizacion donde la GitHub App esta instalada**, registrados en Practical (la
   plantilla de un desafio o un intento); no repos personales. Indicar `owner` de esa organizacion y las rutas
   `source.repo`, `tests.repo`, `tests.path` y los SHA completos de 40 hexadecimales en minuscula.
3. Verificar en Practical que el `organizationOrGroup` de esa cohorte/organizacion coincide con el `owner` de los repos.

## Materiales del dry-run

Exportados en modo lectura desde Practical (no se modifico ese repo) a
`C:\Users\tomyb\AppData\Local\Temp\claude\C--Facultad-TP-Progra-IV-Repos-tpi-sandbox\894ef5f3-d158-405b-ac8e-3a58b689ae7d\scratchpad\dry-run-materials`:

| Plantilla | Origen en Practical | Nota |
| --- | --- | --- |
| `csharp-template/` | `origin/develop:docs/integration/csharp-template` | su `tests/grading.yml` dice `profile: dotnet10-mstest-proposed`; la copia exportada usa `dotnet10-mstest`, el perfil registrado (`csharp-runtime.md`) |
| `java-h2-template/` | `origin/develop:docs/integration/java-h2-template` | ya en `develop` de Practical (#376); `profile: java21-runner` |

Cada plantilla tiene dos partes que van en repos distintos: el **proyecto del ejercicio** (solucion de referencia como `source`)
y los **tests privados** (`tests/` con `grading.yml`). Pasos:

1. En la organizacion de la App, crear dos repos (por ejemplo `dryrun-csharp-source` y `dryrun-csharp-tests`).
2. `source`: contenido de la plantilla **sin** `tests/` y poniendo la solucion correcta (`tests/reference/Solution.cs` en C#,
   `tests/reference/ar/edu/utn/StudentRepository.java` en Java H2) en el lugar del starter (`src/Exercise/Solution.cs`,
   `src/main/java/ar/edu/utn/StudentRepository.java`). Commit y anotar el SHA completo.
3. `tests`: la carpeta `tests/` de la plantilla (con `grading.yml`, `hidden/` o `src/test/...`). Commit, anotar SHA; `tests.path`
   es la carpeta que contiene `grading.yml` (`tests` si queda en la raiz).
4. Registrar ambos repos en Practical como recursos de la organizacion (ver "Segundo salto"). Sin ese paso, 403.
5. Lanzar el dry-run (usuario autenticado, via Gateway):

   ```http
   POST /api/sandbox/executions/dry-run
   {"grading_config": "<contenido de tests/grading.yml>",
    "source": {"repo": "<org>/dryrun-csharp-source", "sha": "<40 hex>"},
    "tests":  {"repo": "<org>/dryrun-csharp-tests", "sha": "<40 hex>", "path": "tests"}}
   ```

   Respuesta `202 {"dry_run_id": ..., "config_sha256": ...}`; consultar `GET /api/sandbox/executions/dry-run/{dry_run_id}`.
6. Esperado: la solucion de referencia obtiene 100 puntos en la suite (C#: `Exercise.Hidden.AdditionTests`; Java:
   `ar.edu.utn.hidden.StudentRepositoryHiddenTest`). El starter con el bug debe fallar los tests visibles, no los de la
   referencia. C# exige el perfil `dotnet10-mstest` activo y un grader-agent con #670; Java H2 exige el runner con el jar de H2
   (#687). Ver la verificacion de versiones.

## Verificar la version desplegada

La version del `pom.xml` no cambia entre despliegues de una misma release, asi que la identidad de un despliegue es el **commit** con el que se construyo la imagen. Las
imagenes del API (`api/Dockerfile`) y del agente (`grader-agent/Dockerfile`) reciben `--build-arg GIT_COMMIT=<sha>` y lo
publican; sin el argumento dicen `unknown`. Quien construye la imagen debe pasarlo:

```bash
docker build --build-arg GIT_COMMIT=$(git rev-parse HEAD) -f grader-agent/Dockerfile -t <agente> .
docker build --build-arg GIT_COMMIT=$(git rev-parse HEAD) -f api/Dockerfile -t <api> .
```

Comando simple para infra, sobre la imagen desplegada (por digest) o el contenedor en ejecucion:

```bash
docker image inspect "<imagen>" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}'   # commit
docker logs <contenedor-del-agente> 2>&1 | grep 'grader-agent: build commit'                                # primera linea al arrancar
curl -s http://<host-interno>:8093/actuator/info                                                          # API: {"image":{"commit":"<sha>"}}
```

El commit se compara con `git merge-base --is-ancestor c354b5c5 <commit>` (H2 en el runner Java, #687) y
`git merge-base --is-ancestor a3a891c2 <commit>` (C#, #670): si ambos devuelven 0, la imagen los incluye. Una imagen anterior a
este cambio, o construida sin el argumento, no trae el dato; en ese caso valen los metodos de respaldo:

```bash
IMG='<referencia del agente por digest>'
cid=$(docker create "$IMG") && docker cp "$cid:/opt/agent/lib/grader-agent.jar" /tmp/grader-agent.jar && docker rm "$cid"
unzip -l /tmp/grader-agent.jar | grep -E 'agent/run/DotnetBundle\.class'    # aparece => incluye #670
```

* El H2 de #687 va en la **imagen del runner Java**, no en el agente (`images/java21-runner`, `VERSION` 1.0.4;
  `images/java21-junit`, 1.2.3, tambien lo copia):

  ```bash
  RUNNER='<imagen del perfil, por digest>'
  docker image inspect "$RUNNER" --format 'profile={{index .Config.Labels "profile"}} version={{index .Config.Labels "version"}}'
  docker run --rm --entrypoint /bin/ls "$RUNNER" /opt/runner/lib   # java21-runner: debe listar h2-2.4.240.jar
  ```

  Confirmar con infra a que imagen apunta cada perfil: el informe dice "java21-junit con la imagen nueva del runner", pero
  `java21-junit` y `java21-runner` son perfiles e imagenes distintos.
* API y agente se despliegan juntos (`runner-images-release.md`, paso 4.1): un agente anterior rechaza el `kind` nuevo.
