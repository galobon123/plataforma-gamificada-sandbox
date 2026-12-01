# Multi-component grading, one container per component

Status: **implemented (#725)** and **on by default** (`sandbox.composition.per-component.enabled=true`; the open items
below that remain are listed at the end of "Known gaps before activating"). Delivered across PR #732 (manifest v3 parsing), #734 (source
slicing), #736 (GET exposure), #738 (`GradingFlow` orchestration, which also carries the per-component result merge and
the suite-to-component mapping first opened as #735 and #737, and the GitHub-wrapper handling first opened as #740;
those three were closed once their commits were included) and #739 (capability announcement), with the follow-ups
#741 (the API accepting and grading a v3 result), #742 (a `NullPointerException` serving a v3 manifest), #744 to
#746 and #749 to #754 (own limits per component, no-hidden-tests skip, manifest suites per runner kind, components
without suites, `source_root` handling and per-component selector validation). This note has been updated to describe what actually shipped, not just what was proposed; see
"Implementation notes" near the end for where the shipped design diverges from the original proposal below, and
"Known gaps before activating" for what is still open. It extends
[composition-contract-foundation](composition-contract-foundation.md) (manifest v2, one component, one container)
with `components[]`, each with its own runner, so a job can grade several backends and frontends in the same run.
See [web-service-grading](web-service-grading.md) and [ephemeral-embedded-database](ephemeral-embedded-database.md)
for what a single web-service component already does.

## Scope of this delivery

Only the isolated path: **every graded component runs in its own container, one at a time, with no shared network
and no live calls between components.** This already satisfies the issue's stated objective ("each selected
component is really corrected, the result is shown per component") with the least cost: the host's concurrency is
unchanged (`GRADER_AGENT_CAP`, same as today), because at most one container of a job is alive at any instant.

