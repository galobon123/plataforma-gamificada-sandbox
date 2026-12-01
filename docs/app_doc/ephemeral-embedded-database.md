# Ephemeral embedded database for web service grading

Decision: a graded web service persists to an **embedded database that lives in memory and dies with its process**.
There is no database server, no volume and no file. This note covers both stacks that implement it (ASP.NET Core
with EF Core and SQLite, Spring Boot with JPA and H2), the contract a template repository must meet, and the local IDE
behavior. The runner itself is described in [web-service-grading](web-service-grading.md).

| Stack (`web-stacks-v1.json`) | Persistence | Graded by the sandbox |
| --- | --- | --- |
| `aspnet-core-efcore-sqlite` | EF Core 10 + SQLite `Data Source=:memory:` (relational provider, not EF InMemory) | yes, runner kind `dotnet_web`, verified against the real image |
| `spring-boot-jpa-h2` | JPA + H2 `jdbc:h2:mem:` | yes, runner kind `java_web` (`RuntimeKind.SPRING`); `spring-boot-starter-data-jpa` and `h2` are baked into `images/java21-spring` (`images/java21-spring/pom.xml`) |

## EF Core + SQLite in the `dotnet10-mstest` image

### Dependency change (pinned)

The offline NuGet cache of the image (`/libs/nuget`, built by `images/dotnet10-mstest/Dockerfile`) now also holds the
closure of one package, restored with `--locked-mode` from a committed lock file:

| Package | Version |
| --- | --- |
| `Microsoft.EntityFrameworkCore.Sqlite` (direct) | 10.0.12 |
| `Microsoft.EntityFrameworkCore`, `.Relational`, `.Abstractions`, `.Analyzers`, `.Sqlite.Core` | 10.0.12 |
| `Microsoft.Data.Sqlite.Core`, `Microsoft.Extensions.DependencyModel` | 10.0.12 |
| `SQLitePCLRaw.core`, `.bundle_e_sqlite3`, `.lib.e_sqlite3`, `.provider.e_sqlite3` | 2.1.12 |

10.0.12 is the version of the shared framework in the base image (`Microsoft.NETCore.App 10.0.12`). The other
`Microsoft.Extensions.*` assemblies come from the shared framework, not from packages. Sources:
`images/dotnet10-mstest/restore/web/Exercise.csproj` and `packages.lock.json` (copied into the image as
`/libs/WebExercise.csproj` and `/libs/WebExercise.packages.lock.json`). The lock was generated once with network access;
the image build and every job restore offline with `--locked-mode`, so a different version or hash fails the restore.
The `Dockerfile` also carries the label `org.tpi.nuget.efcore-sqlite`.

Bumping EF Core means: change the version in `restore/web/Exercise.csproj`, regenerate `packages.lock.json` (restore
without `--locked-mode` online), rebuild the image, and re-run the integration tests below.

### What changed in the web runner

* `runner-web.sh` no longer writes the service project file. It copies the baked `WebExercise.csproj` and its lock file
  to `src/Exercise/` and restores with `--locked-mode`. The student still cannot supply a project file, a lock file or
  an MSBuild file, and cannot add packages. **Every** `dotnet_web` service project therefore references the EF Core
  SQLite packages, whether or not the exercise uses a database.
* The work folder is a `noexec` tmpfs, so the native `libe_sqlite3.so` that the build copies next to the service cannot
  be mapped (`failed to map segment from shared object`). The runner points `LD_LIBRARY_PATH` of the service at the copy
  in the read-only cache (`/libs/nuget/sqlitepclraw.lib.e_sqlite3/<version>/runtimes/linux-x64/native`), which lives on
  the image root and is executable. The image is `linux-x64` only; an arm64 image would need the matching directory.
* The agent and the image are a pair: a script from this version needs `/libs/WebExercise.*`, which older images lack
  (the job ends as `runner_failed`). `dotnet_web` is not emitted by the `api` yet, so no live job is affected.

### Image tag and publication

The image was built **locally only**: `docker build -f images/dotnet10-mstest/Dockerfile -t sandbox-dotnet10-mstest:efcore-local images`.
A local tag has no registry digest and must not be referenced by a profile. Nothing was pushed. Publishing is a separate
step that needs the person who owns the registry credentials (`scripts/release-runner-images.*`, see
[runner-images-release](runner-images-release.md)); the digest the script prints is what the `dotnet10-mstest` profile
must point to, and it must be deployed together with this version of the grader agent.

### Seed and schema contract (template repositories, EF Core + SQLite)

1. Package: only `Microsoft.EntityFrameworkCore.Sqlite` **10.0.12** (and the shared framework). No `Design`, `Tools`,
   `SqlServer`, `InMemory` or other packages: the runner replaces the project file. Local `dotnet restore` against
   nuget.org gives the same versions.
2. Connection string exactly `Data Source=:memory:`. Open one `SqliteConnection` at startup, keep it open for the whole
   process (a `using var` in the top-level program is enough) and pass **that connection** to `UseSqlite(connection)`.
   Every pooled connection to `:memory:` would otherwise see its own empty database. EF's `InMemory` provider is not
   allowed: constraints and SQL translation must be relational.
3. No file: no `Filename=`, no `*.db` / `*.sqlite*`, no `Mode=ReadWriteCreate`, no path in `appsettings*.json`.
4. Schema: `Database.EnsureCreated()` on that context at startup. No migrations (the design-time tools are not in the
   cache). Entities, keys and indexes are part of the exercise; `EnsureCreated` creates them.
5. Seed: deterministic and inserted right after the schema, in the same startup path. Use fixed primary keys and
   literal values. Do not use `Guid.NewGuid()`, `DateTime.Now`/`UtcNow`, `Random` or environment data in seed rows. The
   seed must be C# code: the student bundle keeps only `.cs`, `.resx`, `.txt` and `appsettings*.json`, so a `.sql`
   script would not travel.
