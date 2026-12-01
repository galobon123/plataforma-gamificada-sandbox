# Web service grading (ASP.NET Core and Spring Boot)

Design and status of grading a student web service with hidden HTTP tests. The stack contract is
`test-fixtures/fullstack/web-stacks-v1.json` (ports, commands, readiness path, grading profiles). This note
states what the grader agent implements, what it deliberately does not, and why.

## Binding deployment constraint

Runner containers reach Docker only through `docker-proxy-runner` (`.compose/docker-compose.jenkins.yml`). The
proxy allows `POST containers/create` and `containers/{id}/attach|start|wait|kill`, `GET containers/{id}/json|logs`
and `DELETE containers/{id}`. It does not allow exec, network create, image pull or container listing, and it does
not inspect the create body.

Consequently the only compatible design is **one container, `network none`**: the service is started and the hidden
HTTP tests run inside that same container over loopback (`127.0.0.1:8080`), and readiness is probed inside the
container by the supervised script. The design does not use published ports, a network per attempt, Docker
healthchecks or `docker exec`. Any proposal that needs a second container, a shared network or an exec is out of
contract until the proxy allow-list changes.

## Lifecycle (runner kind `dotnet_web`)

The agent sends the usual layer 1 bundle on stdin; the trusted script is
`supervised/dotnet10-mstest/runner-web.sh`. All phases share the one monotonic deadline that the agent supplies in
`SANDBOX_DOTNET_SECONDS` (at most 50 s, under the supervisor's fixed 55 s backstop).

1. Restore and build of the **hidden test project** (`tests/hidden`, `--locked-mode`, offline NuGet cache) and build
   of the **student service**. The service project file and its lock come from the image (`Microsoft.NET.Sdk.Web`, shared
   framework plus the pinned EF Core SQLite packages, restored `--locked-mode` offline, see
   [ephemeral-embedded-database](ephemeral-embedded-database.md)); the student project file, lock file and MSBuild files
   are never used.
2. Start the built service in the background in its own process group, bound to `http://127.0.0.1:8080`.
3. Readiness: poll `GET /health` with a plain bash `/dev/tcp` request (no curl in the image) until HTTP 200, the
   service process exits, or the readiness window ends. The window is `min(30 s, remaining - 8 s)`; the 120 s of the
   stack contract cannot be honoured under a 55 s backstop and is documented as a known gap.
4. Run the hidden HTTP tests with `TPI_BASE_URL=http://127.0.0.1:8080`, TRX report.
5. Stop the service on **every** path: an `EXIT`/`TERM`/`INT` trap kills the service process group (TERM, then
   KILL). The supervisor additionally sweeps surviving processes after the runner returns.

## Result mapping

| Situation | Script outcome | Agent result |
| --- | --- | --- |
| Student code does not compile | tool exit code 81 | completed, compilation FAILED (same as console .NET) |
| Service never answers 200 in the window | tool exit code 82 | completed, compilation OK, every suite `TIMEOUT`, no tests (scored, all `NOT_RUN`) |
| Service exited before becoming ready | tool exit code 83 | completed, compilation `FAILED` with the reason "the service exited before it was ready" |
| Hidden tests fail | TRX with failures | completed, per-test results |
| Zero tests executed or no TRX | no TRX / empty TRX | `INFRA_ERROR` (`results_missing` / `results_invalid`); zero tests is never a pass |
| Test phase out of time | script exit 45 | suites `TIMEOUT` |
| Build or restore out of time | script exit 42 | `INFRA_ERROR` `wall_clock_exceeded` |
| Out of memory | supervisor result | suites `OOM` |
| Harness failure (setup, restore of the instructor project) | script exit 70 | `INFRA_ERROR` `runner_failed` |
| Supervisor counted surviving processes after a web job | any verdict | `INFRA_ERROR` `service_process_survived`, no result is accepted |

No new wire cause code was added for readiness: those failures are scored as student outcomes on purpose, and the
`api` cause allow-list is unchanged. `ERROR` suites were avoided because the composition grade gate reads `ERROR` as a
runner failure and makes the grade wait; `TIMEOUT` and a failed compilation are the states it scores. The distinction
is the dedicated tool exit codes 82/83, the reason text and the evidence. A slow host can therefore score a healthy
service as unready; the 30 s window is a trade-off, not a guarantee.

The only new wire cause codes are `service_runner_unavailable` (see the Java section) and `service_process_survived` (a web job that leaves processes behind is untrusted). The `api` describes both in `FailureResponse` (neither is retryable) and counts them in the closed set of `GradingCoordinatorMetrics`.

## Bounded logs

The supervisor already caps stdout and stderr at 64 KiB each and base64-encodes them in the envelope. The script
sends the service output through a bounded copier that keeps the first 1 MiB in a file (the rest is read and dropped, so a chatty service neither fills the disk nor blocks) and prints its size and only its last
4 KiB, after the service is stopped, on every path. The phase logs of restore, build and test are printed as in the
console runner.

## Selecting the web path

`runner.kind` is `dotnet_web`. A manifest without the key is still a JUnit job and `dotnet` still runs the console
runner, byte for byte as before. `dotnet_web` reuses the .NET supervised settings (`SANDBOX_DOTNET_SECONDS`, 64 MiB
file limit) and the same suites format (`select.classes` of the hidden MSTest project). The `api` emits the kind only for ajob that asks for it, see the next section.

## Requesting a web service job (api contract)

The profile `dotnet10-mstest` is shared by console and web jobs, so the profile alone never makes a job a web job.
The stack of a component is decided by **Practical's frozen public composition**, which Practical sends with the
execution request that creates the job. This is the only authority:

1. **The dispatch decides.** The optional top-level member `component_stacks` of `POST /api/sandbox/executions`:

   ```json
   "component_stacks": [{"component_id": "api", "stack_id": "aspnet-core-efcore-sqlite"}]
   ```

   snake_case, an array of `{component_id, stack_id}`, omitted when the composition has none. No other member name
   is accepted (the strict reader refuses `componentStacks`, `stackId` or extra keys).
2. **The evaluation file only gets compared.** `tests/composition-evaluation.json` (`composition_version: 2`) may still
   carry `components[].stack_id`; it is never read to decide. If it carries one, it must equal the dispatch stack of the
   same component, otherwise the job is refused with `STACK_DISPATCH_MISMATCH`. An evaluation `stack_id` without a
   dispatch stack for that component is also a mismatch (it can not decide on its own).

Semantics:

- Everything is optional. A request without `component_stacks`, whose evaluation has no `stack_id`, gets exactly the
  manifest it got before: same bytes, same `runner.kind`, same behavior (asserted by the unchanged manifest and
  `PendingJobStep` tests). Only **selected** components are looked at; the stack of a support component is ignored.
- Valid ids are the eight stacks of `test-fixtures/fullstack/web-stacks-v1.json`, which the `api` embeds byte for byte
  (`web-stacks-v1.json` resource, SHA-256 `e84bfc8a...38a5`, pinned by `WebStackCatalogTest`): `java-console`,
  `csharp-console`, `spring-boot`, `spring-boot-jpa-h2`, `aspnet-core`, `aspnet-core-efcore-sqlite`, `javascript-frontend`, `typescript-frontend`. The match is exact
  and case sensitive.
- A console stack (`java-console`, `csharp-console`) keeps the profile's own runner kind.
- A service stack (`mode: HTTP_SERVICE`) makes the manifest carry `runner.kind`: `dotnet_web` for `aspnet-core*` and
  `java_web` for `spring-boot*`. The manifest is `schema_version: 2` as for any composition, so composition grading
  must be enabled and the agent must announce `composition-v2`.
- The stack's `grading_profile` must equal the profile of the job (`dotnet10-mstest` for the ASP.NET stacks,
  `java21-spring` for Spring Boot) and the profile must have the matching own runner kind. Nothing is activated or
  seeded: no profile, image or digest changes.
