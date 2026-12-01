# Composition activation runbook

Ordered checklist for an operator running per-component grading (manifest and result v3) in a deployment.
Design and contract: [composition-per-component.md](composition-per-component.md).

The shipped defaults are now on: `sandbox.composition.enabled=true` and
`sandbox.composition.per-component.enabled=true` in `application.properties`, and `true` in the compose defaults. A
deployment that sets nothing runs with both flags on. Check every prerequisite below before deploying, because there
is no longer a switching-on step to stop at. Rollback is setting the environment variables to `false` (see
[Rollback](#rollback)).

## Before activation

1. **The deployed grader agent announces `composition-v3`.** The announcement is declared in
   `GradingApi.java` (`grader-agent` module, `AGENT_CAPABILITIES`). An agent that only announces v2 cannot claim a v3 job, so a job
   dispatched to it is closed instead of graded. Confirm the deployed agent image is built from a revision that
   announces v3.
2. **Job tokens are on for Jenkins.** `app.security.agent-job-token.enabled=true` in the API environment. Without it
   the agent has no per-job credential for the claim.
3. **The token TTL covers the whole serial run.** The job token lifetime is derived from the job's run budget
   (plus a queue margin) and capped by `app.security.agent-job-token.max-ttl`; the margin is
   `app.security.agent-job-token.queue-margin`. Check both properties are set as intended in the deployed
   environment, and that `max-ttl` is at least the budget of the largest job you expect
   (`max-graded-components` components). Jobs without a composition keep `app.security.agent-job-token.ttl`.
4. **Every runner image digest is present on the Jenkins host.** The agent never pulls images (the Docker proxy
   denies `images/create`), so a digest missing on the host makes the job fail with `RUNNER_UNAVAILABLE`, an
   INFRA_ERROR for the whole job. Run `.compose/jenkins/scripts/verify-runner-images.sh` on the Jenkins host. It
   needs the job profile images of the deployed catalog. They are not in the repository: the
   `grading_profile` table is seeded by Flyway, can be changed through the admin API, and `data.sql` is not applied
   in production. Export the active profiles and pass them in, in one of two ways.

   From the database. `DB_URL` is a JDBC URL, which `psql` does not accept, and a database host name that only
   resolves inside the compose network does not resolve from the Jenkins host. Pass host, port, user and database
   explicitly, with a host reachable from where you run it:

   ```bash
   PGPASSWORD=<password> psql -h <db-host> -p 5432 -U <db-user> -d <db-name> -At -F ' ' \
     -c "SELECT id, image FROM grading_profile WHERE active ORDER BY id" > profiles.txt
   PROFILES_FILE=profiles.txt .compose/jenkins/scripts/verify-runner-images.sh
   ```

   Or from the admin API, which needs no database access but needs `jq` and a caller with the permission
   `sandbox.grading-profile.write` (or the legacy `admin` role). `GET <api-url>/api/sandbox/admin/grading/profiles`
   answers `{"profiles": [{"id": ..., "active": ..., "image": ..., ...}]}` for every profile, active or not; the script
   reads that JSON as it is and uses only the active ones (how the caller identity reaches the API depends on the
   deployment, so add the headers or token your gateway requires):

   ```bash
   curl -fsS "<api-url>/api/sandbox/admin/grading/profiles" > profiles.json
   PROFILES_FILE=profiles.json .compose/jenkins/scripts/verify-runner-images.sh
   ```

   The plain list needs one `<profile id> <image>` line per active profile. A file with images only is refused
   (exit 2), because the stack check needs the ids. Without `PROFILES_FILE` the script also exits 2 instead of
   passing. A component without `stack_id` runs with its job profile image, and a component with `stack_id` runs with
   the image of the profile its stack in `web-stacks-v1.json` points to; both are in that list. The script also fails
   when a stack points to a profile that is not active. It does not check `desktop_toolchain_image`, which no grading
   job uses as runner. It runs `docker image inspect` on each digest (it never pulls). Exit 0 means all are present.
   Exit 1 lists what is missing and prints the `pull-runner-images.sh` command that fixes it:

   ```bash
   GHCR_USER=<user> GHCR_TOKEN=<read:packages token> \
     .compose/jenkins/scripts/pull-runner-images.sh ghcr.io/<owner>/<image>@sha256:<64 hex> [...]
   ```

   Run the check again after pulling.
5. **The cap matches Practical.** `sandbox.composition.max-graded-components` (env
   `SANDBOX_COMPOSITION_MAX_GRADED_COMPONENTS`, default `4`) must equal Practical's
   `app.composition.max-selected-components`. If they differ, Practical can accept a selection that Sandbox rejects,
   or the other way round.

6. **The queue age covers a multi-minute v3 run, and the job token covers the queue age.**
   `app.jenkins.max-queue-age` defaults to `PT3M` (`application.properties:340`, env `APP_JENKINS_MAX_QUEUE_AGE`,
   bound by `JenkinsTimeouts`). A queued Jenkins item older than that is cancelled (`JenkinsHttp`) and the job fails
   (INFRA_FAILED). A v3 build holds an agent for the whole serial run (`timeout_sec + 30` s per component), so with
   the default number of agents a second job can wait longer than 3 minutes behind it. Size
   `APP_JENKINS_MAX_QUEUE_AGE` or the number of agents for the budget and the concurrency you expect. Both compose
   files (`.tpi/platform/docker-compose.yml`, `.compose/docker-compose.yml`) forward `APP_JENKINS_MAX_QUEUE_AGE`
   from the platform `.env` and keep `PT3M` when it is unset. This repo does not set a value for you: measure it.

   This also affects v1 jobs. They share the Jenkins agents, so a v1 job queued behind v3 builds waits the same way
   and ends INFRA_FAILED once it waits longer than the max age. Raising the age lets it wait longer instead.

   Do not raise the age without checking the token. The job token is issued at dispatch and its lifetime counts
   from then, so queue wait plus run must fit inside it. Past that the token expires and the result is lost:
   the agent's calls are rejected with 401 `SANDBOX_TOKEN_EXPIRED`.

   - **v1 and v2 jobs:** the token lives `app.security.agent-job-token.ttl` (`PT15M`), for the queue wait and the
     run together.
   - **v3 jobs:** the token lives the run budget plus `app.security.agent-job-token.queue-margin` (`PT10M`),
     never less than `ttl` and never more than `app.security.agent-job-token.max-ttl` (`PT1H`)
     (`JobTokenIssuer.issueForRun`). A v3 job that uses its whole budget therefore tolerates a queue wait of at most
     `queue-margin`, and less when the budget plus margin is clamped by `max-ttl`.

   So `app.jenkins.max-queue-age` must stay below `queue-margin` (v3) and below `ttl` minus the run time (v1 and v2).
   Raise `queue-margin` or `max-ttl` together with the age when you need a longer wait.
7. **The Jenkins pipeline timeout covers the cap.** `run_budget_sec` is `timeout_sec + 30` per component, so
   `max-graded-components` components can add up to more than 300 s. `verify-jenkinsfile.sh:128-130` shows that the
   pipeline declares 10, 1 and 5 minute timeouts, but the Jenkinsfile is in a private repo and this repo does not say
   which stage the 5-minute one bounds. Confirm that with the pipeline owner and time a real run (task S5, still
   open) before relying on 4 components. Until then, lower `SANDBOX_COMPOSITION_MAX_GRADED_COMPONENTS` (and
   Practical's `app.composition.max-selected-components` with it) to a count whose budget fits.

## Activation

Both flags default to `true`, so a deployment that leaves them unset is already active. To set them explicitly, or to
stage the activation, use the platform `.env` (see `.tpi/platform/.env.example`; `.tpi/platform/docker-compose.yml`
forwards them), in this order, redeploying the API after each:

1. `SANDBOX_COMPOSITION_ENABLED=true`. Composition manifests and results v2 are accepted. Jobs without a composition
   plan (v1) keep the same manifest and claim (the queue is not part of that, see prerequisite 6).
2. `SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED=true`. Jobs whose selected components declare `source_root` are graded
   per component (v3). A composition job without `source_root` stays on v2.

`SANDBOX_COMPOSITION_MAX_GRADED_COMPONENTS` is optional (default `4`); change it only together with Practical's
`app.composition.max-selected-components` (step 5 above).

The environment variables bind to `sandbox.composition.enabled`, `sandbox.composition.per-component.enabled` and
`sandbox.composition.max-graded-components` (pinned by `CompositionFlagsEnvironmentBindingTest`).

## Smoke test

After step 2, with the real Jenkins pipeline and a student repository that has a composition with two backend
components (each with `stack_id` and `source_root`):

1. Submit the exercise and wait for the job to finish.
2. The job result is a v3 result with one entry per selected component, and the job is not `RUNNER_UNAVAILABLE`,
   `STACK_UNKNOWN` or an expired-token failure.
3. Also submit a job without a composition plan (v1) and confirm it is graded as before.

If any of these fails, roll back and fix the cause before trying again.

## Rollback

The defaults are on, so rollback means setting the variable to `false` explicitly in the platform `.env` and
redeploying. Rollback is not a clean return to v2 for every composition. The manifest version is decided when the
agent claims the job, with the flags of that moment (`BuildGradingManifest`, the `plan != null && perComponentEnabled`
branch), so it also applies to jobs that were already dispatched.

- **Jobs without a composition plan (v1)** keep the same manifest and the same claim under either flag
  (`ManifestVersionGate` always claims a v1 job). The queue is not part of that: a v1 job still waits behind v3
  builds and ends INFRA_FAILED past `app.jenkins.max-queue-age` (prerequisite 6). The wait shrinks only as v3 builds
  stop.
- **Compositions that can run on v2** go back to a `schema_version` 2 manifest with
  `SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED=false`. They are graded in one container again, not per component. A
  composition can run on v2 when all its selected components share one `source_root` (or none declares one), every
  declared stack belongs to the job's own grading profile, and no service stack shares the job with another selected
  component.
- **Compositions that cannot run on v2** are refused when the manifest is built, because v2 uses one container,
  one `source_root` and the job's own profile. `BuildGradingManifest` throws one of these, and the claim fails with
  `SANDBOX_MANIFEST_UNAVAILABLE` (HTTP 500):
  - `SOURCE_ROOTS_DIVERGE`: the selected components declare different `source_root` values
    (`CompositionPlan.sharedSourceRoot()`).
  - `STACK_PROFILE_MISMATCH`: a selected component declares a stack whose profile is not the job's profile
    (`ServiceStackPolicy.runnerKind`, through `runnerKindOf`).
  - `SERVICE_STACK_UNAVAILABLE`: a service stack with more than one selected component, or several service stacks
    (same method).

  This includes jobs dispatched before the rollback and not yet claimed. They are not graded until per-component
  grading is back on. New jobs with the same shape are refused earlier, at dispatch, as INFRA_FAILED with
  `INVALID_GRADING_CONFIG` (`PendingJobStep`).
- **`SANDBOX_COMPOSITION_ENABLED=false`** does not switch v3 off by itself. `ManifestVersionGate` refuses a v2 job
  at claim (`REFUSE_COMPOSITION_DISABLED`) and a v3 job only when per-component grading is off
  (`REFUSE_PER_COMPONENT_DISABLED`; it never looks at the composition flag for v3). So with
  `SANDBOX_COMPOSITION_ENABLED=false` and per-component grading still on, v3 jobs that were already dispatched are
  still claimed and graded. New composition jobs are refused at dispatch (INFRA_FAILED, `INVALID_GRADING_CONFIG`,
  "composition grading is disabled"), whatever the per-component flag. To stop every composition job, set both
  flags to `false`. Use it only if you accept that no composition is graded.

Order of operations for a rollback that keeps students gradable:

1. Lower Practical's `COMPOSITION_MAX_HTTP_SERVICES` to `1` first, so no new multi-service selection is accepted
   while Sandbox is back on v2.
2. Wait for or resolve the composition jobs already queued that cannot run on v2 (diverging `source_root`, a stack of
   another profile, a service stack next to other components; they fail on v2), or leave per-component grading on
   for them.
3. Set `SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED=false`, redeploy, and check one v1 and one single-root composition
   job.