6. Readiness: schema and seed run **before** `app.Run()`, so the server does not listen until the database is ready;
   `GET /health` answers 200 only then, and should touch the database (for example a `CountAsync`) so that a missing
   table is not reported as healthy. A seed that throws ends the process (scored as "the service exited before it was
   ready"); a seed that hangs or a schema that is missing leaves the service unready (scored as a timeout). Neither is
   ever a pass.
7. Concurrency: the single connection is shared by all requests. Hidden tests are sequential (`[DoNotParallelize]`);
   do not rely on concurrent writers.
8. Hidden tests may mutate data, but a test project that runs several tests in one attempt must either clean up or not
   depend on other tests' rows: the database is shared inside an attempt and discarded after it.

The reference fixture is `test-fixtures/fullstack-web/aspnet-efcore` (service, 5 hidden tests, products with ids 1..3).

## Lifecycle proof

`DotnetEfCoreContainerIntegrationTest` (opt-in, real image, production bundle, `runner-web.sh`, closed network, restricted
container spec, result pipeline). Command:

```
./mvnw -B -pl grader-agent -am test -Dtest=DotnetEfCoreContainerIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false \
  -Dsandbox.dotnet.integration=true (default tag, override with -Dsandbox.dotnet.image)
```

| Requirement | How it is proven |
| --- | --- |
| Two consecutive attempts never share data | attempt 1 deletes the three seeded rows and inserts another; attempt 2 (fresh container, the plain fixture) requires the exact seed and passes |
| A rerun starts from the same seed | attempt 3 repeats the destructive attempt, which first asserts the exact seed |
| No file or volume | a hidden test, running inside the container while the service is up, inspects `/proc/<service>/fd` for any `.db`, `.sqlite*`, `-wal`, `-shm`, `-journal` or deleted file, scans `/work` for such files and checks `/proc/self/mountinfo` for docker volumes; the container spec has no binds and its only writable area is a tmpfs (`SupervisedSpecTest`) |
| Readiness only after DB setup | seed that throws: process exits, scored `FAILED` ("exited before it was ready"); seed that hangs: never listens, suites `TIMEOUT`; schema missing with the failure swallowed: listens but `/health` cannot read the table, suites `TIMEOUT` |
| Every terminal path leaves no process and no container | for pass, assertion failure, compile failure, seed crash, seed hang, missing schema and test timeout: the supervisor reports `survivingProcesses: 0` and no container with the job label remains |

The last results of these runs are recorded in the commit that added them and in the final report of the change. The
test is opt-in, so `mvn verify` does not run it.

## Java: Spring Boot + JPA + H2 is not graded

What exists:

* Both Java runner images carry `h2-2.4.240.jar` (`java21-runner` in `/opt/runner/lib`, `java21-junit` in `/libs`), see
  [runner-images-release](runner-images-release.md). A JUnit **console** exercise can open `jdbc:h2:mem:` and load its own
  scripts. Isolation is per JVM and per container: each job is its own JVM in its own container with no network, so the
  in-memory database cannot outlive or leak between attempts. `JavaH2RunnerIntegrationTest` covers it.
* The H2 console (web UI) and `jdbc:h2:file:`/`tcp:` are not part of the contract.

What also exists: the Java web runner (`java_web`, `RuntimeKind.SPRING`, `images/java21-spring`). It compiles the
student's project directly with `javac` against a dependency closure baked into the image at build time
(`images/java21-spring/pom.xml`: `spring-boot-starter-web`, `spring-boot-starter-data-jpa`,
`spring-boot-starter-actuator`, `h2` runtime), stages `src/main/resources` and `src/test/resources` onto the
classpath and runs the hidden tests, which boot Spring inside the same JVM. Unlike `dotnet_web`, the runner itself
does not inject startup properties (no fixed `spring.datasource.url`, no `server.address` override): Spring Boot's
own configuration mechanism picks them up from the student's `application*.properties`, same as the console runner
does for `data.sql`/`schema.sql`. The template contract below is therefore the student template repository's
responsibility, not something the runner enforces.

### Seed and schema contract (template repositories, JPA + H2)

1. Only `h2` in-memory: URL `jdbc:h2:mem:<name>;DB_CLOSE_DELAY=-1`, never `file:` or `tcp:`.
2. Schema from the entities (`spring.jpa.hibernate.ddl-auto=create-drop`) or from `schema.sql`; seed from `data.sql` or a
   `CommandLineRunner`/`ApplicationRunner`, with fixed ids and literal values (no random, no clock).
3. The seed runs before the web server accepts requests. Readiness is `/actuator/health` reporting `UP`, which includes
   the datasource check, so a failed seed that stops the context or a missing table never reports `UP`.
4. No Flyway/Liquibase against a file database; no secret or host in `application*.properties`.
5. Tests only through HTTP; they must not depend on rows created by other tests unless they clean up.

## Local IDE and restarts

The embedded database is part of the service process. Locally (`dotnet run`, `dotnet watch`, `mvn spring-boot:run`, the
IDE run button) **every restart recreates the schema and the seed and discards what the previous run wrote**, exactly as a
graded attempt does. This is by design:

* Stopping, crashing or hot-reloading the service loses the data; there is nothing to recover and nothing to commit.
* `dotnet watch` restarts the process on source changes; rows created by hand through Swagger disappear after each edit.
* A repository must not ship a database file, and must not rely on data surviving between runs. If a student needs data
  for manual exploration it belongs in the seed.
* The local result matches the graded one only if the seed is deterministic (contract above): the same start produces the
  same rows, so a test that passes locally on the seed passes in the sandbox.