- Java stacks are emitted as `java_web`, graded by `RuntimeKind.SPRING` (see the Spring section below): the hidden
  tests boot the application inside the one JVM and exercise it over loopback, same single-container contract as
  `dotnet_web`.

### Refusals (never a fallback to a console job)

At **accept time** (HTTP 400 `VALIDATION_ERROR`, nothing is stored): a `component_id` that is not
`[a-z][a-z0-9-]{1,30}[a-z0-9]`, a repeated `component_id`, a missing or blank `stack_id`, more than 32 entries, or a
`stack_id` outside the six ids. The accept call can check this because the stack now travels in the request.

At **processing time**, when the tests tarball is read and before any run is launched: the job ends `INFRA_FAILED` with
failure cause `invalid_grading_config` and the log reason `invalid composition: <code>`. This guard stays because the
declared components only exist in the evaluation file, which the `api` reads when it processes the job. If the same
inputs were somehow read at manifest time, the manifest is unavailable (HTTP 500 `manifest unavailable`, reason in the
log only). The codes (`PlanViolation`):

| Code | When |
| --- | --- |
| `STACK_UNKNOWN` | a dispatch (or evaluation) `stack_id` is not one of the six ids |
| `STACK_DISPATCH_MISMATCH` | the evaluation `stack_id` differs from the dispatch one (or the dispatch has none), or the dispatch names a component the composition does not declare |
| `EVALUATION_INVALID` | an evaluation `stack_id` is present but not a string (null, number, array, object) |
| `STACK_PROFILE_MISMATCH` | an evaluated component's stack runs on another grading profile than the job's |
| `SERVICE_STACK_UNAVAILABLE` | more than one evaluated service, a service next to any other evaluated component, or a profile whose own kind cannot serve the stack |

