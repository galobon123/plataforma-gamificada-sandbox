# 13 · Estrategia de Migración a Producción: Pipeline de Ejecución, Imágenes de Contenedor y Cuotas de CI

> **Módulo:** Sandbox / Runtime de Corrección Automatizada (Grupo 08)  
> **Estado:** Documento de Arquitectura y Procedimiento Operativo Aprobado  
> **Fecha:** Octubre 2026  
> **Autores / Referentes:** Equipo de Arquitectura de Sandbox (TPI 2026)  
> **Destinatarios:** Cátedra de Programación IV y Metodología de Sistemas II, Administradores de Infraestructura de UTN FRC, Equipos de Backend y Frontend  

---

## 1. Resumen Ejecutivo y Motivación

El microservicio de **Sandbox** (`tpi-sandbox`) implementa un motor de ejecución y evaluación segura para código de estudiantes y pruebas automatizadas (Java 21, Vitest/Node, .NET, PMD, Checkstyle). 

Durante la etapa de desarrollo y primeras pruebas de integración, la ejecución de las pruebas se delegó a **GitHub Actions** mediante un repositorio privado alojado en la cuenta personal de un integrante del equipo (`usuario-demo/tpi-grading-pipeline`). Asimismo, las imágenes de ejecución (`ms-sandbox-grader-agent`, `ms-sandbox-java21-runner`, `node22-vitest`) fueron publicadas en el registro de contenedores personal de dicha cuenta (`ghcr.io/lautarogperez/...`).

Este esquema experimental permitió validar el protocolo de corrección de punta a punta, pero evidenció **cuellos de botella críticos que impiden su uso en un entorno productivo real**:

1. **Agotamiento de Minutos de CI:** Las cuentas gratuitas personales de GitHub disponen de un cupo estricto de **2.000 minutos mensuales** para repositorios privados. Una batería de pruebas o una entrega masiva de 50 estudiantes puede consumir ese límite en pocas jornadas. Al agotarse los minutos, GitHub Actions rechaza el despacho con código HTTP `204`, pero el trabajo se aborta en 2 segundos sin ejecutar el contenedor, dejando al Sandbox a la espera del manifiesto hasta el timeout.
2. **Acoplamiento a una Cuenta Personal:** La infraestructura institucional no puede depender de la cuenta de un estudiante, tanto por motivos de gobernanza como por cuotas de facturación, rotación de claves privadas y límites de transferencia de red en GitHub Packages (GHCR).
3. **Latencia Innecesaria:** Levantar una máquina virtual limpia en GitHub Actions (`ubuntu-24.04`), autenticarse en el registro y descargar las imágenes por digest toma entre **45 y 65 segundos** por entrega, provocando colas de espera en los estudiantes.

### El Objetivo de este Documento

Este documento establece la **estrategia integral y definitiva de arquitectura para producción**, resolviendo:
* El almacenamiento y distribución eficiente de imágenes de contenedor a **costo cero**.
* La conmutación del motor de ejecución hacia **Jenkins local en el servidor de la facultad (`servidor-facultad`)**, logrando ejecuciones en **3 a 5 segundos** y **minutos ilimitados**.
* El mantenimiento de GitHub Actions como **respaldo secundario automático** mediante la tramitación institucional del **GitHub Campus Program** (50.000 minutos mensuales gratuitos).
* La explicación formal de por qué se descartaron alternativas como "crear un repositorio de pipeline por cada curso" o "hacer público el repositorio de corrección".
* La guía paso a paso con los comandos exactos y la matriz de contactos para materializar el cambio.

---

## 2. Diagnóstico del Estado Actual y Flujo de Ejecución

### 2.1 Arquitectura del Sandbox y el Puerto `GradingPipeline`

Una de las grandes fortalezas del diseño de Sandbox es que el núcleo del dominio **nunca estuvo acoplado rígidamente a GitHub Actions**. Desde el sprint 2 se formalizó el puerto desacoplado `GradingPipeline`:

```
                                 POST /executions
                                        │
                                        ▼
                                  ┌───────────┐
                                  │  Sandbox  │
                                  │  Core API │
                                  └─────┬─────┘
                                        │
                                        ▼
                             ┌─────────────────────┐
                             │   PipelineRouter    │
                             └──────────┬──────────┘
                                        │
                   ┌────────────────────┴────────────────────┐
                   ▼                                         ▼
         ┌───────────────────┐                     ┌───────────────────┐
         │ GitHubActions     │                     │   JenkinsGrader   │
         │ Grader            │                     │                   │
         └─────────┬─────────┘                     └─────────┬─────────┘
                   │                                         │
                   ▼                                         ▼
          GitHub Actions VM                         Jenkins Agent Pod
       (usuario-demo/... [GHA])                 (servidor-facultad [Local])
                   │                                         │
                   └────────────────────┬────────────────────┘
                                        ▼
                           ┌─────────────────────────┐
                           │      grader-agent       │
                           │ 1. GET /manifest        │
                           │ 2. GET /tarballs        │
                           │ 3. docker run --net none│
                           │ 4. POST /result         │
                           └─────────────────────────┘
```

El contrato opera en dos niveles:
1. **Contrato de Puerto Interno (`GradingPipeline`):** Define únicamente el método `dispatch(GradingJob job)` y `cancel(GradingJobId jobId)`. El CI recibe única y exclusivamente un `job_id` numérico opaco. Ni el repositorio del alumno, ni las credenciales, ni los tests ocultos viajan por el parámetro del CI.
2. **Contrato del Agente (`grader-agent`):** El programa que corre dentro del CI es idéntico tanto en GitHub Actions como en Jenkins. Es un binario Java empaquetado en una imagen de contenedor que solicita el manifiesto a la API de Sandbox, descarga los archivos de código y pruebas, lanza el runner correspondiente (`java21-runner`, `node22-vitest`) en un contenedor Docker aislado (`--network none`, `--read-only`, límites de RAM y CPU), analiza los reportes (JUnit, Vitest) y envía el resultado JSON normalizado a `POST /grading-jobs/{id}/result`.

### 2.2 Problemas Evidenciados en la Operación Actual

| Componente | Configuración Actual | Problema Técnico Detectado |
|---|---|---|
| **Repositorio de Workflow** | `usuario-demo/tpi-grading-pipeline` | Vive en cuenta personal gratuita. Al superar 2.000 minutos mensuales, Actions corta la ejecución. No hay control institucional ni CODEOWNERS docentes. |
| **Imágenes en GHCR** | `ghcr.io/lautarogperez/ms-sandbox-grader-agent`<br>`ghcr.io/lautarogperez/ms-sandbox-java21-runner`<br>`ghcr.io/lautarogperez/node22-vitest` | Atadas a usuario individual. Si el paquete es privado, requiere que el runner haga `docker login` con un PAT con permisos de lectura. Si el token vence, las corridas fallan con `ImagePullBackOff`. |
| **Target en Base de Datos** | Fila `pipeline_target` con `is_default = true` apuntando a GitHub Actions | Todo trabajo que no tiene un destino explícito intenta disparar el workflow de GitHub Actions, saturando los minutos. |
| **Servidor Físico Disponible** | Servidor `servidor-facultad` (Ubuntu 24.04, Tailscale `100.64.0.1`) | El servidor ya tiene desplegado el controlador de Jenkins (`sandbox-jenkins-*`) y los proxies Docker, pero no está configurado como target primario. |

---

## 3. Análisis de Opciones y Alternativas Descartadas

Antes de definir la solución final, se evaluaron rigurosamente las opciones técnicas planteadas por el equipo y la cátedra. Es fundamental documentar por qué ciertas alternativas atractivas en primera instancia resultan inviables o contraproducentes.

---

### 3.1 Alternativa Descartada: Crear un Repositorio de Pipeline por cada Curso

**La propuesta:**  
Cuando un profesor crea un curso o cohorte en la plataforma, crear automáticamente un repositorio privado de GitHub dedicado exclusivamente a ese curso, clonando allí el `grade.yml` para que las ejecuciones de ese curso consuman los minutos de ese repositorio.

**Por qué fue DESCARTADA (Razones Técnicas y Arquitectónicas):**

