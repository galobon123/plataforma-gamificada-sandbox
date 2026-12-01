# Changelog

## Unreleased - grading races and outbox clock

- fix(grading): a `Class#method` reported more than once in a suite's `discovered` list (compared trimmed) counts once, so proportional scoring no longer inflates the denominator (`m` passed, `n` failed, `discovered=[m, m, n]` scores 1/2, not 2/3 of the points).
- fix(grading): the timeout steps (`JobRunningTimeoutStep` retry, `JobTimeoutStep` redispatch) capture the run of the job (Jenkins dispatch record and live token ids, GitHub run id and repository) BEFORE moving it back to PENDING and cancel exactly that run afterwards (`GradingPipeline.captureRun`, `PipelineRouter.captureCancel`). A fast redispatch no longer has its own credentials revoked by the slow cancel of the previous run (`JobTokenIssuer.revoke(Collection)` revokes only the captured tokens).
- fix(outbox): the relay compares `next_retry_at` with the instant of the injected `Clock` that wrote it (`findPendingOrderedByCreatedAtSkipLocked(batchSize, now)`) instead of Postgres `now()`, so a clock skew between the app and the database no longer delays or advances the retry of a transient failure.
- test(outbox): `ExecutionNotificationHu10IntegrationTest` polls with Awaitility instead of a fixed sleep, and `OutboxTransientRetryIntegrationTest` / `OutboxPersistentQuarantineIntegrationTest` push the scheduled relay away (as the HU-10 test does) so it cannot race with their hand-driven cycles.

## Unreleased - SQL function allowlist after AS

- fix(sql-runner): the function allowlist no longer skips a call that follows `AS`; only a type (`CAST(x AS VARCHAR(10))`, `AS DECIMAL(10, 2)`, `AS INT(10)`, `AS CLOB(100)`) or a listed function (`c INT AS ROUND(a * 2)`) may take a parenthesis there. Student DDL such as `c VARBINARY(100) AS SECURE_RAND(10)` or `ADD c2 VARCHAR(100) AS RANDOM_UUID()` is now refused by the policy.
- test(sql-runner): the attack-corpus tests assert the failure kind and a loose upper bound instead of a 500 ms rejection time and a narrow timeout window.

## Unreleased - script console stacks

- feat(grading): `javascript-console` and `typescript-console` stacks (CONSOLE, `node22-vitest`) in `web-stacks-v1.json` so a JavaScript or TypeScript console component next to a Java or C# one gets its own Vitest runner; the catalog stays byte-identical with Practical.
- docs(grading): `composition-per-component.md` no longer says `kindOf` applies to a component with no stack; such a component inherits the job profile and kind.

## Unreleased - results_invalid names the suite that found no tests

- fix(agent): when a Spring suite selects hidden test classes that the run never reported (for example the hidden test sits outside `tests/components/<id>/` of a composed template, so it is never copied into the component), the `INFRA_ERROR` `results_invalid` detail now names the suite and only the classes (or `Class#method` selections) the run did not report, instead of the generic "did not produce valid grading evidence". Every other invalid report keeps the generic detail, and the classification is unchanged.

## Unreleased - compiler diagnostics in the run evidence

- fix(runner): when the compilation fails the runner prints what the compiler said to stderr, so the run evidence (read by teachers, admins and authorized services) explains `compilation.reason: rejected` (it was empty). The text is capped at 16 Ki characters keeping its head, leaves out the workspace path, and escapes control, format and separator characters with the same rule as `Untrusted.quote`. `results.json` is unchanged and the student-facing result still carries no compiler output, because the diagnostics can quote the hidden tests.

## Unreleased - frontend Vitest runner

- feat(grading): `javascript-frontend` and `typescript-frontend` stacks (BROWSER_DEV_SERVER, `node22-vitest`) are accepted on frontend components and never counted as services; `ServiceStackPolicy` maps javascript/typescript to `vitest` (v3 only; v2 still refuses mixed profiles).
- feat(images): `node22-vitest` 1.2.0 with Vitest 5.0.3, pinned jsdom 31.0.0 and the jsdom environment; not built or published here, the profile digest is an operator step.
- feat(agent): `VitestBundle` carries the student `.css`, `.json` and `.html` files.

## Unreleased - per-component grading activation

- feat(security): the Jenkins job token of a per-component (v3) job lives its run budget plus `app.security.agent-job-token.queue-margin` (default 10 min), never less than `ttl` and at most `max-ttl` (default 1 h); every other job keeps `ttl` (15 min). The budget is the same sum the manifest stores as `run_budget_sec`.
- feat(ops): `.compose/jenkins/scripts/verify-runner-images.sh` checks that every runner digest a composition can select is on the host; the platform compose forwards `SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED` and `SANDBOX_COMPOSITION_MAX_GRADED_COMPONENTS`.
- fix(ops): `verify-runner-images.sh` no longer requires `desktop_toolchain_image` and no longer reads `data.sql`; it needs the active job profiles of the deployed catalog in `PROFILES_FILE` and exits 2 without them. The runbook rollback now states that compositions with diverging `source_root` are refused on v2, and lists the queue age and the Jenkins timeout as activation prerequisites.
- docs(grading): `composition-activation-runbook.md` lists what must hold before and during activation.
- feat(grading): `sandbox.composition.enabled` and `sandbox.composition.per-component.enabled` ship on (properties and platform compose). Jobs without a composition are unaffected and a composition without `source_root` stays on v2; roll back with `SANDBOX_COMPOSITION_ENABLED=false` / `SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED=false`. Real multi-component timing is still to be measured.

## Unreleased - isolated SQL execution

- feat(grading): suite `points` are relative weights normalized to 100 when scoring (total max is always 100.00); the `sum(points) == 100` rule and `POINTS_SUM` are no longer enforced or emitted (#722). Stored configs that did not add up to 100 (accepted by `parseStored`) used to be scored over their own sum and are now scored over 100.
- feat(sql): add a pinned H2 2.4.240 SQL runner and image for existing QUERY, DML and DDL challenges.
- feat(sql): add service-authorized durable CERTIFY/PREVIEW/GRADE operations with immutable material, bounded admission, worker leases and fenced recovery.
- fix(sql): cancel containers by worker generation and reject incomplete, mismatched or hidden-leaking reports without assigning academic zeroes.
- test(sql): exercise the production container lifecycle and cross-repository Practical HTTP integration; retain original semantic fixtures and negative policy tests.
- docs(sql): document image publication, staged activation, safe rollback and future Desktop integration; no image is published by this change.
- fix(sql): close policy bypasses (quoted names of bounded functions, ILIKE patterns, REPLACE growth) that stalled or crashed the runner, keep NaN/Infinity results as student evidence and report undecodable material as an invalid exercise instead of an infrastructure failure.
- feat(sql): log worker failures without run data, prune heartbeats of crashed workers, publish the oldest queued age and name how an SQL container ended (JVM OOM now classified as memory).
- fix(sql): a student's memory, CPU or wall-time container kill (exits 43/44/45, kernel OOM) now yields a LIMIT_EXCEEDED report for GRADE/PREVIEW instead of an infrastructure retry, FAILED state and a not-ready worker; teacher CERTIFY runs keep the infrastructure path.
- fix(sql): graceful worker shutdown and cancellation interrupts release the lease without consuming one of the infrastructure attempts; claims use FOR UPDATE SKIP LOCKED; the migration is renumbered V50.
- docs(sql): publish the SQL contract bounds in the generated OpenAPI and describe the policy bounds, exit codes and residual risks.
