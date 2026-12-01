# 09 · Decisión: herramienta interna del runner (HU-4.0)

Estado: **decidido con el prototipo y el código existente; supuestos [a confirmar] con G05.** Fecha: 2026-10-06.

## 1. Decisión

El runner compila con `javac` y ejecuta los tests con el launcher de JUnit Platform (`ConsoleLauncher`). **No ejecuta
Maven y no lee el `pom.xml` del alumno**, si el repo lo trae. Las dependencias de los tests (JUnit 5) viven en la imagen.

## 2. Evidencia

- **Prototipo `grading-proto`:** usa `javac` más el launcher (propuesta, sec. 10). Tres cifras distintas, que no se
  comparan entre sí: las **111 pruebas** son las del propio prototipo (no ejercicios de alumnos); **2,7 s** es lo que
  tarda la corrección en sí (compilar y ejecutar las suites de un trabajo, medido de punta a punta); y **264 ms** es el
  costo de cada JVM adicional (una por suite), que se suma a esa corrección.
- **Código actual:** `images/java21-junit/runner.sh` ya compila con `javac -cp "$SANDBOX_LIBS/*"` y corre
  `org.junit.platform.console.ConsoleLauncher` sin red. La decisión no introduce una herramienta nueva.
- **G05 (`tpi-practical-challenge`, `develop` del 06/10):** un ejercicio es una clase `Main` más una clase JUnit 5
  autocontenida (`GeneratedChallengeTests.java`) que G05 genera desde casos JSON; solo necesita JUnit 5
  (`docs/app_doc/git-workspace.md`, sección "Generated JUnit suite"). No documenta ningún `pom.xml` en el ejercicio.
- **Respuesta de G05 (06/10, por mensaje):** el `pom.xml`, si existe, está en el repo del alumno y el alumno puede
  modificarlo o borrarlo; la raíz del repo es la raíz del proyecto; no saben si los tests usan otras librerías.
- **DP (`tpi-practical-challenge-desktop`):** su Maven es el toolchain del IDE del alumno y de sus repos de ejemplo.
  No dice nada sobre los ejercicios que se corrigen.

## 3. Comparación

| Criterio (HU-4.0-T2) | `javac` + launcher | Maven |
|---|---|---|
| Paridad con el Runner local de G05 | Misma herramienta que hoy usa el sandbox con los ejercicios de G05 | No hay evidencia de que sus ejercicios tengan `pom.xml` |
| Control del alumno sobre el build | Ninguno: el runner decide qué compila y con qué | El `pom.xml` lo controla el alumno: puede declarar plugins que se ejecutan al compilar, o borrarlo |
| Red (`--network none`) | Las librerías están en `/libs` | Habría que incluir un repositorio local completo en la imagen |
| Tiempo | Corrección completa en el prototipo: 2,7 s (compilar y correr las suites de un trabajo) más 264 ms por cada JVM adicional | No medido: no hay una corrida con Maven que comparar, así que la tabla no afirma que sea más lento |
| Tags | El launcher permite filtrar por tag | Equivalente vía plugin; no medido |

## 4. Supuestos [a confirmar con G05]

1. Los ejercicios no necesitan otras dependencias que JUnit 5. G05 respondió "no sé". Si alguno las necesita, entran
   en la imagen (HU-6.1-T4).
2. Dónde están las fuentes dentro del repo. G05 dice que la raíz del repo es la raíz del proyecto, pero su código
   documenta el código base bajo `template/starter/` y los casos bajo `template/tests/` (`app.git.editor-root`). Sin
   resolver, el runner busca todos los `.java` bajo la carpeta de trabajo, como hace `runner.sh`.
3. Con los tests en un repo privado aparte (`tests {repo, sha, path}`), quién genera la clase JUnit y si se mantiene
   la convención `Main`.

## 5. Consecuencias

- El runner ignora cualquier `pom.xml` del alumno. Hay un proyecto de ejemplo con un `pom.xml` hostil entre las
  pruebas de HU-4.3.
- La herramienta solo afecta a HU-4.3-T1 (compilar) y T3 (lanzar la JVM). El contrato del runner (`suites.json`,
  `results.json`, códigos de salida) no depende de ella, así que cambiar a Maven más adelante no lo rompe.
