# Composition contract foundation

Status: **wire contract implemented end to end, on by default** (`sandbox.composition.enabled=true`; roll back with `SANDBOX_COMPOSITION_ENABLED=false`). The API
builds manifest v2 and reads result v2; the grader-agent parses manifest v2, announces `composition-v2` and answers
with result v2. Manifest v1, result v1, `grading.yml` v1 and `ScoreCalculator` are untouched: a job whose persisted
inputs carry no composition is byte-identical to before. No runner, image or topology (ports, readiness of running
services) is part of this contract; the sections below are the slices in the order they were built.

## What exists

Package `ar.edu.utn.frc.tup.p4.grading.domain.composition` (module `api`):

| Type | Role |
|------|------|
| `CompositionPlan` | Declared components, the components the professor **selected** (graded) and the component of each suite. Components not selected are support: they may not own suites. No fixed component cap. |
| `PlanViolation` / `InvalidCompositionPlanException` | Why a plan is refused (bad or repeated id, empty or unknown selection, suite on a support or unknown component, selected component without a suite). |
| `CompositionResultValidator` | Strict check of a v2 result against a plan: result schema version must be 2, the reported suites must be exactly the plan suites, each under its component. |
| `ResultRejection` / `ResultCheck` | Why a result must not be scored. No rejection is ever the student's fault (`studentFault()` is always false). |

## Rules that matter

- The professor chooses what is evaluated (`selected_components` of the private `tests/composition-evaluation.json`,
  see Practical `composition-v2.md`). Support components need no tests and carry no suite.
- Component id format is the Practical one: `[a-z][a-z0-9-]{1,30}[a-z0-9]`.
- Each suite belongs to exactly one component, so the scoring identity `(suite, class, method)` does not change.
- A result that is not version 2, or that misses, repeats, adds or mis-correlates a suite, is rejected as a whole;
  it is never scored as a partial v1 result.
- Points, scoring and visibility keep a single owner (`grading.yml`). Nothing here defines weights.

## Not in this slice (needs agreement with Practical and Motor)

Exact manifest v2 keys, result v2 wire keys, who owns points in a composition, capability announcement from the
agent and how the API avoids claiming a job the agent cannot read, readiness, ports, runners and images.

## Internal bridge (second slice, still no wire format)

| Type | Role |
|------|------|
| `CompositionScoring` | Groups the suite scores the existing calculator already produced by graded component. It sums earned and max points; it never defines or recomputes a weight, so `grading.yml` stays the single points owner. |
| `PlanConfigCheck` | The plan suites must equal the suites of `grading.yml`; otherwise `SUITES_DO_NOT_MATCH_CONFIG`. |
| `GradeReadiness` / `ComponentReadiness` / `NotGradableReason` / `CompositionGradeGate` | A composition is gradable only when the plan matches the config, the v2 result passes the validator and **every graded component** is ready. Readiness is decided per graded component from the suites the plan assigns to it (`ComponentReadiness(componentId, reason)`, in declaration order); support components own no suite and are not assessed. Any other outcome is "not gradable" (infrastructure or contract), never a wrong solution and never a partial grade. |
| `ManifestVersionGate` / `ClaimDecision` | Claim rule: v1 always claimable; v2 only when composition grading is enabled **and** the agent declared v2. An agent that declares nothing is a v1 agent and cannot claim a v2 job. |

`ClaimGradingJob` calls `ManifestVersionGate` (see D2 below); composition grading stays disabled
(`sandbox.composition.enabled=false`) until Practical and the agent agree on the rest.

## Manifest v2 boundary (third slice, model and wire shape only)

`GradingManifest` gains an optional `ManifestComposition(components, selectedComponents)` and `ManifestSuite` an
optional `componentId`. The v1 constructors are kept, so every existing caller and the canonical v1 example stay
byte-identical.

| Rule | Behaviour |
|------|-----------|
| No composition | `schema_version` 1, no `components`, `selected_components` or `suites[].component_id` keys. A suite carrying a component is refused. |
| With composition | `schema_version` 2, `components[{component_id}]`, `selected_components[]`, `suites[].component_id`. Every suite must be tagged; the `CompositionPlan` rules decide the rest (unknown or support component, selected component without suite, bad or repeated id). A refused plan never produces a manifest. |
| Points | The wire carries no points, weights or scoring; `grading.yml` stays the only owner. |

