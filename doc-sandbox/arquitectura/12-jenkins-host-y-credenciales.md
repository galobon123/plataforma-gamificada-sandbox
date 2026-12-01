# 12 · Jenkins: dónde corre, quién lo opera y cómo se guardan las credenciales

> Cierra HU-5.6-T1. Jenkins es el CI de respaldo; GitHub Actions sigue siendo el principal
> (`desglose-sprint-specs/E5-actions-y-bateria.md`, HU-5.6). Esta nota junta lo ya decidido y marca lo que
> sigue abierto. No agrega decisiones nuevas.

## 1. Dónde corre

- **En el mismo host que el Sandbox** (decisión 9), como un proyecto de compose aparte: `sandbox-jenkins`,
  archivo `.compose/docker-compose.jenkins.yml` (HU-5.6-T12, PR #329).
- Solo el controlador, con `numExecutors: 0`. Los agentes, el proxy del socket y la red separada son HU-5.7.
- Se publica en `127.0.0.1:8081` por defecto. El puerto 50000 no se publica. Jenkins no se une a
  `sandbox-public`, `sandbox-internal` ni a la red de `mesh`.
- Con ese valor por defecto Jenkins queda aislado y la `api` **no** lo alcanza: `host.docker.internal`
  (`host-gateway`) apunta a la IP del puente del host, no a loopback. Para que la `api` lo use hay que poner
  `JENKINS_PUBLISH_ADDR` en la IP de ese puente (por ejemplo `172.17.0.1`; ver `docker network inspect bridge`).
  Es lo que dice `.compose/docker-compose.jenkins.yml`.
- Riesgos de sumar Jenkins: plugins con CVE y bypass del sandbox de Groovy
  (`08-decision-repo-y-jenkins.md` §5). El consumo real de RAM no está medido; la spec fija `mem_limit: 1g`.

## 2. Quién lo opera

- **Código y configuración:** G08 (Sandbox). El job `grade` y la configuración (JCasC y Job DSL) viven en el
  repo privado de la plataforma (decisión 10), no en `tpi-sandbox`. Lo que se edite en la UI se pierde al
  reiniciar.
- **Operación del host:** el mismo que opera el Sandbox. La documentación operativa es HU-5.7-T4.
- **Pendiente de confirmar con la cátedra y DevOps:** si el host de producción es el mismo que el del
  desarrollo y quién tiene acceso de administración. No hay respuesta escrita todavía.

## 3. Credenciales

| Credencial | Quién la usa | Cómo se guarda |
|---|---|---|
| `admin-password` | operador | secreto de compose (`/run/secrets`), leído por JCasC |
| `platform-repo-deploy-key` | Jenkins, para leer el repo privado | secreto de compose; credencial `platform-repo-read` de solo lectura |
| `dispatcher-password` | usuario `sandbox-dispatcher` | secreto de compose |
| Token de API de `sandbox-dispatcher` | la `api` del Sandbox (`JENKINS_API_TOKEN`) | se genera una vez desde la UI; se carga como variable del lado del Sandbox |
| Token por job (`GRADER_JOB_TOKEN`) | el agente que corre en Jenkins | lo emite la `api` por job y lo pasa como parámetro enmascarado; no llega al contenedor del runner |

- Nada se escribe en variables de entorno de Jenkins ni en la imagen. `docker inspect` no debe mostrar secretos.
- `sandbox-dispatcher` tiene cuatro permisos: `Overall/Read`, `Job/Read`, `Job/Build` y `Job/Cancel`. Los
  anónimos no tienen ninguno.
- El token de servicio de la plataforma (HU-5.6-T4 y T5) quedó reemplazado por el token por job
  (HU-5.6-T9 y T10).

## 4. Abierto

1. Confirmar con la cátedra y DevOps el host de producción y quién administra Jenkins.
2. Confirmar con el dueño del repo privado de la plataforma la estructura de `jenkins/casc/`.
3. Cancelar HU-5.6-T4 y T5 en Taiga, de acuerdo con Jero.
