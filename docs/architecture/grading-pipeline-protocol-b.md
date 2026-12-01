# Protocolo B — Especificación Técnica de Corrección y Despacho

> **Referencia Canónica:** Para el desglose oficial de tareas e historias de usuario de este contrato, consultar [desglose-sprint-specs/E3-agente-y-modulo-correccion.md](../../desglose-sprint-specs/E3-agente-y-modulo-correccion.md).

Este documento detalla el ciclo de vida, los contratos de comunicación y las garantías de confiabilidad implementadas en el pipeline de evaluación automatizada (`tpi-sandbox`).


---

## 1. Visión General del Pipeline

El pipeline de corrección opera desacoplado del usuario final a través de un esquema asíncrono basado en trabajos de evaluación (`GradingJob`) y agentes de ejecución remota (runners de GitHub Actions o agentes de corrección locales).

```mermaid
sequenceDiagram
    autonumber
    actor Alumno
    participant Gateway as API Gateway (G05)
    participant Sandbox as Sandbox API (G08)
    participant Runner as Grader Runner / CI
    participant Kafka as Apache Kafka

    Alumno->>Gateway: Entrega de código (commit sha)
    Gateway->>Sandbox: POST /api/sandbox/executions
    Note over Sandbox: Valida cuota, almacena Execution (QUEUED)
    Sandbox-->>Gateway: 202 Accepted (execution_id)

    loop Coordinator Daemon
        Sandbox->>Runner: Dispatch workflow (job_id, run_lease)
    end

    Runner->>Sandbox: GET /api/sandbox/public/grading-jobs/{id}/manifest (OIDC Bearer)
    Sandbox-->>Runner: 200 OK (Protocol-B Manifest)

    Runner->>Sandbox: GET /api/sandbox/public/grading-jobs/{id}/source.tar
    Sandbox-->>Runner: 200 OK (Tarball alumno)

    Runner->>Sandbox: GET /api/sandbox/public/grading-jobs/{id}/tests.tar
    Sandbox-->>Runner: 200 OK (Tarball tests privados)

    Note over Runner: Ejecución aislada en cgroups (CPU, RAM, PID limits)

    Runner->>Sandbox: POST /api/sandbox/public/grading-jobs/{id}/result (OIDC Bearer)
    Sandbox-->>Runner: 204 No Content (Idempotente)

    Note over Sandbox: Transacción atómica: actualiza DB e inserta Outbox
    Sandbox->>Kafka: Outbox Relay emite ExecutionCompleted
```

---

## 2. Contrato del Manifiesto Protocol-B

El endpoint `GET /api/sandbox/public/grading-jobs/{id}/manifest` devuelve la configuración inmutable que gobierna la ejecución del contenedor de corrección:

```json
{
  "schema_version": 1,
  "job_id": "42",
  "runner": {
    "image": "ghcr.io/utn-tup-p4/runners/java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d",
    "limits": {
      "cpus": 2.0,
      "memory_mb": 1024,
      "pids": 256,
      "timeout_sec": 120,
      "max_result_bytes": 1048576,
      "max_tarball_bytes": 10485760
    }
  },
  "material": {
    "source": "/grading-jobs/42/source.tar",
    "tests": "/grading-jobs/42/tests.tar",
    "tests_path": "template/tests/generated"
  },
  "overlay": "TESTS_OVERRIDE_SOURCE",
  "suites": [
    {
      "id": "basicos",
      "classes": ["ej4.BasicTest"],
      "timeout_seconds": 60
    }
  ],
  "result": "/grading-jobs/42/result"
}
```

### Invariantes Clave del Manifiesto:
1. **Fijación por Digest Criptográfico (`@sha256:..`)**: Queda terminantemente prohibido el uso de tags mutables (`:latest`, `:v1`). Cada runner debe declarar su digest inmutable de 64 caracteres para impedir ataques de sustitución de imagen.
2. **Límites de Cgroup Estrictos**:
   - `cpus`: Cuota asignada en fracciones de núcleo.
   - `memory_mb`: Límite superior de memoria física. Si el código del alumno excede este umbral, el OOM-killer del kernel termina el proceso sin afectar al host.
   - `pids`: Límite máximo de procesos/hilos para prevenir fork-bombs.
   - `max_tarball_bytes`: Restricción estricta de tamaño (típicamente 10MB, nunca más de 50 MiB: es lo que el agente extrae del código del alumno) para evitar ataques de denegación de servicio por agotamiento de almacenamiento.