`BuildGradingManifest` builds this shape for a job whose persisted inputs carry a composition (see *Persisted
composition input* below); every other job keeps the byte-identical v1 manifest. A broken composition makes the
manifest unavailable (`SANDBOX_MANIFEST_UNAVAILABLE`), never a v1 manifest. Claiming a v2 manifest still needs
`sandbox.composition.enabled=true` and the agent's `composition-v2` announcement (D2 below).

### `source_root` of a v2 job (one container, one project folder)

A v2 job grades every selected component in one container, so it is built from one folder of the student's
repository. `BuildGradingManifest` takes it from the `source_root` the private evaluation declares
(`tests/composition-evaluation.json`, written by Practical from the public `root`) through
`CompositionPlan.sharedSourceRoot()`:

| Selected components | Manifest |
|---------------------|----------|
| none declares `source_root` (or all declare `"."`) | byte-identical to before: `components[{component_id}]` |
| all declare the same folder, e.g. `components/api` | each selected entry is `{component_id, source_root}`; support entries keep only `component_id` |
| they disagree (two folders, or a folder and the root) | manifest unavailable, `invalid composition: SOURCE_ROOTS_DIVERGE`; no folder is guessed |

The agent accepts `source_root` only on selected v2 entries, only when all of them carry the same safe relative
folder, and refuses the manifest otherwise. With it, `GradingFlow` re-roots `source.tar` before any runtime reads
it (`SourceRoot.reroot`): `owner-repo-sha/components/api/src/Exercise/Program.cs` becomes
`owner-repo-sha/src/Exercise/Program.cs`, everything outside the folder is dropped, and links or special entries
keep their type so each runtime refuses them as before. A folder with no file is `source_archive_rejected`, never
an empty or repository-root build. This is what makes a C# web stack challenge (service under `components/api`,
`CS5001` when built from the root) gradable while `sandbox.composition.per-component.enabled` stays off.

Deploy order: the agent first (it reads both shapes), then the API. An older agent that receives a manifest with
`source_root` refuses it (`MANIFEST_REJECTED`, infrastructure error); it never grades the repository root.

Not-gradable vs. wrong solution: a refused plan or a rejected v2 result is a contract/infrastructure outcome
(`NotGradableReason`, `ResultRejection.studentFault() == false`), never a zero for the student.

## Result v2 reader (fourth slice, API side only)

`AgentResultReader.checkAgainstPlan(plan, resultJson)` is the strict counterpart of the lenient `normalized(...)`. It
feeds the existing `CompositionResultValidator`; it does not score and does not touch `normalized(...)`, `score(...)`
or any v1 path (v1 results never carry the v2 keys, and the v2 keys are ignored by the v1 read).

| Input | Outcome |
|-------|---------|
| Missing, blank, unreadable, or non-object JSON | `UNSUPPORTED_RESULT_VERSION` (fail closed) |
| `schema_version` absent, or anything but the integer `2` (`"2"`, `2.0`, `null`, `1`, `3`) | `UNSUPPORTED_RESULT_VERSION` |
| `suites` not an array, or a plan suite not reported | `SUITE_MISSING` |
| Reported suite not in the plan, blank/absent `id`, non-object entry | `SUITE_UNEXPECTED` |
| Same suite reported twice | `SUITE_DUPLICATED` |
| `component_id` absent, non-text, or different from the plan | `COMPONENT_MISMATCH` |

Unlike the v1 read, no malformed entry is skipped. No rejection is the student's fault. The receive flow calls it
(fifth slice below); no runner or image is activated, and points stay owned by `grading.yml`.

## Result v2 in the receive flow (fifth slice, API side only)

`ReceiveGradingResult` now asks a `CompositionPlanSource` (port, `domain.composition`) for the plan of the job before
it scores. The production implementation is `StoredCompositionPlanSource`, which reads the plan back from the
job's persisted inputs (see *Persisted composition input* below). The decision runs only for results that are scored
(`COMPLETED`, `TIMEOUT`, `OOM`); `INFRA_ERROR`/`INTERNAL_ERROR` keep their v1 path, so retry and close behaviour is
unchanged.

