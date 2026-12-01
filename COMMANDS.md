### 1. Generar Javadoc (solo en ramas releases)
```bash
mvn javadoc:javadoc
```
- Genera documentación automática (JavaDoc).
- Archivos generados en `docs/java_doc`.
- Maven modifica o crea archivos, haz un nuevo commit con esos cambios.

---

### 2. Revisar violaciones de reglas PMD
```bash
mvn pmd:pmd
```
- Analiza el código buscando malas prácticas y errores potenciales.
- Reporte detallado en `target/site/pmd.html`. Si hay errores se veran en este archivo.

---

### 3. Detectar código duplicado (CPD)
```bash
mvn pmd:cpd
```

- Busca fragmentos de código duplicado.
- Reporte en `target/site/cpd.html`. Si hay errores se veran en este archivo.

---

### 4. Ejecutar los tests unitarios
```bash
mvn test
```

- Ejecuta todas las pruebas unitarias.
- Resultado en consola y reportes en `target/surefire-reports/`.
- Corrige el código o tests hasta que todas las pruebas pasen correctamente.
- Los tests de integración usan Testcontainers con una única imagen, `postgres:16-alpine` (la misma de producción), declarada en `AbstractPostgresTest.IMAGE`. Hay un contenedor PostgreSQL por JVM de tests, compartido, y cada clase recibe una base de datos vacía propia (`AbstractPostgresMigrationTest` además aplica las migraciones de Flyway). Solo dos clases mantienen un contenedor independiente: `ReadinessBehaviorIntegrationTest` (detiene su contenedor) y `DryRunChallengeLimitIntegrationTest` (base y credenciales propias). Requieren Docker en ejecución. `PostgresTestConventionsTest` falla si un test fija otra versión, declara otro `new PostgreSQLContainer` fuera de esa lista o copia el `migrate()` de Flyway.

---

### 5. Validaciones completas de estilo y reglas (verify)
```bash
mvn verify
```

- Corre todas las validaciones de PMD y otras configuradas.
- Resultados en consola y reportes en `target/site/`.

---

### 6. Generar reporte de estilo (Checkstyle)
```bash
mvn checkstyle:checkstyle
```
- Genera un reporte HTML con los errores de estilo.
- Archivo generado: `target/site/checkstyle.html`.
- Abrir en el navegador y corregir los archivos listados hasta que no haya errores.

---

### 7. Generar reportes de cobertura (JaCoCo)

```bash
./mvnw -B clean verify
```

- Genera reportes HTML y XML en `api`, `runner`, `grader-agent` y `messaging-common`.
- Abrir `<modulo>/target/site/jacoco/index.html` para ver cobertura por paquete,
  clase, línea y rama. El archivo `<modulo>/target/site/jacoco/jacoco.xml` sirve
  para herramientas que consumen el reporte.
- `clean` evita mezclar la medición con ejecuciones anteriores o parciales.
- En esta etapa la cobertura solo se informa: no hay un umbral que haga fallar
  el build. Los tests y las validaciones de calidad siguen siendo obligatorios.
- El perfil de test con H2 no ejercita las migraciones de PostgreSQL; esa parte
  depende de los tests de integración con Testcontainers y de Docker disponible.
  Revisar los tests omitidos antes de interpretar el porcentaje como cobertura
  de todos los caminos de producción.
