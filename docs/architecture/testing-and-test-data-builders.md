# Guía de Infraestructura de Testing y Test Data Builders

Este documento describe la arquitectura, decisiones de diseño y patrones de implementación introducidos para robustecer el arnés de pruebas del microservicio `tpi-sandbox`.

---

## 1. Motivación y Problemática Previa

En sistemas con dominios complejos como `tpi-sandbox`, los flujos de trabajo involucran agregados con múltiples restricciones de invariantes y entidades con más de una docena de columnas en base de datos (`grading_jobs`, `executions`, `outbox_messages`).

### Problemas Detectados:
1. **Proliferación de Fixtures Repetitivos**: Varias suites de pruebas tendían a redefinir objetos mockeados o secuencias manuales de transición de estado, duplicando código boilerplate y volviendo los tests frágiles ante cambios de esquema (e.g. adición de columnas como `claimed_run_attempt` o `workflow_run_id`).
2. **Encadenamiento Verboso de Transiciones**: Para probar componentes que interactúan con entidades en estados avanzados (`RUNNING`, `COMPLETED`), cada test debía crear la entidad en `PENDING` y aplicar manualmente cada método mutador (`markDispatched`, `claim`, `acceptResult`).
3. **Ausencia de Guardas Arquitectónicas Automatizadas**: La adhesión a los límites de la arquitectura hexagonal dependía exclusivamente de revisiones humanas propensas a errores.

---

## 2. El Patrón Test Data Builder (Object Mother)

Para solucionar estos desafíos se implementó una jerarquía unificada de **Test Data Builders** en el paquete `ar.edu.utn.frc.tup.p4.testbuilder`, orquestada a través del punto de entrada estático `TestBuilders`.

### Principios de Diseño:
- **Defaults Sensibles y Válidos**: Cada builder inicializa el objeto con valores conformes a las restricciones del esquema de base de datos y validaciones de dominio (e.g., SHA-1 de 40 caracteres, UUIDs válidos, repositorios `owner/name`).
- **Encadenamiento Fluido (Fluent Interface)**: Cada mutador retorna la misma instancia del builder (`return this`), permitiendo modificar selectivamente solo las propiedades relevantes para el caso de prueba particular.
- **Presets de Estado Semánticos**: Constructores estáticos directos como `aDispatchedJob()`, `aRunningJob()`, `aCompletedJob()` o `aCompletedEntity()` para saltar directamente al estado objetivo respetando las invariantes reales del modelo.
- **Setters cuando existen, reflexión cuando no**: Los builders de entidades JPA usan los setters públicos que la entidad ya expone (por ejemplo, los `@Setter` de `ExecutionEntity`) y recurren a `ReflectionTestUtils` solo para los campos sin setter (como `jobId` o `state` en `GradingJobEntity`, o `createdAt` en `ExecutionEntity`), sin modificar el código de producción.

### Ejemplo de Uso Comparativo:

```java
// Enfoque manual: la entidad solo expone la fábrica pending(...), el resto requiere reflexión
GradingJobEntity job = GradingJobEntity.pending(executionId, "attempt-1", "java21-junit5", inputs);
ReflectionTestUtils.setField(job, "jobId", 101L);
ReflectionTestUtils.setField(job, "state", "RUNNING");
ReflectionTestUtils.setField(job, "claimedRunId", "run-ci-1234");
ReflectionTestUtils.setField(job, "claimedRunAttempt", 1);

// Enfoque con TestDataBuilder fluido y semántico
GradingJobEntity job = TestBuilders.aGradingJobEntity()
    .withJobId(101L)
    .withExecutionId(executionId)
    .withState("RUNNING")
    .withClaim("run-ci-1234", 1)
    .build();
```

---

## 3. Arquitectura de Guardas Estáticas con ArchUnit

Para salvaguardar las fronteras arquitectónicas esenciales del sistema, se incorporaron reglas automáticas en `ArchitectureTest`:

### 3.1. Reglas Consolidadas en `ArchitectureTest`:
- **R7 (Aislamiento de Dominio)**: El modelo de dominio (`..domain..`) no depende de la capa de casos de uso (`..usecase..`).
- **R8 (Contratos de Puertos)**: Las clases declaradas bajo `..domain.port..` son estrictamente interfaces, salvo las excepciones (subtipos de `Throwable`) que los puertos declaran.
- **R9 (Desacoplamiento Web)**: Ni el dominio (`..domain..`) ni los casos de uso (`..usecase..`) dependen de abstracciones de servlets (`jakarta.servlet..`).

---

## 4. Cobertura y Métricas de Calidad

Cada builder está cubierto por una suite `*TestBuilderTest`: los builders de entidades JPA se prueban junto a su modelo de dominio (`GradingJobEntityTestBuilder` en `GradingJobTestBuilderTest`, `ExecutionEntityTestBuilder` en `ExecutionTestBuilderTest`) y los componentes del manifiesto (`ManifestLimits`, `ManifestMaterial`, `ManifestSuite`, `RunnerSpec`) en `ManifestComponentsTestBuilderTest`. Todas las suites agregadas cumplen con los estándares de calidad del proyecto:
- **0 Violaciones de Checkstyle** con el conjunto de reglas institucional de la UTN-FRC.
- **0 Violaciones de PMD 7.7.0**.
- **100% de Pruebas Verificadas y Pasadas** en JUnit 5 sobre H2 (perfil `test`).