| Decision (#725) | In this delivery |
|---|---|
| D1: an isolated frontend (Vitest + jsdom **and** Angular) | Yes. Practical confirmed Angular must be gradable from the start (it is already offered at challenge creation). Angular's image is contingent on E4 (sandboxed build: no network, read-only rootfs, tmpfs `noexec`, pid limit); if E4 fails, Angular stays excluded from the catalog and this is reported back on #725 to re-decide, but the rest of the delivery does not wait on it. |
| D3: a component's hidden tests run inside its own container | Yes (same as `dotnet_web`/`java_web` today) |
| D4: a failed or unreachable component loses its own grade | Yes, scoped down from the issue's proposal: **only the component that does not compile or does not start loses its grade. Its `depends_on` (if any) are graded normally**, because isolated components never call each other, so a dependent's own tests cannot be affected by a dependency's failure (confirmed by Practical: cross-component calls are simulated in the tests, never real). `depends_on` is still accepted and persisted for forward compatibility with a D2 phase, but it has no grading effect in this delivery: no cascading zero, no `SKIPPED_DEPENDENCY`. |
| D7: suite-to-component mapping and points stay in `grading.yml` | Yes, reuses `suite_to_component` (already implemented, see `GradingYamlParser.SUITE_TO_COMPONENT`) |
| D2: live cross-service suites | **Settled: not needed.** Confirmed by Practical on #725 — cross-component calls are simulated in the tests. No requirement for it was found anyway among the issue's own antecedents (#600, #677, #678, #695, #698, #706 in this repo; #340, #463, #485 in `tpi-practical-challenge`) or its own acceptance criteria. |
| D5: how many backends/components at once | Not a concurrency question anymore (no component is ever simultaneous with another): see *Component limit* below for the cap that replaces it. |
| D6: service discovery between live components | Moot without D2. Kept here only as a confirmed, ready-to-use design (loopback alias inside a shared `--network container:<owner>` namespace, verified with a real Docker run) for if a future D2 is ever picked up — not part of this delivery, nothing in it is built now. |

## Component limit (replaces D5, since there is no concurrency to cap)

A serial job needs a cap for **total wall-clock time**, not for simultaneity. Per-container hard numbers (verified):
backstop 55 s, absolute deadline 63 s (`SupervisedSpec`, `images/common/supervisor.sh`). Assuming ~5-10 s of
orchestration overhead between containers (bundle slicing, tar transfer, result merge — all in-process, not
measured yet), the container deadlines alone come to `4 × 63 s + 3 × 10 s ≈ 282 s`. That is not the budget the
manifest declares, though: `run_budget_sec` is `timeout_sec + 30` per component, and `timeout_sec` can be up to
120, so 4 components can budget up to `4 × (120 + 30) = 600 s`, before counting checkout and startup. This
delivery proposes **a maximum of 4 graded components per challenge**, which:

- reaches, in the worst case, exactly the widest Jenkins pipeline timeout this repo's own `verify-jenkinsfile.sh`
  checks for (`timeout(time: 10, unit: 'MINUTES')`), and exceeds the 5-minute one
  (`timeout(time: 5, unit: 'MINUTES')`) — **which stage each of the three declared timeouts (1/5/10 min) actually
  guards is not visible from this repo** (the Jenkinsfile itself lives in a private repo), so it is unconfirmed
  that the cap fits; it should be re-checked against the real pipeline, and the cap lowered if it does not, before
  Practical raises its own limit (runbook prerequisite 7);
- the GitHub Actions timeout for the same run is not in this repo either (the workflow that invokes the agent is
  external); same caveat applies there;
- matches a realistic scope for a composed challenge (one or two backends, one or two frontends) without inventing
  a number disconnected from any real exercise.

If a real run under E2 conditions shows a type (Angular, Spring+JPA) taking meaningfully longer than the 55 s
backstop allows, that type is rejected at creation instead of raising the backstop (which needs republishing every
image), and the component count stays at 4.

## Why `schema_version: 3`, not v2 with more keys

Manifest v2 already means "one container, suites tagged by component" (`ManifestCompositions.COMPONENT_KEYS =
Set.of("component_id")`, strict: any other key is refused). Reusing v2 for "one container **per** component" would
redefine what v2 already means for every job claiming it today. `schema_version: 3` keeps v1 and v2 byte-identical
and lets a v2-only agent fail closed on a v3 job, the same way a v1 agent fails closed on v2 today.

## Persisted inputs (unchanged shape, two new optional keys)

- `tests/composition-evaluation.json` (`composition_version: 2`, see Practical `composition-v2.md`): each entry of
  `components[]` may now carry `source_root` (relative path of that component inside the student's repo; `"."` when
  absent) and `depends_on` (list of `component_id`; `[]` when absent). Hidden tests already live in
  `tests/components/<id>/` (`CompositionPlanReader`).
- `component_stacks` of the dispatch request (`CreateExecutionRequest`): unchanged, still decides the runner per
  component (`ComponentStackAuthority`). A component without a stack uses the job's own profile, as today.
- `web-stacks-v1.json`: gains `javascript-frontend` and `typescript-frontend` (mode `BROWSER_DEV_SERVER`, profile `node22-vitest`),
  Angular's stack is still pending its runner (see D1 above).

Compatibility: no `suite_to_component` and no evaluation file → v1 job, byte-identical manifest. Composition without
`source_root`/`depends_on` → v2 job, byte-identical to today.

## Manifest `schema_version: 3`

```json
{
  "schema_version": 3,
  "job_id": "123",
  "overlay": "TESTS_OVERRIDE_SOURCE",
  "material": { "source": "...", "tests": "...", "tests_path": "..." },
  "result": "/grading-jobs/123/result",
  "selected_components": ["api-a", "web-ui"],
  "components": [
    {
      "component_id": "api-a",
      "source_root": "backend/api-a",
      "tests_root": "tests/components/api-a",
      "depends_on": [],
      "runner": { "image": "...@sha256:...", "kind": "java_web", "limits": { "...": "same keys as v1 runner.limits" } }
    },
    {
      "component_id": "web-ui",
      "source_root": "frontend/web-ui",
      "tests_root": "tests/components/web-ui",
      "depends_on": ["api-a"],
      "runner": { "image": "...@sha256:...", "kind": "vitest", "limits": { "...": "..." } }
    },
    { "component_id": "db-seed" }
  ],
  "suites": [ { "id": "a-basic", "component_id": "api-a", "...": "same as v2" } ]
}
```

- No `runner` at the manifest root: every selected component carries its own. A support component (not selected)
  only carries `component_id` and never runs.
- `ManifestVersionGate` gains a `V3` outcome: claimable only when `sandbox.composition.per-component.enabled=true`
  (new, default `false`, independent of `sandbox.composition.enabled`) **and** the agent announces
  `composition-v3`. An agent that only announces v2 cannot claim a v3 job (`PendingJobStep` closes it
  `INFRA_FAILED`, same as an unsupported v2 job today).

## Result `schema_version: 3`

```json
{
  "schema_version": 3,
  "status": "COMPLETED",
  "compilation": { "status": "OK" },
  "components": [
    { "component_id": "api-a", "status": "COMPLETED", "compilation": { "status": "FAILED", "reason": "..." } },
    { "component_id": "web-ui", "status": "COMPLETED", "compilation": { "status": "OK" } }
  ],
  "suites": [ { "id": "...", "component_id": "...", "status": "...", "discovered": [] } ],
  "tests": [],
  "evidence": {}
}
```

- `components[].status`: `COMPLETED`, `TIMEOUT`, `OOM` or `INFRA_ERROR`. No `SKIPPED_DEPENDENCY`: since no component
  calls another (D2 is settled off), every selected component always runs and is graded on its own, regardless of
  whether a component it declares as a `depends_on` failed.
- **As shipped**, a component's own `compilation` comes from whatever its own container actually reported
  (`ResultPipeline`/`DotnetResults`/`JavaWebResults`, same as a single-component job today). There is no separate
  readiness check or `"service_not_ready"` reason in this delivery — a service that never answers readiness surfaces
  through whatever cause its own supervised runtime already reports for that case today, unchanged. A component in
  `TIMEOUT` or `OOM` carries a synthesized `compilation: {status: "FAILED", reason: "TIMEOUT"}` (or `"OOM"`), since
  the agent gave up before the runner could report a real compilation result; this is a known, accepted limit (see
  "Known gaps" below) rather than a loss of information the design could have kept. Only that component's own suites
  go to `NOT_RUN`; nothing cascades.
- Any component in `INFRA_ERROR` makes the whole job `INFRA_ERROR` (`PerComponentResults.merge` short-circuits as
  soon as it sees one, without running the remaining components); never a partial grade from an infrastructure
  fault. The agent also stops iterating components early in this case (`GradingFlow.gradePerComponent`), so it is
  both a merge rule and a real early-exit in the running job.
- A component in `TIMEOUT` or `OOM` is the student's fault: its own suites count as `NOT_RUN`, same rule
  `composition-contract-foundation.md` already applies to v2.
- The root `compilation` stays for legacy readers: `OK` if at least one selected component compiled; the real detail
  is in `components[]`.
- The merged result is fitted to the **minimum** `max_result_bytes` declared across the job's selected components
  (`GradingFlow.fitToCap`), the same `ResultBudget.fit` mechanism a single-component job already uses — the
  strictest cap any one component declared, applied to the whole merged body.

## Scoring (as shipped, not as originally proposed)

The original proposal above called for a new `AgentResultReader.score(...)` overload that explicitly voids a
component's suites before scoring. **That was not built.** Verifying it against the actual code showed it was not
necessary: `ScoreCalculator.evaluateSuite` already defaults any suite absent from the result to `NOT_RUN` for every
one of its selected tests, and a component that did not compile (or never started) simply contributes no suites to
the merged result (`PerComponentResults.merge` only concatenates suites from components whose own container
produced a `NormalizedResult`). So the existing scoring path already produces the correct score with no change.

What *did* need a per-component fix, because they are **stricter, acceptance-time gates** that run before scoring
and were written for v2's single global compilation flag:

- `CompositionResultValidator.validate` gained an overload taking `Set<String> componentsWithoutSuites` (component
  ids whose own compilation did not succeed) instead of one job-wide `compilationFailed` boolean: a suite's absence
  is excused only when *its own* component is in that set, not whenever *any* component failed to compile.
- `CompositionGradeGate.assess` had the identical gap (it used the merged root `compilation.isCompiled()` to decide
  whether to even look for missing suites) and got the same fix, for the same reason: with `schema_version: 3`'s
  "root compilation is `OK` if any component compiled" rule, a specific failed component could otherwise be judged
  `SUITE_NOT_EXECUTED` forever and the job would never close.
- Both sets are built once, from the result's own `components[]` array (`AgentResultReader.componentsWithoutSuites`),
  and reused for both checks.

`CompositionScoring`/`ComponentScore` remain unused in production, exactly as before this delivery: the GET endpoint
below computes a component's score independently, by grouping the already-computed `suiteScores` by each suite's own
`component_id` from the stored result JSON — it never needed the `CompositionPlan` that `CompositionScoring` requires,
since `suites[].component_id` is already in the wire result.

## `GET /api/sandbox/executions/{id}` (what Practical reads)

`SuiteResponse` gains an optional, snake_case `component_id` (`null` for a v1/v2 job). `ExecutionResponse` gains an
optional `components` field, a list of a new `ComponentResponse(component_id, status, compilation, score)` record
reusing the existing `CompilationResponse` and `ScoreResponse` — the same shapes `ExecutionResponse` already returns
at the job root, now also per component:

```json
{
  "execution_id": "123",
  "status": "COMPLETED",
  "outcome": "GRADED",
  "score": { "earned": 80, "max": 100 },
  "score_ratio": 0.8000,
  "suites": [ { "id": "a-basic", "component_id": "api-a", "status": "COMPLETED", "visibility": "tests" } ],
  "compilation": { "status": "OK" },
  "components": [
    { "component_id": "api-a", "status": "COMPLETED", "compilation": { "status": "OK" }, "score": { "earned": 40, "max": 40 } },
    { "component_id": "web-ui", "status": "COMPLETED", "compilation": { "status": "FAILED" }, "score": { "earned": 40, "max": 60 } }
  ]
}
```

Absent for a v1/v2 execution, same as `score`/`suites` today for a job that never carried composition.

## `source_root` slicing and the GitHub wrapper

`source.tar` carries the same `owner-repo-sha/` top-level folder every GitHub tarball download does — confirmed
directly against `gh api repos/<owner>/<repo>/tarball/<ref>`, the same wrapper `TestsArchive` already strips for
`tests.tar`. The grader-agent's slicing by `source_root` (`SourceArchive.fill`'s sourceRoot overload, and
`SourceArchive.repack` for a supervised runtime's raw-bytes path) skips this one leading segment before matching the
prefix, the same way `TestsArchive.underPrefix` already does. This was missed in the first version of the slicing
code (#734) and fixed once found in cross-review (#740); if a future change touches either method, keep the skip —
without it, slicing by `source_root` silently extracts nothing for every real job.

## `source_root`: single source of truth

Sandbox never reads `.tpi/composition.json` — it only ever reads the stored `tests/composition-evaluation.json`
tarball and the stored `grading_config` (`StoredCompositionPlanSource`). `.tpi/composition.json` is not visible to
Sandbox at all, by design (Sandbox only trusts what Practical persists through the existing dispatch/evaluation
inputs). So the single source of truth is `.tpi/composition.json`'s `root` on the Practical side; Practical copies
it into `source_root` of `composition-evaluation.json` when it builds the tests tarball, the same way it already
derives other composition-evaluation fields from its own domain model today. Sandbox does not need, and will not
read, a second file.

## Frontend static: out of this delivery

No runner kind exists for it today, and none is proposed here: a static frontend has no compile/test step a
`javac`/`mvn`/`vitest`-style runner can drive, it would need a different grading mechanism entirely (rendering,
visual or DOM assertions without a build step), which is a separate, unscoped problem. Unlike Angular, nothing in
the issue, the catalog or Practical's answer treats it as required for this entry. It stays excluded until someone
proposes a concrete runner for it.

## Hidden test exposure: accepted, unchanged

Running a component's hidden tests inside its own container (D3) keeps the exposure `web-service-grading.md:207-209`
already documents for every existing web-service job today (`dotnet_web`, `java_web`): the service and the hidden
tests share the same container and the same OS user, so a hostile service could in principle read the hidden test
sources. This delivery does not change that: each component gets exactly the same per-container contract that
`dotnet_web`/`java_web` already run today, nothing new is introduced, so there is nothing new to accept here.

## Implementation notes (where the shipped design differs from, or adds to, the proposal above)

- **Per-component tool snapshot freeze happens at dispatch, not at accept.** The job's own frozen `tool_snapshot`
  is still taken at accept time, same as every job; but a *component's own* profile/image (when it differs from the
  job's own profile) cannot be known until the composition plan resolves, which only happens at dispatch. So
  `PendingJobStep.freezeComponentSnapshots` resolves and freezes each differing component's catalog data into a new
  `component_tool_snapshots` column at that later point, reusing the catalog lookup once per distinct profile id.
  This mirrors, and is consistent with, the existing `tool_snapshot` freeze-at-accept precedent (HU-12.3-T2):
  a job's own manifest must never re-read a possibly-changed live catalog on a later claim or retry.
- **`GradingFlow` dispatches each component by its own `runner.kind`**, not just JUnit: `dotnet`, `dotnet_web` and
  `java_web` components go through the same supervised-runtime path (`SupervisedRuntime`, bundle assembly, the
  layer-1 supervisor) a single-component job of that kind already uses today, built per component instead of once
  for the whole job. `vitest` is reachable through the `javascript-frontend` and `typescript-frontend` stacks (and a
  javascript or typescript component without a stack): see "Frontend grading (Vitest)" below. Before them it was
  not exercised.
- **A component's own infra-level failure (archive rejected, runner unavailable, etc.) becomes that component's own
  `INFRA_ERROR` outcome**, not an exception that aborts the whole flow the way a single-component job's failure does
  today (`GradingFlow.runComponent` catches it). The merge then decides whether the whole job becomes `INFRA_ERROR`
  (it does, per the rule above). After publishing, if the merged result is `INFRA_ERROR`, `GradingFlow` still
  propagates a `GradingFlowException` so the agent process exits non-zero — the result is correct either way, but
  without this the process's own exit code would misreport a real infrastructure failure as a clean run.

## Known gaps before activating `sandbox.composition.per-component.enabled`

Found in a cross-review of this delivery; none of these block correctness of what is implemented, but each is a real
reason not to flip the flag yet:

- **Stale-job watchdog assumed one `timeoutSec` for the whole job: resolved by `run_budget_sec` (#747).** When the
  agent claims a v3 job, `ClaimGradingJob` stores in `grading_job.run_budget_sec` the sum, over the selected
  components, of each runner's `timeout_sec` plus 30 s (the agent kills a container at its `timeout_sec` + 20 s of
  startup + 10 s of kill margin, `RunnerContainer`); `findStaleRunning` uses it instead of the configured timeout,
  and v1/v2 jobs keep a NULL budget and the previous rule. A retry clears it together with `claimed_at`.
- **On Jenkins, the per-job token must outlive the whole serial run: resolved.** The token is issued once at dispatch
  (`JenkinsGrader`) and the agent never renews it (`JobTokenCredentialProvider`); its expiry is checked on every call,
  including the result post. The lifetime now depends on the job. A job that will get a v3 manifest (a composition plan
  with `source_root` on every selected component, per-component grading on) has its token issued by
  `JobTokenIssuer.issueForRun` with `run budget + app.security.agent-job-token.queue-margin` (default `PT10M`, for the
  Jenkins queue wait), never below `app.security.agent-job-token.ttl` (default `PT15M`) and never above
  `app.security.agent-job-token.max-ttl` (default `PT1H`, at most `PT2H`). The run budget is computed at dispatch by
  the function the manifest uses for `run_budget_sec` (`GradingManifest.runBudgetOf`, with the limit choice of
  `ComponentRunBudget` shared with `BuildGradingManifest`), so the two cannot drift, including a `grading.yml` limits
  override. Every other job (v1, v2) keeps exactly `ttl`. `JobTokenAgentAuthenticator` accepts lifetimes up to
  `max-ttl`. Tokens keep their single-use claim. A run whose budget plus margin exceeds `max-ttl` still gets
  `max-ttl`, so keep `max-graded-components` times the component timeout within it. GitHub Actions authenticates with
  OIDC on every call and is not affected.
- **A job without a `source_root` stays on `schema_version: 2`: resolved (#749).** `BuildGradingManifest` keeps v2
  when a selected component does not declare `source_root` (it logs that it retained v2), so an existing, working v2
  job is not moved to v3.
- **A selected component with no hidden tests: resolved on the agent side (#745, #751).** The agent skips that
  component's container and reports a `no hidden tests` result for it (`GradingFlow.noHiddenTestsResult`) instead of
  aborting the flow. Whether the challenge should instead be rejected at publish time is still a product decision.
- **Frontend stacks (Angular, plain JS/TS) are not in `web-stacks-v1.json`.** `node22-vitest` exists but does not
  declare `jsdom` as its own dependency; Angular has no stack id, no image, and E4 (the sandboxed-build experiment
  the original D1 decision made this feature's Angular support contingent on) has not run. This is cross-team with
  Practical, tracked outside this document.
- **How several component images reach one ephemeral Jenkins runner, and real end-to-end timing for the 4-component
  cap**, were not measured as part of this delivery; the component limit above is still the value derived from
  per-container hard numbers, not from an observed multi-component run. **Still open:** activation went ahead
  without this measurement, as a deliberate decision, and the follow-up timing of a real 2-4 component v3 run (to
  confirm or revise `max-graded-components`) is pending.
  Two timing prerequisites follow from it, both in the activation runbook
  ([composition-activation-runbook.md](composition-activation-runbook.md), prerequisites 6 and 7): the default
  `app.jenkins.max-queue-age=PT3M` cancels queued jobs that wait behind a multi-minute v3 build, and
  `run_budget_sec` (`timeout_sec + 30` per component) can exceed the 5-minute pipeline timeout for 4 components.
  Neither value is changed here; the operator sizes them from a measured run.

**Flags turned on.** `sandbox.composition.enabled` and `sandbox.composition.per-component.enabled` now default to
`true` in `application.properties` and in the compose defaults. Jobs without a composition plan (v1) are unaffected,
and a composition job whose selected components do not all declare `source_root` stays on v2. Rollback is setting
`SANDBOX_COMPOSITION_ENABLED` and `SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED` to `false`
([composition-activation-runbook.md](composition-activation-runbook.md)).

## Confirmed by experiment (kept here for the fase-2 design, not used by this delivery)

A container with `--network none` and `--add-host=<alias>:127.0.0.2` (`ExtraHosts`), joined by a second container
with `--network container:<owner>`, resolves the alias in its `/etc/hosts` and reaches the service bound to
`127.0.0.2:<port>` over HTTP. The Docker proxy does not inspect the `create` body (`NetworkMode`, `ExtraHosts`;
documented residual risk in `.compose/jenkins/README.md`), so this needs no proxy change. This is the D6 mechanism
for whenever D2 is picked up: one component per loopback address inside the shared namespace of a network-owning
container, not a Docker network or a changed proxy allow-list.

## Frontend grading (Vitest)

- Stacks `javascript-frontend` and `typescript-frontend` (`web-stacks-v1.json`, mode `BROWSER_DEV_SERVER`, profile
  `node22-vitest`) are accepted on a FRONTEND component. They are not services: they never count toward the service
  limit and need no readiness probe.
- `ServiceStackPolicy.kindOf` maps `javascript` and `typescript` stacks to `vitest`. It applies only to a component that
  declares a stack: a component with no stack inherits the job profile and its runner kind, whatever its language. To
  grade a javascript or typescript console component next to a Java or C# one, declare `javascript-console` or
  `typescript-console` (mode `CONSOLE`, profile `node22-vitest`) on it. Java and C# stacks keep their kinds.
- Frontend grading is **v3-only**. The v2 single-profile path keeps refusing mixed profiles
  (`STACK_PROFILE_MISMATCH`); a frontend stack is accepted there only on a `node22-vitest` job.
- The agent bundle carries the student's `.css`, `.json` and `.html` files (but not `package.json`, its lock or
  `tsconfig`/`jsconfig`), within the supervisor caps, so a module's imports resolve.
- Image `node22-vitest` 1.2.0: Vitest 5.0.3, jsdom 31.0.0, `environment: 'jsdom'`. Operator step: build and publish
  the image, then update the `node22-vitest` profile digest with the profile admin PUT; no Flyway migration carries it
  until a real digest exists. Until then the stacks resolve to the old image.
- Hidden tests of a frontend follow `tests/hidden/**/*.test.{js,ts}` under the component's tests root.