3. **Prefijo Canónico de Rutas**: Las URLs relativas de `material.source`, `material.tests` y `result` deben comenzar obligatoriamente con `/grading-jobs/{job_id}/`. Cualquier desvío es rechazado en tiempo de serialización.

### Manifiesto y resultado de una composición (`schema_version: 2`)

Un job cuyas entradas persistidas traen una composición (`tests/composition-evaluation.json` más `suite_to_component`
en `grading.yml`, ver `docs/app_doc/composition-contract-foundation.md`) recibe un manifiesto versión 2: el mismo
documento con `components: [{"component_id"}]`, `selected_components: [...]` y `component_id` en cada suite. Solo se
entrega a un agente que envía `X-Agent-Capabilities: composition-v2` y si el despliegue tiene
`sandbox.composition.enabled=true`; si no, `409 SANDBOX_MANIFEST_VERSION_UNSUPPORTED` y el job queda sin reclamar.
El agente responde con `schema_version: 2` en la raíz del resultado y `component_id` en cada suite; la API lo
contrasta estrictamente con el plan y nunca lo puntúa como v1. Los puntos siguen saliendo solo de `grading.yml`.

---

## 3. Seguridad y Autenticación Criptográfica OIDC

La comunicación entre el agente de corrección (GitHub Actions runner) y la API de Sandbox está asegurada mediante tokens **OpenID Connect (OIDC)** emitidos por GitHub:
- El token JWT es validado criptográficamente contra las claves públicas (JWKS) del proveedor de identidad de GitHub.
- Se mantiene un caché en memoria con invalidación TTL y refresco automático ante rotación de claves (`kid`).
- El claim `run_id` y `run_attempt` se contrastan contra el agregado `GradingJob` para garantizar que únicamente el runner autorizado que reclama el trabajo pueda enviar resultados (protección anti-tampering y anti-replay).

---

## 4. Idempotencia y Publicación Confiable Outbox

### 4.1. Idempotencia en la Recepción de Resultados
El callback `POST /api/sandbox/public/grading-jobs/{id}/result` es estrictamente idempotente:
- Si un runner reintenta el callback por fallas transitorias de red, la API verifica el estado del agregado: si ya se encuentra en `COMPLETED` con el mismo `run_id`, retorna `204 No Content` inmediatamente sin recalcular puntajes ni duplicar mensajes.
- Si el trabajo no está `RUNNING` para el `run_id` que entrega (otro runner lo reclamó, ya no está en curso, o el trabajo no existe), la llamada es rechazada con `409 CONFLICT` y código `SANDBOX_STALE_CLAIM` (`StaleClaimException`). Un trabajo inexistente responde igual que uno de otro runner: esta ruta da una sola respuesta para "el trabajo no corre para este `run_id`", exista o no (el manifiesto sí distingue `404` de `409`). `JobAlreadyClaimedException` (`SANDBOX_JOB_ALREADY_CLAIMED`) corresponde al reclamo del trabajo, no a la entrega del resultado.

### 4.2. Patrón Transactional Outbox
Para evitar el problema de consistencia eventual entre la base de datos relacional y el broker Kafka (escritura dual sin transaccionalidad distribuida):
1. La actualización del estado de la ejecución a `COMPLETED` y la inserción del evento en la tabla `outbox_messages` ocurren dentro de la **misma transacción ACID de PostgreSQL**.
2. Un proceso demonio en segundo plano (`OutboxRelay`) sondea periódicamente los mensajes en estado `PENDING`.
3. Tras recibir la confirmación de recepción (publisher ack) de Apache Kafka, marca la fila como `published_at = CURRENT_TIMESTAMP`, garantizando entrega *at-least-once*.