1. **Inviabilidad en la API de GitHub:**  
   GitHub **no permite crear organizaciones mediante la API REST pública**. La creación de una organización exige interacción humana en el navegador (`github.com/account/organizations/new`), a menos que se disponga de planes Enterprise corporativos con SCIM habilitado. El código de `tpi-course` ([`CourseGitConfigService.java`](file:///home/jeronimo-guemberena/Escritorio/tpi-course/src/main/java/ar/edu/utn/frc/tup/p4/services/courseCohort/CourseGitConfigService.java#L118-L129)) únicamente recibe y guarda el nombre de una organización preexistente que el docente ya creó a mano e integró con la GitHub App `aulaquest-bot`.
2. **La cuota de minutos es por Organización, no por Repositorio:**  
   En las políticas de facturación de GitHub, el cupo de 2.000 minutos mensuales se asigna a nivel de **cuenta/organización**. Si dentro de una organización gratuita se crean 10 repositorios privados distintos, todos ellos comparten la misma bolsa de 2.000 minutos. Dividir el workflow en varios repositorios dentro de la misma organización no añade un solo minuto de cómputo.
3. **Dispersión de Infraestructura (Configuration Drift):**  
   Si la plataforma tuviese 20 cursos activos, existirían 20 repositorios privados alojando 20 copias idénticas de `grade.yml`. Cada vez que el equipo de Sandbox actualice el `grader-agent`, modifique un timeout, añada soporte para C# o corrija una vulnerabilidad en un script supervisor, habría que sincronizar y pushear cambios a 20 repositorios distintos. Esto rompe el principio DRY y el principio de Fuente Única de Verdad (Single Source of Truth).
4. **Acoplamiento de Dominios:**  
   El dominio de `tpi-course` y `tpi-practical-challenge` modela la gestión pedagógica: cursos, alumnos, entregas y plantillas de código. El pipeline de evaluación es infraestructura transversal de ejecución. Mezclar la infraestructura del evaluador con el ciclo de vida de los cursos viola la arquitectura hexagonal y la segregación de responsabilidades.

---

### 3.2 Alternativa Descartada: Hacer Público el Repositorio de Pipeline

**La propuesta:**  
En GitHub, **los repositorios públicos disponen de minutos ilimitados y gratuitos de GitHub Actions**. Por ende, si `tpi-grading-pipeline` se hiciese público, el problema de los minutos desaparecería inmediatamente a costo cero.

**Por qué fue DESCARTADA (Riesgos de Seguridad y Confidencialidad):**

1. **Exposición Pública de Historial de Ejecuciones y Logs:**  
   En cualquier repositorio público de GitHub, la pestaña *Actions* y los logs detallados de consola (`stdout`, `stderr`) de cada `workflow_run` son accesibles para cualquier persona en internet. Si un estudiante ejecuta una prueba o comete un error, el log completo de compilación, trazas de error y posibles mensajes de aserción quedarían indexados y visibles públicamente.
2. **Filtración de Tests Ocultos:**  
   Aunque el código del test oculto no vive en el repositorio del pipeline (viaja como tarball cifrado/autenticado desde Sandbox), si una prueba falla y el runner emite una aserción detallada (por ejemplo: `AssertionError: expected <42> but was <10> in HiddenSecurityTest.java`), dicha información quedaría expuesta en los logs públicos, arruinando el secreto de la evaluación para los demás alumnos de la cohorte.
3. **Privacidad del Alumno:**  
   Vulnera normas básicas de protección de datos académicos al exponer públicamente cuándo un estudiante entrega, qué fallos tiene y cuántas veces intentó resolver el examen.

---

### 3.3 Alternativa Descartada: Self-Hosted Runners de Actions (ARC en Kubernetes)

**La propuesta:**  
Desplegar Actions Runner Controller (ARC) en un clúster Kubernetes propio (o en el servidor de la facultad). Los self-hosted runners no descuentan minutos de la cuota de GitHub.

**Por qué fue DESCARTADA por el momento:**

1. **Sobrecarga Operativa Innecesaria:**  
   Requiere administrar un clúster K8s/K3s, configurar operadores, balanceadores y almacenamiento persistente.
2. **Advertencia Oficial de Seguridad de GitHub:**  
   GitHub advierte enfáticamente no utilizar self-hosted runners para ejecutar código no confiable (*untrusted code*) a menos que se garantice destrucción total por VM efímera o sandboxing a nivel de kernel (gVisor/Sysbox), debido a posibles ataques de movimiento lateral en la red interna de la institución.
3. **Duplicación de Soluciones:**  
   El equipo ya construyó, probó y dejó operativo un entorno completo de agentes efímeros sobre **Jenkins**. Montar ARC sería reinventar la rueda con mayor complejidad técnica.

---

## 4. La Solución Ganadora: Arquitectura Híbrida Resiliente

La arquitectura adoptada se basa en tres pilares sinérgicos:

```mermaid
flowchart TD
    subgraph Orquestacion["1. Orquestación y Despacho (Sandbox Core)"]
        ExecReq["Petición de Entrega / Dry-Run"] --> Router["PipelineRouter"]
        Router --> TargetResolver["PipelineTargetResolver\n(Consulta tabla pipeline_target)"]
    end

    subgraph Primario["2. Destino Primario: Jenkins Local (Costo $0 - 5 seg)"]
        TargetResolver -->|Por Defecto (is_default = true)| JenkinsGrader["JenkinsGrader Adapter"]
        JenkinsGrader -->|buildWithParameters + JWT| JController["Jenkins Controller\n(servidor-facultad)"]
        JController --> JAgent["Agente Efímero (Docker)"]
        JAgent --> RunnerLocal["Runner Container\n(Caché local en disco)"]
    end

    subgraph Respaldo["3. Destino Secundario: GitHub Actions (GitHub Campus Program)"]
        TargetResolver -.->|Fallback si Jenkins no responde / Selección explícita| GHAGrader["GitHubActionsGrader Adapter"]
        GHAGrader -.->|workflow_dispatch| GHAWork["2026-P4-BE/tpi-grading-pipeline\n(50.000 min/mes gratuitos)"]
        GHAWork -.-> GHARunner["GHA Runner Ubuntu 24.04"]
    end

    subgraph Imagenes["4. Almacenamiento de Imágenes (GHCR Institucional Público)"]
        GHCR["ghcr.io/2026-p4-be/*\n• java21-runner\n• node22-vitest\n• ms-sandbox-grader-agent\n(Público: $0 transferencia, sin login)"]
        RunnerLocal -.->|Pull inicial / digest| GHCR
        GHARunner -.->|Pull directo sin token| GHCR
    end
```

### Pilar 1: Imágenes Base Públicas en GHCR Institucional

*   **Ubicación:** Las imágenes se publican bajo la organización institucional:
    *   `ghcr.io/2026-p4-be/ms-sandbox-grader-agent`
    *   `ghcr.io/2026-p4-be/ms-sandbox-java21-runner`
    *   `ghcr.io/2026-p4-be/node22-vitest`
    *   `ghcr.io/2026-p4-be/dotnet10-mstest`
*   **Visibilidad Pública:**  
    Las imágenes de ejecución son genéricas: contienen el SDK de Java, Node, .NET, compiladores y librerías de prueba. **No contienen secretos, ni código de alumnos, ni consignas**.
*   **Beneficios:**
    - Cero costo de almacenamiento y transferencia (GitHub Packages ofrece ancho de banda gratuito para imágenes públicas).
    - Eliminación del paso `docker login`: cualquier agente (local o en la nube) puede hacer `docker pull` sin necesidad de PAT ni tokens con permisos especiales.
    - Seguridad intacta: la inmutabilidad se garantiza mediante el **digest SHA-256** estricto (`image@sha256:...`).

---

### Pilar 2: Jenkins en `servidor-facultad` como Target Primario

*   **Infraestructura:** Corre en el servidor universitario `servidor-facultad` sobre Ubuntu 24.04 dentro de la red privada Tailscale (`sandbox-service-1`).
*   **Velocidad:** Las imágenes Docker ya residen descargadas en el disco local del servidor mediante el script `pull-runner-images.sh`.
*   **Tiempo de Ejecución:** Una entrega típica en Jenkins toma entre **3 y 5 segundos**, eliminando los 60 segundos de espera que imponía el arranque de VMs en Actions.
*   **Minutos Ilimitados:** No consume cuota de ningún proveedor externo. Costo computacional $0.
*   **Seguridad:** El contenedor runner ejecuta con `--network none`, sistema de archivos en solo lectura (`--read-only`), límites de memoria (ej. 2048 MB) y topes de CPU.

---

### Pilar 3: GitHub Actions como Respaldo Institucional (Campus Program)

*   **Migración:** El repositorio de pipeline se traslada a la organización institucional: `2026-P4-BE/tpi-grading-pipeline`.
*   **Financiamiento Académico:** La cátedra/facultad tramita el **GitHub Campus Program**, habilitando GitHub Enterprise Cloud con **50.000 minutos mensuales gratuitos**.
*   **Resiliencia (Failover):** Si el servidor `servidor-facultad` sufre un corte de energía o mantenimiento, Sandbox utiliza el método [`resolveOtherKind(jobId)`](file:///home/jeronimo-guemberena/Escritorio/tpi-sandbox/api/src/main/java/ar/edu/utn/frc/tup/p4/grading/usecase/PipelineTargetResolver.java#L53-L60) para conmutar automáticamente la entrega hacia GitHub Actions, evitando caídas del servicio frente a los alumnos.

---

## 5. Funcionamiento Interno: Desafíos, Profesores y Targets

Uno de los puntos más importantes a clarificar es **cómo interactúa esta configuración con la interfaz de usuario y la libertad del docente al crear desafíos**.

### 5.1 Asignación por Desafío vs. Destino por Defecto

En el modelo de datos de Sandbox ([`TargetAssignmentService.java`](file:///home/jeronimo-guemberena/Escritorio/tpi-sandbox/api/src/main/java/ar/edu/utn/frc/tup/p4/grading/adapter/TargetAssignmentService.java#L86-L91)), la resolución del destino de ejecución sigue una jerarquía estricta:

```
                      ¿El profesor asignó un target
                     explícito para este desafío?
                                   │
                     ┌─────────────┴─────────────┐
                     │                           │
                   SÍ                           NO
                     │                           │
                     ▼                           ▼
        Target Asignado Específico       Target por Defecto
       (challenge_target_assignment)    (pipeline_target.is_default)
```

1. **Asignación Explícita (`assignedTargetId`):**  
   Cuando un docente crea un desafío práctico en el frontend, el sistema le presenta un selector de motor de ejecución (*"GitHub Actions"* o *"Jenkins"*). Si el docente selecciona manualmente una opción, esa tupla queda guardada en la tabla `challenge_target_assignment`. El Sandbox **respetará siempre esa decisión**.
2. **Destino por Defecto (`defaultTargetId`):**  
   Si el docente no especifica un destino (deja la opción *"Por Defecto"* o *"Automático"*), el Sandbox busca en la base de datos la fila activa de `pipeline_target` que tenga la marca `is_default = true`.
3. **El Efecto de Cambiar el Default:**  
   Al marcar Jenkins como destino por defecto, **no se le quita al profesor la posibilidad de elegir Actions**. Simplemente se logra que todos los desafíos que no requieran explícitamente Actions se ejecuten en la infraestructura local rápida y gratuita.
4. **Protección contra Bloqueos por Entregas Reales:**  
   Si un desafío ya recibió entregas reales de alumnos, la asignación de target queda bloqueada (`locked = true` en `TargetAssignmentService.java`) para preservar la coherencia y reproducibilidad de las notas de esa cohorte.

---

## 6. Procedimiento de Implementación Paso a Paso (Runbook)

A continuación se detalla la guía operativa para que cualquier miembro del equipo pueda ejecutar la migración.

---

### Fase 1: Publicación de Imágenes Públicas en GHCR

1. **Modificar el repositorio de origen de imágenes:**  
   En el workflow [`publish-images.yml`](file:///home/jeronimo-guemberena/Escritorio/tpi-grading-pipeline/.github/workflows/publish-images.yml), asegurar que la variable `SOURCE_REPO` apunte a `2026-P4-BE/tpi-sandbox`.
2. **Ejecutar el workflow de publicación:**  
   Disparar el workflow `publish-images.yml` indicando el commit SHA correspondiente de `develop` o `main`.
3. **Configurar visibilidad pública en GitHub:**  
   Una vez que los paquetes `ms-sandbox-grader-agent`, `ms-sandbox-java21-runner` y `node22-vitest` aparezcan en la pestaña *Packages* de la organización `2026-P4-BE`:
   - Ir a *Package Settings* -> *Danger Zone* -> *Change Visibility*.
   - Seleccionar **Public** y confirmar.
4. **Validación:**  
   Probar la descarga desde una terminal anónima (sin login de docker):
   ```bash
   docker pull ghcr.io/2026-p4-be/ms-sandbox-java21-runner:latest
   ```

---

### Fase 2: Puesta a Punto de Jenkins en `servidor-facultad`

1. **Acceder al servidor por SSH:**
   ```bash
   ssh -p 8080 server_facu_2
   ```
2. **Pre-cachear las imágenes públicas en el host:**  
   Ejecutar el script de actualización de imágenes locales:
   ```bash
   cd /opt/tpi-sandbox  # o ruta donde esté el despliegue
   ./pull-runner-images.sh
   ```
3. **Verificar el estado de Jenkins y Docker:**  
   Asegurar que los contenedores `sandbox-jenkins-controller` y `sandbox-jenkins-docker-proxy` estén en estado `healthy`:
   ```bash
   docker ps --filter "name=sandbox-jenkins"
   ```

---

### Fase 3: Conmutación del Target por Defecto a Jenkins

1. **Consultar los targets existentes en la base de datos de Sandbox:**  
   Hacer una petición `GET` a la API administrativa:
   ```bash
   curl -s -X GET "http://localhost:8092/api/sandbox/admin/pipeline-targets" \
        -H "X-User-Roles: admin" \
        -H "X-User-Id: 00000000-0000-0000-0000-000000000001" | jq .
   ```
   *Identificar en la respuesta el `id` cuyo `kind` sea `"JENKINS"` (por ejemplo, `id: 2`).*

2. **Marcar Jenkins como Target por Defecto:**  
   Ejecutar el endpoint administrativo de asignación de default:
   ```bash
   curl -X POST "http://localhost:8092/api/sandbox/admin/pipeline-targets/2/default" \
        -H "X-User-Roles: admin" \
        -H "X-User-Id: 00000000-0000-0000-0000-000000000001"
   ```
   *Esta llamada actualiza la base de datos de forma transaccional. No requiere reiniciar el servicio.*

3. **Prueba de Humo (Dry-Run):**  
   Enviar una ejecución de prueba y verificar en los logs de Sandbox que el despacho lo tome `JenkinsGrader`:
   ```bash
   docker logs --tail 50 -f sandbox-service | grep -i "JenkinsGrader"
   ```

---

### Fase 4: Migración Institucional del Repositorio de Pipeline (GHA)

1. **Transferir el repositorio:**  
   Transferir `usuario-demo/tpi-grading-pipeline` a `2026-P4-BE/tpi-grading-pipeline` (o crear un fork / nuevo repo dentro de la org).
2. **Configurar Secretos y Variables en el Repo:**  
   - Variable `GRADER_AGENT_IMAGE`: digest inmutable de la imagen pública.
   - Variable `RUNNER_IMAGE`: digest inmutable de Java 21 runner.
   - Variable `GRADER_API_BASE_URL`: URL pública del gateway (`https://aulaquest.marketplace-utn.tech/api/sandbox`).
   - Secreto `SANDBOX_READ_TOKEN`: token con permiso `contents:read` para descargar tpi-sandbox si se reconstruyen imágenes.
3. **Actualizar la fila del Target GHA en Sandbox:**  
   Si el repositorio cambió de nombre o dueño, actualizar la fila de GitHub Actions en Sandbox:
   ```bash
   curl -X PUT "http://localhost:8092/api/sandbox/admin/pipeline-targets/1" \
        -H "Content-Type: application/json" \
        -H "X-User-Roles: admin" \
        -H "X-User-Id: 00000000-0000-0000-0000-000000000001" \
        -d '{
          "name": "github-actions-org",
          "repo": "2026-P4-BE/tpi-grading-pipeline",
          "workflow": "grade.yml",
          "ref": "main",
          "active": true
        }'
   ```

---

## 7. Matriz de Interlocutores y Contactos

Para llevar a cabo estas acciones institucionales, se definen los siguientes roles y puntos de contacto:

| Rol / Entidad | Nombre / Referente | Responsabilidad / Acción Requerida |
|---|---|---|
| **Administrador de Servidores** | `admin-servidor` (Admin de `servidor-facultad`) | Gestión de acceso SSH (`server_facu_2`), puertos en firewall local (8080/8092), almacenamiento en disco de `/opt` y mantenimiento del servicio Docker del host. |
| **Titular de Cátedra / Autoridad Académica** | Docentes de Programación IV / Metodología II | Firma y validación institucional para la solicitud del **GitHub Campus Program** utilizando dominio oficial `@frc.utn.edu.ar`. |
| **Owner del Repositorio Actual** | Lautaro Pérez (`@usuario-demo`) | Transferencia del repositorio `tpi-grading-pipeline` hacia la organización institucional `2026-P4-BE` y migración de paquetes en GHCR. |
| **Equipo de Desafíos Prácticos (T05)** | Líderes de `tpi-practical-challenge` | Coordinar la experiencia de usuario: asegurar que el frontend ofrezca "Por Defecto (Recomendado)" en el selector de CI para que use Jenkins sin fricción. |
| **Equipo de Frontend (T08/UI)** | Desarrolladores de `2026-PIV-TPI-FE` | Asegurar que los componentes de visualización de notas interpreten correctamente los estados `COMPLETED`, `INFRA_ERROR` y `TIMEOUT` independientemente del CI ejecutor. |

---

## 8. Matriz de Riesgos, Mitigaciones y Plan de Rollback

| Riesgo | Probabilidad | Impacto | Mitigación Técnica |
|---|---|---|---|
| **Caída del servidor `servidor-facultad` (corte de luz/red)** | Media | Alto | El método `resolveOtherKind` en [`PipelineTargetResolver.java`](file:///home/jeronimo-guemberena/Escritorio/tpi-sandbox/api/src/main/java/ar/edu/utn/frc/tup/p4/grading/usecase/PipelineTargetResolver.java#L53-L60) detecta que Jenkins no responde y **re-despacha automáticamente la corrida a GitHub Actions**. |
| **Llenado de disco en el host por imágenes Docker viejas** | Media | Medio | El Jenkinsfile ya incluye un paso `post { always }` con limpieza de carpetas de trabajo mayores a 10 min. Se recomienda añadir un cron semanal en el servidor: `docker image prune -a --filter "until=168h"`. |
| **Falla en la descarga de tarballs por credencial expirada** | Baja | Alto | El Sandbox utiliza tokens de corta duración por intento (`agent-job-token`), evitando depender de PATs globales de GitHub para el material del alumno. |

### Procedimiento de Rollback Inmediato

Si tras conmutar a Jenkins se detecta algún problema de red imprevisto en el host, la vuelta a GitHub Actions es **instantánea e inocua**:
```bash
# Reestablecer GitHub Actions como target por defecto (asumiendo id: 1)
curl -X POST "http://localhost:8092/api/sandbox/admin/pipeline-targets/1/default" \
     -H "X-User-Roles: admin" \
     -H "X-User-Id: 00000000-0000-0000-0000-000000000001"
```
No requiere reinicios de contenedor ni cambios de código; los jobs siguientes vuelven inmediatamente a despacharse contra GitHub Actions.

---

## 9. Conclusiones y Estado Futuro

Con la implementación de este plan:
1. **Se elimina el límite mensual de ejecuciones:** Los estudiantes y docentes pueden realizar tantas pruebas como requieran sin preocuparse por la cuota de minutos.
2. **Se reduce la latencia en un 90%:** La respuesta de corrección desciende de casi un minuto a unos pocos segundos, mejorando radicalmente la experiencia interactiva en la plataforma.
3. **Se formaliza la infraestructura institucional:** Se eliminan dependencias de cuentas personales y se consolida un esquema de alta disponibilidad con failover automático entre la infraestructura local universitaria y la nube de GitHub Education.
