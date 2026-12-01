# Plataforma Gamificada · Sandbox de evaluación

> Copia para portafolio del microservicio `sandbox-service` del **Trabajo Práctico Integrador 2026**
> (Programación IV + Metodología de Sistemas II, Tecnicatura Universitaria en Programación, UTN FRC).
> El repositorio original es privado de la organización de la cátedra. Esta copia es un snapshot
> sin historial, con la infraestructura interna y los datos personales reemplazados por placeholders.

Repos relacionados de la misma plataforma:
[community](https://github.com/galobon123/plataforma-gamificada-community) ·
[frontend](https://github.com/galobon123/plataforma-gamificada-frontend)

---

## Qué es la plataforma

Una plataforma web de aprendizaje gamificado para la tecnicatura: los alumnos resuelven desafíos
teóricos y prácticos, ganan XP y monedas, suben en un ranking, avanzan por un roadmap y participan
en una comunidad por cohorte. La construyeron en paralelo muchos equipos de alumnos, cada uno dueño
de un microservicio (Spring Boot + PostgreSQL + Kafka detrás de un API Gateway con Eureka) y de su
parte del frontend Angular compartido.

## Qué hace este microservicio

El **sandbox** corrige el código que entrega un alumno en un desafío práctico. Recibe un intento,
descarga el código del repositorio del alumno, lo compila y lo prueba dentro de un **contenedor
efímero y aislado**, y publica el resultado (tests pasados, fallados, salida, métricas) para que el
servicio de desafíos prácticos asigne el puntaje.

```mermaid
flowchart LR
  PC["Desafíos prácticos"] -->|POST /api/sandbox/executions| GW["API Gateway"]
  GW --> API["api (sandbox-service)"]
  API -->|despacha el job| CI["GitHub Actions / Jenkins"]
  CI --> AG["grader-agent"]
  AG -->|descarga el tarball del intento| GH["GitHub"]
  AG -->|corre en contenedor efímero| RUN["runner + imagen del lenguaje"]
  AG -->|reporta el resultado| API
  API -->|ExecutionCompleted| K{{"Kafka"}}
  K --> PC
```

| Módulo | Responsabilidad |
|---|---|
| `api` | Servicio Spring Boot: API REST, persistencia (PostgreSQL + Flyway), coordinación de la corrección, outbox de eventos a Kafka, seguridad (OIDC de GitHub Actions, token por job para Jenkins) |
| `grader-agent` | Agente que corre en el CI: toma un job, descarga el código, lo ejecuta en el runner y devuelve el resultado a la API |
| `runner` | Ejecutor que compila y corre el código dentro del contenedor, con límites de tiempo, memoria y tamaño |
| `messaging-common` | Contratos de mensajería compartidos entre módulos |
| `images/`, `bundles/` | Imágenes por lenguaje y perfil de evaluación: `java21-junit`, `java21-spring`, `java21-pmd`, `java21-checkstyle`, `node22-vitest`, `dotnet10-mstest`, `sql-h2` |

**Stack:** Java 21, Spring Boot 4, PostgreSQL, Flyway, Kafka, Docker, Testcontainers, GitHub Actions
(OIDC), Jenkins, Maven con Checkstyle, PMD y JaCoCo.

## Mi participación

Trabajé en el equipo del sandbox, con **58 commits** en `main`. Lo principal:

**Descarga del código del alumno desde GitHub (HU-1.2)**
- Diseñé los puertos `GitHubContentsClient` y `GitHubTokenProvider` y el cliente HTTP que baja el
  tarball del repositorio, con un **tope de tamaño aplicado sobre el stream reactivo**, un timeout
  del cuerpo completo y el header `Accept` correcto en los dos saltos de la redirección.
- Armé un **mapa de errores como capa de decisión pura**: cada fallo de GitHub (404, 401, rate limit,
  repo inválido) se traduce a una excepción de dominio, distinguiendo errores transitorios de
  definitivos.
- Agregué **backoff configurable** para los reintentos de descarga, con validación de la configuración
  (rechaza multiplicadores menores a 1 y `NaN`).
- Implementé la **retención de tarballs** de los jobs de corrección (`retention_until`) con un
  barrido que drena el backlog.

**Salud y observabilidad del servicio (T-09)**
- Probes de **liveness y readiness** del actuator, con un indicador del catálogo de perfiles que
  distingue un servicio saturado (cola llena) de uno roto.
- Una **sonda canaria**: un job de corrección fijo de `java21-junit` que el servicio se manda a sí
  mismo cada cierto tiempo para comprobar la cadena completa. Incluye una identidad reservada que el
  borde HTTP rechaza, un monitor con scheduler, el puerto de persistencia del barrido y la exclusión
  del evento de plataforma en el outbox. Lo cubrí con tests de integración contra la base real.

**Seguridad de la base de datos (T-05, T-10)**
- Un usuario de base con permisos mínimos para el worker, que solo puede insertar en el outbox.

**Demo E2E y calidad**
- Runbook y batería de conformidad de la corrida end-to-end (HU-5.4), corrección del conteo de
  fallos en las estadísticas de desafíos y ajustes de memoria de la JVM (exit-on-OOM).

## Cómo correrlo

```bash
cp .compose/.env.example .compose/.env   # definir al menos POSTGRES_PASSWORD
docker compose -f .compose/docker-compose.yml up -d
./mvnw -B clean verify
```

Los tests de integración usan Testcontainers y necesitan Docker. Algunos tests de `runner` y
`grader-agent` dependen de permisos de Linux: corré el `verify` completo en Linux o WSL. La corrección
real contra GitHub o Jenkins necesita credenciales que no se incluyen en este repo.

## Documentación

- [README original del equipo](docs/README-original.md)
- [Arquitectura y decisiones](doc-sandbox/arquitectura/README.md)
- [Contrato de la API](doc-sandbox/arquitectura/06-api.md) y [OpenAPI](doc-sandbox/arquitectura/06-api.openapi.yaml)
- [Contrato de eventos (AsyncAPI)](doc-sandbox/arquitectura/events.asyncapi.yaml)
- [Comandos de Maven y calidad](COMMANDS.md)

## Créditos

El sandbox fue un trabajo colectivo de varios equipos de alumnos y de la cátedra de la UTN FRC. Esta
copia solo busca mostrar mi aporte. El código pertenece a sus autores.
