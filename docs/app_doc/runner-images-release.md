# Publishing the runner images (C#, SQL, Java with H2)

This repository builds the runner images below. None is published by the repository or by a build: the person who owns the
registry credentials publishes them with one script, reads the real digests it prints, and activates them in the order
below. Nothing in the scripts stores or prints a credential, calls the admin API, activates a profile or invents a digest.

| Image | Recipe | What runs in it | Referenced by |
| ----- | ------ | --------------- | ------------- |
| `dotnet10-mstest` | `images/dotnet10-mstest/Dockerfile` | C# (MSTest) behind the supervisor | grading profile `dotnet10-mstest` |
| `sql-h2` | `images/sql-h2/Dockerfile` | the SQL runner, H2 in the dialect of the exercise | `APP_SQL_IMAGE` (API and worker) |
| `java21-runner` | `images/java21-runner/Dockerfile` | the Java runner of the grading profiles (JUnit); **with the H2 jar** | grading profile `java21-runner` |
| `java21-junit` | `images/java21-junit/Dockerfile` | the older `java21-junit` execution profile; **with the H2 jar** | execution profile `java21-junit` |
| `node22-vitest` | `images/node22-vitest/Dockerfile` | JavaScript and TypeScript (Vitest) behind the supervisor | grading profile `node22-vitest` |

## Java with an embedded H2 database

A Java exercise whose base is an in-memory database (`jdbc:h2:mem:`, not a database server) needs H2 on the classpath of the
compilation and of the tests. Both Java images now carry `h2-2.4.240.jar` (the same jar and version as `images/sql-h2`),
downloaded with a strict `sha256` check like JUnit and ArchUnit (`29b70e42…57ce0`).

* **`java21-runner` (the one the grading profiles use):** the jar is in `/opt/runner/lib`, not in `/libs`, because
  `RunnerSpec.LIBS` puts only `/libs/junit-platform-console-standalone-1.10.2.jar` and `/opt/runner/lib/*` on the classpath.
  Putting it in `/libs` would have changed nothing. Version `1.0.3` → `1.0.4`.
* **`java21-junit`:** the jar is in `/libs`, which its `runner.sh` puts on the classpath with `/libs/*`. `1.2.2` → `1.2.3`.
* The files of the project that are not Java (a `schema.sql`, a `data.sql`) are **not** copied to the classes directory by the
  runner. A project that reads them must read them from the project folder, or from the classpath with the project folder
  as a fallback (the reference template does this). Nothing in the runner changed.
* Existing Java behavior is unchanged: `RunnerContainerIntegrationTest` (3 tests) passes against the new image.

Test, opt-in (needs Docker and cgroup v2): `JavaH2RunnerIntegrationTest` runs a project that opens `jdbc:h2:mem:`, loads the
two scripts of the project and counts the rows in a hidden test, through the production container lifecycle (closed
network, read-only root filesystem, the limits of the runner); a second case checks that a wrong script fails the test
without breaking the runner.

```powershell
docker build -f images/java21-runner/Dockerfile --build-arg IMAGE_VERSION=1.0.4 -t grader-agent-it-runner .
.\mvnw.cmd -B -pl grader-agent -am test '-Dtest=JavaH2RunnerIntegrationTest,RunnerContainerIntegrationTest' `
  '-Dsurefire.failIfNoSpecifiedTests=false' '-Dsandbox.docker.it=true' '-Dgrader.it.runner.image=grader-agent-it-runner'
```

## What you do, in order

1. `docker login ghcr.io` (with a token that can write packages of the organization). The script does not log in.
2. Build and publish, from the root of this repository:
   * PowerShell: `./scripts/release-runner-images.ps1 -Push`
   * Bash: `scripts/release-runner-images.sh --push`

   Without `-Push` / `--push` it only builds and says the digests are not published. Options: the registry (default
   `ghcr.io/2026-p4-be`), the tag (default `sandbox-<short sha>`), a subset of images and, in PowerShell, the digest of the
   Desktop .NET image (`-DesktopDotnetImage`) to put in the C# profile payload.
3. Read `build/release-images/digests.json` (or `digests.tsv`): for every image, `name@sha256:<64 hex>`. A local image id is
   **not** a digest; a build that was not pushed shows `published: false`.
4. Deploy the services **before** any profile is active:
   1. API and grader-agent of this version, together (older agents reject the new runner kind).
   2. SQL: `APP_SQL_IMAGE=<digest of sandbox-sql-h2>` in the API and in the worker (the same value in both; a digest that is not
      pinned makes the activation fail on purpose), then `APP_SQL_ENABLED=true`, the allowed client, and the worker as in
      [sql-sandbox-migration](sql-sandbox-migration.md).
5. Register the profiles **inactive** through the existing admin API (`POST /api/private-path/admin/grading/profiles`):
   * C#: `build/release-images/profile-dotnet10-mstest.inactive.json` (the script writes it when the C# image was pushed).
   * Java: the `java21-runner` profile already exists; update its image to the new digest with
     `PUT .../admin/grading/profiles/java21-runner`, keeping its other fields.
6. Check that the executor can pull each image, and only then activate: `POST .../admin/grading/profiles/{id}/activate`.
7. Last, turn on the toolchain in Practical (see its `functional-checklist.md`).

## Rollback

* Deactivate the profile (`POST .../admin/grading/profiles/{id}/deactivate`); attempts already created keep their pinned image.
* Java: put the previous digest back with `PUT .../profiles/java21-runner`. The new image only adds a jar, so a project that
  does not use H2 behaves as before.
* SQL: `APP_SQL_SANDBOX_ENABLED=false` first, as in the migration document.
* Nothing is deleted from the registry; an image that was never activated is inert.

## What was and was not verified here

* Verified (Docker 29.7.2, local, this machine): the two images build with the `sha256` check; the jar is in the image
  (`/opt/runner/lib` and `/libs`, `root:root`, `0444`); `JavaH2RunnerIntegrationTest` (2 tests) and
  `RunnerContainerIntegrationTest` (3 tests) pass against the image built from this branch.
* Not run: the release scripts with `-Push` (they need your credentials), the images in a registry, the profiles in a
  deployed API, the C# and SQL end to end, and the container tests of C# and SQL with these exact images.