| Job | Result | Outcome |
|-----|--------|---------|
| No plan | No root `schema_version` (every v1 result) | Unchanged: lenient read, `grading.yml` score |
| No plan | Any root `schema_version` | Contract violation: closed as `INFRA_ERROR` at once; nothing is scored |
| Plan | Plan suites differ from `grading.yml` suites (`PlanConfigCheck`) | Contract violation: closed as `INFRA_ERROR` at once |
| Plan | `TIMEOUT` or `OOM` with `schema_version: 2` | Scored by `grading.yml`; unreported tests are `NOT_RUN` (D4) |
| Plan | `TIMEOUT` or `OOM` without `schema_version: 2` | Contract violation: closed as `INFRA_ERROR` at once |
| Plan | `COMPLETED` not exactly v2, or suite missing/unexpected/duplicated/mis-correlated (`checkAgainstPlan`) | Contract violation: closed as `INFRA_ERROR` at once |
| Plan | A graded component with unknown compilation, a suite not executed or in `ERROR` (`CompositionGradeGate`) | Component unavailable: requeued once like a retryable `INFRA_ERROR` (issue #555); still unavailable after that retry, closed as `INFRA_ERROR` |
| Plan | Passes all of the above | Scored by the existing `ScoreCalculator` over `grading.yml`, same as v1 |

Infrastructure failure vs. incorrect solution: a result the API cannot grade is **accepted** (HTTP 204) and the job is
closed with a stored agent-shaped `{"status":"INFRA_ERROR","cause":{"code":"results_invalid","detail":"..."}}`, so the
execution ends `INTERNAL_ERROR` with no score and `failure.code` `results_invalid` (`retryable: false`). It is never a
zero, never an HTTP 400 and never leaves the job `RUNNING` for the watchdog. `detail` is fixed text: the rejection
(`composition result: SUITE_MISSING`, `composition plan: SUITES_DO_NOT_MATCH_CONFIG`, `no composition plan:
UNSUPPORTED_RESULT_VERSION`) or every graded component that is not ready (`composition components not ready:
api-a=SUITE_ERRORED`); the refused body is not stored. A wrong solution of a ready composition stays a scored
`COMPLETED`. HTTP 400 `SANDBOX_RESULT_INVALID` is kept only for a body that is not one JSON object. Points, scoring and
visibility keep a single owner (`grading.yml`): the v2 keys only correlate suites with components. Tests:
`ReceiveGradingResultCompositionTest`, `CompositionGradeGateComponentTest`, `AgentResultReaderV2Test`.

### Decisions

- **D1 (result v2 wire keys): adopted.** Root `schema_version: 2` and `suites[].component_id`, mirroring manifest v2.
  Repository evidence does not contradict it: no runner, agent or API code emits or reads a root `schema_version` in a
  result, so the key cannot collide with a v1 result, and that absence is what lets "any `schema_version` without a
  plan" be refused safely. Practical/Motor still have to confirm it; if they pick other names only
  `AgentResultReader.checkAgainstPlan` and `declaresSchemaVersion` change.
- **D2 (capability announcement): implemented, both mechanisms, fail closed.**
  1. *Explicit announcement.* An agent that reads manifest v2 sends `X-Agent-Capabilities: composition-v2` with the
     manifest request (`AgentCapabilities`; comma-separated tokens, exact match, anything else announces nothing).
  2. *Manifest detection.* `ClaimGradingJob` builds the manifest, takes its own `schema_version` (2 exactly when it
     carries a composition) and asks `ManifestVersionGate` before the job is claimed or the job token is consumed.
     v1 is always claimed. v2 needs the announcement **and** `sandbox.composition.enabled=true` (default `false`);
     otherwise `ManifestVersionRefusedException` maps to HTTP 409 `SANDBOX_MANIFEST_VERSION_UNSUPPORTED`, the job
     stays unclaimed for a capable agent and nothing is charged to the student.
  The grader-agent announces `composition-v2,composition-v3` on every manifest request (`GradingApi`; the second
  token is the per-component manifest of docs/app_doc/composition-per-component.md), reads manifest v2 with the
  same plan rules as the API (`ManifestParser`) and answers a v2 manifest with result v2: root `schema_version: 2`
  and every suite tagged with its `component_id` (`AgentResult.forComposition`, applied before the result is fitted
  to `max_result_bytes`). Tests: `ClaimGradingJobVersionNegotiationTest`, `GradingAgentControllerTest`,
  `ManifestParserTest`, `ResultPipelineTest`.
- **D3 (dispatch while disabled): refused before the run.** With `sandbox.composition.enabled=false` no agent can
  claim a v2 manifest, so `PendingJobStep` ends a composition job `INFRA_FAILED` (`invalid_grading_config`,
  "composition grading is disabled") instead of starting a run that would only reach the not-claimed watchdog.
- **D4 (TIMEOUT and OOM): scored like v1.** The runner stops before it reports suites, so a v2 `TIMEOUT` or `OOM`
  is only checked for `schema_version: 2` (and the plan against `grading.yml`); its unreported tests count as
  `NOT_RUN`. It stays the student's outcome, never an `INFRA_ERROR`.

## Persisted composition input (option A, agreed with Practical)

The plan of a job is read from what the job already persists; no parallel manifest exists.

| Input | Where | Holds |
|-------|-------|-------|
| `tests/composition-evaluation.json` | stored `grading_job.tests_tarball` (Practical's private evaluation, `tests` branch) | `composition_version: 2`, `selected_components[]`, `components[].component_id` |
| `suite_to_component` | stored `grading_job.grading_config` (optional root key of `grading.yml`) | suite id to component id; when present it names every suite exactly once |

`CompositionPlanReader` builds the `CompositionPlan` from both: declared components are the evaluation's
`components[].component_id` (a repeated one is `COMPONENT_DUPLICATE`, never merged) plus any selected component
absent from that list, the selection is `selected_components`, and each suite takes its component from
`suite_to_component`. Points, scoring and visibility stay in `grading.yml`.

| Persisted inputs | Outcome |
|------------------|---------|
| Neither | v1 job: no plan, v1 manifest and v1 receive path, unchanged |
| Both, valid | Composition: manifest `schema_version: 2`, strict v2 result check |
| Only one of them | `COMPOSITION_INCOMPLETE` |
| Evaluation not a JSON object with integer `composition_version: 2`, repeated keys, non-array selection | `EVALUATION_INVALID` |
| A suite on an unknown or support component, empty selection, ... | the `CompositionPlan` violation |

`grading.yml` refuses a `suite_to_component` that is not a mapping, names a suite the file does not have, leaves a
suite out, or uses a component id outside `[a-z][a-z0-9-]{1,30}[a-z0-9]`. `PendingJobStep` reads the plan before
dispatch, so a broken composition ends the job `INFRA_FAILED` with `invalid_grading_config` and nothing runs. If the
stored inputs are still broken later, the claim answers `SANDBOX_MANIFEST_UNAVAILABLE` and a delivered result closes
as `INFRA_ERROR` (`composition plan: <violation>`). Tests: `CompositionPlanReaderTest`,
`GradingYamlSuiteToComponentTest`, `StoredCompositionPlanSourceTest`, `BuildGradingManifestCompositionTest`,
`PendingJobStepTest`. A stored tests tarball that cannot be read answers `SANDBOX_MANIFEST_UNAVAILABLE` at the claim
too, never an unmapped server error.

## Publication identity

`POST /executions` takes optional `publication_id` (lowercase UUID) and `publication_revision` (64 lowercase hex),
both or neither, stored for audit in the nullable `grading_job` columns of `V51` (`V49` is PR #679's
`drop_tup_organization_defaults`). `FlywayMigrationConventionsTest` requires a continuous sequence: the agreed order
gives PR #673 (SQL sandbox, now merged) `V50` and this migration `V51`; it was renumbered after #673 merged.
They do not change grading. Practical's own Sandbox client
(`RestSandboxExecutionClient`) does not send them yet.