Multi-service and mixed jobs are refused because one container and one service per job is the only design with
measured limits.

### Persistence

`grading_job.component_stacks` (migration V52, nullable `JSONB`, no default, no backfill) keeps the stacks as a JSON
object `{"<component_id>": "<stack_id>"}` from accept to the end of the job. It is filled at accept (only when the
request declares stacks; otherwise it stays NULL and the job is stored exactly as before), never updated afterwards,
and read in three places: the coordinator claim (`PendingGradingJobsAdapter` gives `GradingJob.getComponentStacks()`
to the processing-time guard), and the claim of the agent and the result acceptance (`StoredCompositionPlanSource`,
which feeds `BuildGradingManifest` and the result reader). A regrade reuses the same row, so the stacks stay.
The idempotency fingerprint includes the stacks, sorted by component, only when present: a request without
`component_stacks` keeps the previous fingerprint byte for byte (asserted by `ExecutionApplicationServiceComponentStacksTest`),
and so does its manifest (asserted by `ComponentStacksRoundTripIntegrationTest`, which compares the wire of a job without
stacks with the one built from a plan that never heard of stacks).

### Deployment order

1. Sandbox grader-agent first: it must understand the runner kinds `dotnet_web` / `java_web` (an agent that announces
   `composition-v2` but predates `dotnet_web` would claim the v2 manifest and reject it at parse time, so the job ends
   with an explicit error, not a wrong grade). Then the Sandbox `api` (this change, including migration V52).
2. Only then Practical enables sending `component_stacks`. The migration V52 runs with the api (Flyway) before any request can carry stacks.
3. No capability token was added: the agent announces `composition-v2` for any manifest v2, and a second token would
   need a change in the agent, in the `api` claim negotiation and in every deployed agent at once, for a failure that
   is already explicit and non-silent. The deployment order above is the control. If a rolling deploy must tolerate
   old agents, add an additive `web-runner-v1` token to `X-Agent-Capabilities` and make the claim skip service
   manifests for agents without it.

## Hidden test injection