- Esta medición abarca esos cuatro módulos (`grader-agent` se sumó con el issue #561).
- La configuración y los formatos siguen los objetivos oficiales de JaCoCo:
  [prepare-agent](https://www.jacoco.org/jacoco/trunk/doc/prepare-agent-mojo.html)
  y [report](https://www.jacoco.org/jacoco/trunk/doc/report-mojo.html).

---

### 8. Verificar que el JUnit Platform no se filtre a la imagen del grader-agent

```bash
./mvnw -B -pl grader-agent -am dependency:tree -Dincludes=org.junit.platform
```

- `junit-platform-launcher` es `provided` en `runner`: la imagen del runner ya lo trae en `/libs`.
- En el árbol de `grader-agent` el JUnit Platform solo puede aparecer con scope `test`; si aparece
  `compile` o `runtime`, viajaría en `dependency:copy-dependencies` a la imagen (issue #561).
- `grader-agent` además lo excluye en `copy-dependencies` (`maven-dependency-plugin` en su `pom.xml`).

---

### 9. Tests que solo corren en Linux (runner y grader-agent)
```bash
./mvnw -B verify
.compose/scripts/skipped-tests.sh
.compose/scripts/verify-linux.sh
```

- Fuera de Linux (Windows, macOS) los tests del `runner` que necesitan `setsid`, `mkfifo` o atributos POSIX (`ProcessGroup.isSupported()`, `SuiteRunnerTest`, `RunnerMainTest`, `ProcessGroupTest`, etc.) y los del `grader-agent` con `@EnabledOnOs(OS.LINUX)` se saltan: `verify` termina en verde igual. En Windows son 94 de 384 en `runner` y 7 de 437 en `grader-agent`.
- Al final de la corrida de tests de cada módulo, un listener de JUnit (`SkippedTestsListener`) imprime `[skipped-tests] <módulo>: N saltados (de M)` si hubo alguno.
- `.compose/scripts/skipped-tests.sh` imprime, a partir de `target/surefire-reports/`, los tests saltados por módulo y por clase. Correlo después de `verify`.
- `.compose/scripts/verify-linux.sh` corre `verify` de `runner` y `grader-agent` en un contenedor Linux (`maven:3.9.16-eclipse-temurin-21-noble`, requiere Docker) y termina con el resumen de saltados. Equivale a `docker run --rm -v "$PWD":/w -w /w maven:3.9.16-eclipse-temurin-21-noble ./mvnw -B -pl runner,grader-agent -am verify`. Para limitar recursos o cachear `~/.m2` usá `DOCKER_ARGS="-m 4g --cpus=4 -v m2-tpi:/root/.m2"`, y `MAVEN_IMAGE` para cambiar la imagen de Maven. En Git Bash para Windows el script ya fija `MSYS_NO_PATHCONV`. Un cambio en `SuiteRunner`, `ProcessGroup`, timeouts, OOM o `RunnerSpec` debe verificarse así antes del PR si tu máquina no es Linux.
- El test del contenedor real, `RunnerContainerIntegrationTest`, no corre en `verify` por defecto: es opt-in y exige un daemon Docker con cgroup v2 y la imagen del runner.
```bash
docker build -f images/java21-runner/Dockerfile -t grader-agent-it-runner .
./mvnw -B -pl grader-agent -am verify -Dsandbox.docker.it=true -Dgrader.it.runner.image=grader-agent-it-runner
.compose/scripts/verify-linux.sh -Dsandbox.docker.it=true -Dgrader.it.runner.image=grader-agent-it-runner
```
- La primera línea del bloque (`./mvnw` en tu máquina) solo sirve en Linux con Docker. Desde Windows o macOS usá `verify-linux.sh` con el flag: monta `/var/run/docker.sock` y comparte `/tmp/grader-it` con el daemon (los directorios temporales del test se montan luego en el contenedor del runner y el daemon los resuelve en su propio sistema de archivos, así que la ruta debe ser la misma dentro y fuera) y fija `java.io.tmpdir` ahí con `-DargLine`, lo que desactiva el agente de JaCoCo en esa corrida. Verificado en Docker Desktop (motor Linux, cgroup v2) con `-Dtest=RunnerContainerIntegrationTest`: 2 tests, 0 saltados.
- Sin el daemon o sin la imagen, ese test se salta (no falla); revisá el resumen de saltados para confirmar que corrió.

---

## Resumen rápido del flujo
1. (Solo releases) Generar documentación → `mvn javadoc:javadoc`
2. Revisar PMD → `mvn pmd:pmd`
3. Revisar duplicaciones → `mvn pmd:cpd`
4. Ejecutar tests → `mvn test`
5. Validaciones completas → `mvn verify`
6. Reporte de estilo → `mvn checkstyle:checkstyle`
7. Reportes de cobertura → `./mvnw -B clean verify`
8. JUnit Platform fuera de la imagen del agente → `./mvnw -B -pl grader-agent -am dependency:tree -Dincludes=org.junit.platform`
9. Fuera de Linux, tests saltados → `.compose/scripts/skipped-tests.sh` y `.compose/scripts/verify-linux.sh`

Corre todos estos comandos antes de hacer push.
