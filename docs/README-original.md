# TPI Sandbox

Servicio de evaluación y ejecución aislada del TPI 2026 de Programación IV y
Metodología de Sistemas II (Tecnicatura Universitaria en Programación, UTN FRC).
Recibe el código de un intento, lo despacha a CI, lo corrige en un contenedor aislado
y publica el resultado.

## Módulos

| Módulo | Qué es |
|---|---|
| `api` | Servicio Spring Boot: API REST, persistencia (PostgreSQL + Flyway), coordinador de corrección y eventos |
| `runner` | Ejecutor que compila y corre el código del intento dentro del contenedor |
| `grader-agent` | Agente que toma un job, descarga el código, lo corre y devuelve el resultado a la API |
| `messaging-common` | Contratos de mensajería compartidos entre módulos |

## Cómo correrlo en local

1. Crear `.compose/.env` con al menos `POSTGRES_PASSWORD` (el compose lo exige).
2. Levantar la base y el resto de los servicios definidos en `.compose/docker-compose.yml`:

   ```bash
   docker compose -f .compose/docker-compose.yml up -d
   ```

3. Compilar y validar con el wrapper de Maven (los comandos de calidad están en [COMMANDS.md](COMMANDS.md)):

   ```bash
   ./mvnw -B clean verify
   ```

## Puertos

| Puerto | Uso |
|---|---|
| `8092` | API de negocio (`SERVER_PORT`) |
| `8093` | Gestión y salud (`MANAGEMENT_PORT`) |

## Documentación

- [Arquitectura](doc-sandbox/arquitectura/README.md): índice y tabla de decisiones.
- [Contrato de la API](doc-sandbox/arquitectura/06-api.md) y su [OpenAPI](doc-sandbox/arquitectura/06-api.openapi.yaml).
- [Contrato de eventos](doc-sandbox/arquitectura/events.asyncapi.yaml) (AsyncAPI).
- [Tokens de repositorio de Practical](docs/app_doc/practical-repository-tokens.md): M2M, grants y límites.
- [Runtime de C#](docs/app_doc/csharp-runtime.md): perfil `dotnet10-mstest`, contrato y activación.
- [Agregar un lenguaje](docs/app_doc/agregar-un-lenguaje.md): checklist de imagen, `runner.sh`, registro y tests.
- [Multi-organización](docs/app_doc/multi-organization.md): header obligatorio, modos, eventos, migraciones y despliegue.
- [Contrato de composición](docs/app_doc/composition-contract-foundation.md): manifiesto y resultado v2, plan desde las
  entradas persistidas, negociación con el agente y flag `sandbox.composition.enabled` (apagado por defecto).
- [COMMANDS.md](COMMANDS.md): comandos de Maven, calidad y cobertura.

## Tests

Los tests de integración usan Testcontainers y requieren Docker en ejecución.
Algunos tests de `runner` y `grader-agent` dependen de grupos de procesos y permisos
de Linux: en otros sistemas se omiten, así que corré el `verify` completo en Linux
(o WSL) antes de dar por bueno el resultado. Los comandos están en [COMMANDS.md](COMMANDS.md).