Hidden HTTP tests are an instructor-owned MSTest project that travels in `tests.tar` and lands in
`tests/hidden` of the bundle. It never exists in the student tree, is not read from the student repository, and the
evidence never includes its sources. The test project must not reference the student project: it only talks HTTP to
`TPI_BASE_URL`. Its `packages.lock.json` must match the baked NuGet cache (Microsoft.NET.Test.Sdk 18.0.1,
MSTest 4.0.2); packages outside that cache cannot be restored offline.

## Student bundle for `dotnet_web`

Only `.cs`, `.resx`, `.txt` and `appsettings*.json` directly under `src/Exercise/` are kept. Links, `bin`, `obj`,
`TestResults`, project files, lock files, `Directory.Build.*` and `launchSettings.json` are dropped. The service
needs a `Program.cs` (top-level statements, `WebApplication`) and must answer `GET /health` with 200.

## Spring Boot / Java (runner kind `java_web`)

Supported, with a lighter single-process lifecycle than `dotnet_web`: the hidden tests boot the Spring application
inside the same JVM and exercise it over loopback, instead of the agent starting a separate service process and
probing its readiness before running a separate test client. `images/java21-spring` carries the Spring dependency
closure under `/opt/spring/lib` and the JUnit Platform launcher; the student's own `pom.xml`, lock file and Maven
wrapper are never used (`JavaBundle`, same philosophy as the plain Java runner: every `.java` file found is compiled
directly with `javac`, every `src/main/resources` and `src/test/resources` is staged onto the classpath). Measured
CPU for a small exercise: ~25 s, which is why `RuntimeKind.SPRING` gets its own, larger brake
(`SupervisedSpec.SPRING_CPU_SECONDS`) than a plain Java suite.

## Cancellation

There is no cancellation path: a running container is only stopped by its own deadline (agent wall clock, the
supervisor's 55 s backstop). The orphan sweep removes **exited** containers only; a running orphan is not touched.
What is guaranteed: the service process does not depend on the agent surviving. It is started under
`timeout --kill-after=2s <remaining budget + 2 s>`, an independent process that kills it at the job deadline even if
the script is killed with SIGKILL; the EXIT trap kills its process group on every normal path; and the supervisor
sweeps survivors and enforces its 55 s backstop. What is not: an agent crash leaves the container running until the
backstop, and nothing cancels a job on request. A real cancel needs a proxy-allowed `kill` by container name from
the sweep and a job-level cancel signal; that is a separate change.

## Verification and known limits

- Opt-in real image test, no push and no network: build `images/dotnet10-mstest` locally (the test defaults to the
  tag `sandbox-dotnet10-mstest:efcore-local`, override with `-Dsandbox.dotnet.image`) and run
  `./mvnw -B -pl grader-agent -am test -Dtest=DotnetWebContainerIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dsandbox.dotnet.integration=true`.
  Scenarios (`-Dsandbox.dotnet.web.scenarios=`): `pass,fail,compile,neverready,crash,zero,timeout,orphan`. Each one
  also asserts that the supervisor counted zero surviving processes.
- The fixture apps are `test-fixtures/fullstack-web/aspnet` (shared framework only) and `aspnet-efcore` (EF Core SQLite in memory). The hidden project uses
  only the packages baked into the image (Microsoft.NET.Test.Sdk 18.0.1, MSTest 4.0.2); anything else is not in the
  offline cache and would need the image and its lock files extended first.
- The service and the hidden tests run as the same user in the same container. A hostile service can read the
  hidden test sources and write the status or report files while the tests run; this is the same exposure the console
  runner has for student code, and it is not closed by this design.
- The stack contract asks for a 120 s readiness timeout; the effective window is at most 30 s inside a 50 s budget.
- Every phase of a job (restore, build, startup, tests) shares the 50 s budget; a heavy ASP.NET build plus the test
  host measured about 15 s in total on a developer machine for the fixture, so real exercises need headroom.
