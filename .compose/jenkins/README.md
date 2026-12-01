# Jenkins for the Sandbox grader: runbook

One document to start, operate, rotate and diagnose Jenkins. It describes what exists in this
directory and in `docker-compose.jenkins.yml` (HU-5.6-T12, HU-5.7-T1 to T4). Steps that depend on
features that are not built yet are marked **PENDING** with their Taiga reference and are never
described as working. Anything not confirmed in code or in a check is marked **to verify**.

The Sandbox documentation is in Spanish; this runbook is in English. Identifiers and commands are
exact. Commands run from the repository root unless said otherwise.

## Table of contents

1. [What runs where](#what-runs-where)
2. [Host prerequisites](#host-prerequisites)
3. [Variables and secrets](#variables-and-secrets)
4. [Start and stop](#start-and-stop)
5. [Runner images by digest](#runner-images-by-digest)
6. [Rotating secrets](#rotating-secrets)
7. [JENKINS destination, default destination and cutover](#jenkins-destination-default-destination-and-cutover)
8. [Backup of jenkins_home](#backup-of-jenkins_home)
9. [Sweep of leftovers](#sweep-of-leftovers)
10. [Updating Jenkins, plugins and images](#updating-jenkins-plugins-and-images)
11. [Troubleshooting](#troubleshooting)
12. [Threats and mitigations](#threats-and-mitigations)
13. [Residual risks](#residual-risks)
14. [Known limitations and open items](#known-limitations-and-open-items)
15. [Real end-to-end run (HU-5.6-T7)](#real-end-to-end-run-hu-56-t7)
16. [Checks index](#checks-index)

## What runs where

```mermaid
flowchart LR
  API["api<br/>JenkinsGrader"] -->|"buildWithParameters<br/>published port"| CTL["jenkins<br/>controller"]
  CTL -->|"tcp 2375<br/>sandbox-jenkins-ctl"| PA["docker-proxy-agents"]
  PA -->|"create / start / stop"| D[("host Docker daemon")]
  CTL <-->|"WebSocket 8080<br/>sandbox-jenkins-net"| AG["ephemeral agent<br/>(one per build)"]
  AG -->|"unix socket<br/>runner-socket"| PR["docker-proxy-runner"]
  PR -->|"filtered"| D
  AG -->|"https, public URL"| API
```

- `jenkins`: the controller. Configuration and the `grade` job are code (JCasC + Job DSL) in the
  **private** platform repo (`tpi-grading-pipeline`), mounted read-only from `PIPELINE_REPO_DIR`.
- `docker-proxy-agents`: filtered Docker API (TCP 2375, only on `sandbox-jenkins-ctl`) that lets the
  controller create and destroy the agent containers.
- `docker-proxy-runner`: filtered Docker API as a Unix socket (`runner-socket` volume, no network)
  that an agent uses to start the runner of the student code.
- `agent-image` (profile `build`): builds the agent image on the host.
- Networks: `sandbox-jenkins-net` (controller and agents) and `sandbox-jenkins-ctl` (internal;
  controller and `docker-proxy-agents`). Jenkins never joins `sandbox-public`, `sandbox-internal`
  or the network namespace of `mesh`.
- Flow of one grading: the `api` issues a per-job token and triggers `grade` with
  `GRADER_JOB_ID` and `GRADER_JOB_TOKEN`; Jenkins starts an agent; the agent claims the manifest in
  the `api` over the public https URL and runs the runner through `docker-proxy-runner`. The diagram
  of dispatch, build and claim is in `doc-sandbox/arquitectura/02-arquitectura.md`, section 6.

## Host prerequisites

| Need | Detail |
|---|---|
| Docker Engine with the compose plugin | Tested on Engine native (Ubuntu). Docker Desktop differs in `DOCKER_GID` (see below). |
| `DOCKER_GID` | Group id of `/var/run/docker.sock`: `stat -c %g /var/run/docker.sock` (`984` on Engine native, `0` on Docker Desktop). The proxies run as `1000:${DOCKER_GID}`. |
| `GRADER_WORK_DIR` | Absolute directory (e.g. `/srv/grader-work`), owner uid 1000, mode `0700`: `sudo install -d -o 1000 -g 1000 -m 0700 /srv/grader-work`. Agents mount it at the same path as the host because the runner binds host paths. |
| Unprivileged operator | Run compose as a normal user of the `docker` group. Only the firewall script needs root. Never run Jenkins or the proxies as root: compose already sets `user` and `cap_drop: [ALL]`. |
| Root, once | `apply-host-firewall.sh` (iptables rules). Not applied by compose. |
| `iptables-persistent` / `netfilter-persistent` | To keep the rules after a reboot. To verify on the target host. |
| Outbound 443 | From the controller to GitHub (clone of the private repo) and from the host to the registry (image pulls). |
| A public https URL of the Sandbox API | `GRADER_API_BASE_URL`. The agent accepts only https (http only for loopback). |
| Private repo access | A read-only deploy key of the platform repo (see [Rotating secrets](#rotating-secrets)). |

## Variables and secrets

Compose reads `.compose/jenkins/.env` (git-ignored, copied from `.env.example`). **This table is the
authoritative list**: `.env.example` is maintained by the repository owner and may lag behind (see
[Known limitations](#known-limitations-and-open-items)).

| Variable | Required | Default | Meaning |
|---|---|---|---|
| `GRADER_API_BASE_URL` | yes | none | https URL ending in `/api/sandbox/public`. Compose refuses to render without it. |
| `DOCKER_GID` | yes | none | Group of `/var/run/docker.sock` (both proxies). |
| `GRADER_WORK_DIR` | yes | none | Shared work directory, see prerequisites. Also the only bind-mount source the proxies accept. |
| `GRADER_AGENT_IMAGE` | for `agent-image` only | none | Digest-pinned `repo@sha256:<64 hex>` of the published grader-agent image; the agent Dockerfile fails on a blank or tag-only value. |
| `AGENT_IMAGE` | no | `sandbox-jenkins-agent:local` | Name of the agent image built and used by the docker cloud. |
| `GRADER_AGENT_CAP` | no | `2` | Maximum simultaneous agents (`instanceCap`). |
| `RUNNER_SOCKET_VOLUME` | no | `sandbox-jenkins_runner-socket` | Compose-prefixed name of the `runner-socket` volume that the agent template mounts. Change it only if the compose project name changes. |
| `RUNNER_IMAGE` | no | a digest-pinned image in the compose file | Runner image given to the controller. How the pipeline uses it: to verify in the private repo. |
| `JENKINS_PUBLISH_ADDR` | no | `127.0.0.1` | Address where the controller is published. Set it to the bridge gateway (e.g. `172.17.0.1`) when the `api` runs in a container and must reach Jenkins through `host.docker.internal`. |
| `JENKINS_HTTP_PORT` | no | `8081` | Published port. |
| `JENKINS_NET_SUBNET` | no | `172.30.40.0/24` | Subnet of `sandbox-jenkins-net`; the firewall script reads it from the network. |
| `PIPELINE_REPO_DIR` | no | `../../tpi-grading-pipeline` | Checkout of the private repo whose `jenkins/casc` directory is mounted as JCasC. |

Secret files (git-ignored, one value per file, in the `secrets` directory next to this README), used
as compose `secrets:` and never as environment: `admin-password`, `dispatcher-password`,
`platform-repo-deploy-key` (read-only deploy key of the platform repo).

Variables that live in the **api**, not here (set them in the api deployment; names from
`application.properties`):

| Variable | Property | Meaning |
|---|---|---|
| `AGENT_JOB_TOKEN_ENABLED` | `app.security.agent-job-token.enabled` | Accept the per-job token on the agent routes. Default `false`. |
| `AGENT_JOB_TOKEN_KEYS` | `app.security.agent-job-token.keys` | `kid:base64,kid:base64`; each key 32 bytes or more. Never a literal in a file. |
| `AGENT_JOB_TOKEN_ACTIVE_KEY_ID` | `app.security.agent-job-token.active-key-id` | The `kid` used to sign new tokens. |
| `JENKINS_ENABLED` | `app.jenkins.enabled` | Turns on `JenkinsGrader`. It also needs the job-token flag. Default `false`. |
| `JENKINS_URL`, `JENKINS_JOB_NAME`, `JENKINS_USER` | `app.jenkins.base-url`, `job-name` (default `grade`), `user` | Where and as whom the api triggers builds. `JENKINS_USER` is `sandbox-dispatcher`. |
| none (file or env) | `app.jenkins.api-token` | API token of `sandbox-dispatcher`. It has no default and arrives by configtree (`spring.config.import=configtree:/run/secrets/` with a file named `app.jenkins.api-token`) or environment. |
| none | - | The pipeline is chosen per destination (`pipeline_target.kind`), not by a startup variable. See [the destinations section](#jenkins-destination-default-destination-and-cutover). |

Token facts (from `security.agent.jobtoken`): JWT HS256, header `typ` `sandbox-job+jwt` and a `kid`;
claims `iss`, `aud` (`sandbox-grader-job`), `sub` (`job:<job_id>`), `job_id`, `jti`, `iat`, `nbf`,
`exp`; TTL 15 minutes (`PT15M`, allowed `PT1M` to `PT1H`) for a v1 or v2 job; a per-component (v3) job gets its run budget plus `queue-margin` (`PT10M`), never below `ttl` and never above `max-ttl` (`PT1H`, at most `PT2H`); clock skew 30 s; registered in the table
`agent_job_token` and bound to one job. **Single claim**: the token is consumed on the first `200` of
`GET .../grading-jobs/{id}/manifest`; a `409 JOB_NOT_READY` does not spend it; a second manifest
request answers `401 SANDBOX_TOKEN_ALREADY_USED`. It reaches Jenkins only as the masked build
parameter `GRADER_JOB_TOKEN` and is never given to the runner container (empty env, no network).

## Start and stop

Compose command (used everywhere below):

```bash
export COMPOSE="docker compose -f .compose/docker-compose.jenkins.yml --env-file .compose/jenkins/.env"
```

**Start, in this order**

1. Prerequisites and variables above. Create the three secret files.
2. Host firewall (root, once; preview first):
   ```bash
   DRY_RUN=1 .compose/jenkins/scripts/apply-host-firewall.sh
   sudo .compose/jenkins/scripts/apply-host-firewall.sh
   sudo netfilter-persistent save
   ```
   Re-run it whenever a Sandbox network is recreated (its subnet may change) or `JENKINS_NET_SUBNET` changes.
3. Build the agent image on the host:
   ```bash
   GRADER_AGENT_IMAGE=<repo>@sha256:<64 hex> $COMPOSE --profile build build agent-image
   ```
   `GRADER_AGENT_IMAGE` is the image of the `grader-agent` module, pinned by digest. To produce it, from the repository root
   of a tree that contains PR #643 (merge commit `3e9fcdb3`; check with `git merge-base --is-ancestor 3e9fcdb3 HEAD`):
   ```bash
   docker build -f grader-agent/Dockerfile -t ghcr.io/lautarogperez/ms-sandbox-grader-agent:<tag> .
   docker push ghcr.io/lautarogperez/ms-sandbox-grader-agent:<tag>      # prints "digest: sha256:<64 hex>"
   GRADER_AGENT_IMAGE=ghcr.io/lautarogperez/ms-sandbox-grader-agent@sha256:<64 hex> $COMPOSE --profile build build agent-image
   ```
   The push is done by the package owner (`usuario-demo`); `<tag>` is any new tag. The tag `1.0.0` published on 2026-10-12 **predates #643**:
   do not use its digest for `node22-vitest` grading.
4. Pull the runner images by digest ([next section](#runner-images-by-digest)).
5. Start: `$COMPOSE up -d --build`. The controller is healthy when `GET http://127.0.0.1:8081/login`
   answers 200 (the healthcheck takes up to a few minutes on first start).
6. Generate the API token of `sandbox-dispatcher` once from the UI (`/user/sandbox-dispatcher/security`,
   login with `dispatcher-password`) and give it to the api as `app.jenkins.api-token`.
7. Verify (see [Checks index](#checks-index)): `.compose/jenkins/verify-jenkins.sh`, then
   `.compose/jenkins/scripts/verify-isolation.sh`.

**Stop**

1. Stop new dispatches first: set `JENKINS_ENABLED=false` in the api (or keep it and accept that
   dispatches fail with a transient error). A queued build is cancelled by the api through
   `JenkinsGrader.cancel`.
2. `$COMPOSE down`. **Never add `-v`**: it deletes `jenkins_home` (build history, the generated API
   token). The `runner-socket` volume is tmpfs and is recreated on start.
3. Ephemeral agents and runners are not compose services; check for leftovers:
   `docker ps -a --filter name=grader-` and any container still running from the agent image.

## Runner images by digest

Runners start from `RUNNER_IMAGE`-style references pinned by digest. Neither proxy allows
`images/create`, so **an agent cannot pull**: the image must already be on the host. If a digest is
missing, `create` fails and the grader-agent publishes `RUNNER_UNAVAILABLE` (never a zero grade).

```bash
GHCR_USER=<user> GHCR_TOKEN=<token with read access> \
  .compose/jenkins/scripts/pull-runner-images.sh ghcr.io/<owner>/<image>@sha256:<64 hex> [...]
```

- Accepts only `<repo>@sha256:<64 lowercase hex>` with an explicit registry host; tags are refused
  before anything touches Docker. Arguments are required: the digests in use are the catalog's.
- Logs in **on the host** (never inside Jenkins) with `--password-stdin`; the token is never in argv
  or output; `docker logout` runs on exit, also on failure.
- Run it before the **first job** that uses a new digest of the profile catalog, and after adding a
  profile. Check with `docker image inspect <repo>@sha256:<digest>`.

## Rotating secrets

| Secret | Where it lives | Rotation |
|---|---|---|
| Token signing key | api: `AGENT_JOB_TOKEN_KEYS` and `AGENT_JOB_TOKEN_ACTIVE_KEY_ID` (configtree or env, never in the repo) | 1. `openssl rand -base64 32`. 2. Add `kid2:<key>` next to `kid1`, set the active id to `kid2`, restart the api (the properties are read at start; a live reload was not found, to verify). 3. Wait more than `max-ttl` plus skew (1 h 30 s with the defaults; 15 min 30 s if no job is per-component) so every `kid1` token is dead. 4. Remove `kid1`, restart. A token signed with a removed `kid` is rejected as `SANDBOX_INVALID_TOKEN`. |
| `admin-password`, `dispatcher-password` | Files in `secrets` | Replace the file, then `$COMPOSE up -d --force-recreate jenkins`. Run `verify-jenkins.sh` (it logs in as both). |
| API token of `sandbox-dispatcher` | Jenkins user, and `app.jenkins.api-token` in the api | Create the new token in the UI, deploy it to the api and restart, confirm a dispatch works, then revoke the old one in the UI. Order matters: revoking first stops dispatching. |
| `platform-repo-deploy-key` | File in `secrets`; public half is a read-only deploy key of the private repo | `ssh-keygen -t ed25519 -N "" -f <new>`; add the public key to the repo (needs repo admin: a user step); replace the file; recreate the controller; trigger a build and confirm the clone; delete the old key on GitHub. |
| Registry token (`GHCR_TOKEN`) | Operator environment only | Never stored by the stack. Issue a new token and revoke the old one. |

## JENKINS destination, default destination and cutover

**Registering the `JENKINS` destination exists (HU-10.1, HU-5.6-T14).** An administrator creates it with
`POST /api/sandbox/admin/pipeline-targets` and the api uses it on the next dispatch, without a restart:

| Field | Value for `kind = JENKINS` |
|---|---|
| `base_url` | Controller URL, `https` (`http` only with `app.jenkins.allow-insecure-http`). Its host must be in `app.jenkins.allowed-hosts` (default: only the host of `app.jenkins.base-url`). |
| `workflow` | Full job name (`folder/grade`, up to 60 characters, no `.` or `..` segment). |
| `ref` | Fixed `-`; whatever is sent is ignored. |
| `repo` | Optional; only `jenkins/jenkins` is accepted (the column is mandatory, the value is unused). |
| `credential_ref` | Mandatory `env:JENKINS_...`; the variable holds the secret `<user>:<api-token>`. The secret is never stored, returned or logged. |

Rules: several active `JENKINS` destinations are allowed; when a new dispatch has no destination of its
own the api picks the default active one, and with none registered it falls back to `app.jenkins.*`. A
job keeps the Jenkins it was dispatched to, so its cancel and identity do not move when the destination
changes. `is_default` stays on Actions until an administrator changes it. Errors come back as
`422 SANDBOX_PIPELINE_TARGET_INVALID` with `params.errors[]`.

**Per-destination adapter (HU-10.2).** The coordinator no longer picks one pipeline for everything at
start. Each job stores the `pipeline_target` it was dispatched to, and `PipelineRouter` selects the
adapter (`GitHubActionsGrader` or `JenkinsGrader`) from that destination's `kind` on dispatch and again
on cancel. Switching therefore happens per destination: registering an active `JENKINS` target and
assigning it to a challenge routes only those jobs to Jenkins; changing the default target moves the new
jobs, never the ones already in flight. There is no `GRADING_PIPELINE_KIND`/`grading.pipeline.kind`
switch anymore.

Way back to Actions for a destination: deactivate or reassign its `JENKINS` target (or point the
challenge at an Actions target) in the admin of destinations. Jobs already dispatched to Jenkins keep
their `jenkins_dispatches` row (`base_url`, `jenkins_job`, queue item) and are cancelled against the
recorded Jenkins.

## Backup of jenkins_home

Configuration and the `grade` job are code, so `jenkins_home` holds only build history, the queue and
the API token of `sandbox-dispatcher` (generated by hand). Losing it is recoverable
(`verify-jenkins.sh --reset` proves `grade` is recreated), but the API token must be created again.
The archive contains credentials: store it with the same care as the secret files.

```bash
$COMPOSE stop jenkins        # consistent copy; skip it for a best-effort live copy
docker run --rm -v sandbox-jenkins_jenkins_home:/data:ro -v "$PWD":/backup busybox:1.37-musl \
  tar czf /backup/jenkins_home-$(date +%F).tgz -C /data .
$COMPOSE start jenkins
```

Restore: stop and `down`, recreate the volume (`docker volume rm sandbox-jenkins_jenkins_home` only
if you mean it), `tar xzf` into it as uid 1000, `up -d`. The volume name is the compose project
(`sandbox-jenkins`) plus `jenkins_home`. Never `down -v` by accident.

## Sweep of leftovers

The `Jenkinsfile` of the platform repo removes `run-*` from `GRADER_WORK_DIR` at the end of each build
(naming to verify against the `Jenkinsfile`). A crashed agent can leave them behind. Daily sweep of
anything older than one hour, as the owner of the directory (uid 1000):

```bash
find "$GRADER_WORK_DIR" -mindepth 1 -maxdepth 1 -name 'run-*' -mmin +60 -exec rm -rf {} +
```

Example cron entry (`17 3 * * *`, same command, with the directory spelled out). Also look for
leftover containers: `docker ps -a --filter name=grader-` (runners) and agent containers of the
docker-plugin. Do not delete a container of a build in progress: check the Jenkins queue first.

## Updating Jenkins, plugins and images

Rule: **never `latest`, never a tag alone.** Everything is pinned and changes go through a commit.

| What | Where it is pinned | Procedure |
|---|---|---|
| Jenkins controller | `FROM jenkins/jenkins:<lts-jdk21>@sha256:...` in `controller/Dockerfile` | New LTS tag and digest in the Dockerfile; regenerate the resolved list in `controller/plugins.txt` with `jenkins-plugin-cli` (the file pins the required plugins and every dependency). |
| Plugins | `controller/plugins.txt` (docker-plugin `1336.v3711dec712de`, configuration-as-code, job-dsl, ...) | Change versions in the file only; rebuild. Check the JCasC keys against the new versions (they live in the private repo). |
| Agent image | `agent/Dockerfile`: base `jenkins/inbound-agent:<tag>@sha256:...` and `GRADER_AGENT_IMAGE` | Update the digest (the Dockerfile comment shows how to read it); keep the remoting version close to the controller's. Rebuild with the `build` profile. |
| Socket proxies | `wollomatic/socket-proxy:1.13.1@sha256:...` in both services | Change both lines together. |
| Runner images | Catalog digests | [Runner images by digest](#runner-images-by-digest). |

After any change: `$COMPOSE up -d --build`, then `verify-jenkins.sh --reset`, `scripts/verify-docker-proxy.sh`,
`scripts/verify-ephemeral-agents.sh` (needs `PIPELINE_REPO_DIR` and the agent image) and
`scripts/verify-isolation.sh`. Updating a proxy or the plugin can change the Docker API paths used;
a legitimate call that is now rejected shows up in the proxy log (see Troubleshooting).

## Troubleshooting

| Symptom | Likely cause | Check and fix |
|---|---|---|
| Compose refuses with `set DOCKER_GID` / `GRADER_WORK_DIR` / `GRADER_API_BASE_URL` | A required variable is missing | Set it in `.compose/jenkins/.env`. |
| A build is queued and never starts | No free agent: `GRADER_AGENT_CAP` reached; or `docker-proxy-agents` down; or the agent image is missing (the template never pulls) | `$COMPOSE ps`; `$COMPOSE logs docker-proxy-agents`; `docker image ls sandbox-jenkins-agent`; rebuild with `--profile build build agent-image`. A third build waits by design when the cap is 2. |
| The agent starts and fails with 401 on the manifest | Token already used (`SANDBOX_TOKEN_ALREADY_USED`), expired (`SANDBOX_TOKEN_EXPIRED`, more than the token lifetime since the dispatch, 15 min for a v1 or v2 job or the run budget plus `queue-margin` for a v3 job, e.g. long queue), signed with a removed `kid` or a bad signature (`SANDBOX_INVALID_TOKEN`), or `AGENT_JOB_TOKEN_ENABLED=false` in the api (the token then goes to the OIDC validator and is rejected) | Api logs (they never print the token). The job is re-dispatched with a new token by the coordinator; do not retry by hand with an old one. |
| Builds wait for an executor after `docker-proxy-agents` was stopped and started again | The docker plugin keeps provisioning paused for a while after failures, and renews the pause while the proxy is down. Observed on 2026-10-19: a job dispatched about 3 minutes after the restart still got no agent and expired; one sent about 5 to 6 minutes after it ran normally. | Wait about 6 minutes after the restart before sending a submission; no restart of the controller was needed. A job that expires in the meantime ends `INFRA_FAILED`. |
| Persistent `JOB_NOT_READY` (409) on the manifest | The job is not ready on the Sandbox side (not yet in the expected state). The token is not spent and the agent retries | Look at the job in the api (coordinator logs). It is not a Jenkins fault. If it lasts until the token expires, expect the job to fail by expiry: exact job outcome to verify (HU-2.4). |
| `RUNNER_UNAVAILABLE` | The digest is not on the host, or `docker-proxy-runner` is down | `docker image inspect <digest>`; `pull-runner-images.sh`; `$COMPOSE ps docker-proxy-runner`. |
| The run hangs after `create`/`attach` and leaves a `Created` runner container | The agent image carries a `grader-agent` older than the attach fix of PR #362 (see Known limitations) | Remove the container (`docker rm -f`) and expect the build to time out. Then build `grader-agent` from a tree that has #362 and rebuild the agent image (`GRADER_AGENT_IMAGE=<tag>@sha256:<digest> $COMPOSE --profile build build agent-image`; for a local image use `tag@digest`, a bare `repo@digest` is looked up on Docker Hub). |
| The proxy rejects a legitimate call | The allow-list does not cover a path the client now uses (API version prefix `v1.44` on the runner proxy, unversioned paths on the agents proxy) | `$COMPOSE logs docker-proxy-runner` (JSON, `blocked request` with the reason). Allowed calls log only at `SP_LOGLEVEL=debug`. Extend the regex in the compose file only for the exact call, justify it in the commit, re-run `scripts/verify-docker-proxy.sh`. Never use a wildcard. |
| Clone of the private repo fails with `Permission denied (publickey)` | Wrong or revoked deploy key | See rotation; check `secrets/platform-repo-deploy-key`. |
| The api cannot reach Jenkins (connection refused / timeout) from its container | Jenkins published on `127.0.0.1`, unreachable through `host.docker.internal` | Set `JENKINS_PUBLISH_ADDR` to the bridge gateway and recreate. |
| `verify-isolation.sh` fails after the Sandbox was recreated | A Sandbox network got a new subnet | Re-run `apply-host-firewall.sh`. |
| Rules vanished after a reboot or a Docker restart | Rules were not persisted | `sudo netfilter-persistent save` after applying; re-apply now. |
| `listen unix /socket/docker.sock: permission denied` | `runner-socket` is not the tmpfs volume owned by uid 1000 | `$COMPOSE down`, remove the stale volume, `up -d`. |

## Threats and mitigations

How to read the table: "how it is verified" names the script; "residual risk" is what remains
after the mitigation. Details per mitigation are in the headers of those scripts and in `odd/tasks/hu-5-7-*`.

| Threat | Mitigation | How it is verified | Residual risk |
|---|---|---|---|
| docker.sock exposed to Jenkins or student code | Two filtered proxies (`docker-proxy-runner`, `docker-proxy-agents`) are the only containers that mount the socket; route lists per proxy (runner: `create`, `attach`, `start`, `wait`, `kill`, `json`, `logs`, `DELETE`; agents: see below); `SP_ALLOWBINDMOUNTFROM` limits binds to `GRADER_WORK_DIR`; proxies run as uid 1000, read-only, `cap_drop: [ALL]`, `no-new-privileges`, no network (runner) | `verify-docker-proxy.sh` (11 rejected cases, the log, only the proxies mount the socket, watchdog); `verify-ephemeral-agents.sh` (S2 to S5) | The `create` body is not inspected (see [Residual risks](#residual-risks)). |
| Student code escapes or reaches the network | Runner created by `RunnerSpec` with `NetworkMode none`, read-only rootfs, `CapDrop ALL`, `no-new-privileges`, empty env, binds `input:ro` and `output:rw` only under `GRADER_WORK_DIR` | `verify-docker-proxy.sh` (binds outside `GRADER_WORK_DIR` rejected); `verify-token-not-leaked.sh` (runner env and inspect). Network, rootfs and capability flags are set in code (`RunnerSpec`) and covered by its unit tests, not by a script of this directory | A kernel or daemon compromise (see [Residual risks](#residual-risks)). |
| Token theft | HS256 per-job token with `kid`, single claim, 15 min TTL (a v3 job: its run budget plus `queue-margin`, at most `max-ttl`), bound to one `job_id`; reaches Jenkins as a masked build parameter; the runner has an empty environment | `verify-token-not-leaked.sh` (canary not in console, agent logs or runner inspect); `verify-jenkins.sh` (check 4, no secrets in config or `Config.Env`) | The single claim has a known race: two concurrent claims with the same token can both get a `200` (a manifest delivered twice, logged as a WARN). |
| Lateral movement from Jenkins to the Sandbox | Dedicated networks; no Jenkins container on `sandbox-public`, `sandbox-internal` or `mesh`; `DOCKER-USER` and `INPUT` rules for the Jenkins subnet (Sandbox subnets, host ports 5432, 8092, 8093, tailnet, metadata) | `verify-isolation.sh` (membership, `nc -z` negatives, `docker-proxy-agents` unreachable from agents); `apply-host-firewall.sh` with `DRY_RUN=1` shows the exact rules | Rules need root and are applied by a person; without them Docker's own bridge isolation holds most cases but not the host ports. IPv6 is not handled. Control test with a rule removed: PENDING (user). Availability: ACCEPTED, no `pids` limit on agents, so a fork bomb in a compromised agent can exhaust host processes (see [Residual risks](#residual-risks)). |
| Persistence in Jenkins or the agents | One agent container per build (`DockerOnceRetentionStrategy`), tmpfs for the workspace and `/tmp`, uid 1000, no capabilities, `no-new-privileges`, memory limit | `verify-ephemeral-agents.sh` (3 builds = 3 containers, canary in workspace and `/tmp` not visible to the next build, uid, caps, no Docker CLI) | ACCEPTED: agents have a writable root layer (no read-only rootfs) and no `pids` limit (docker-plugin limitation, see [Residual risks](#residual-risks)); persistence is bounded by the container living one build. The controller's `jenkins_home` persists by design. |
| Supply chain (images, plugins, pipeline) | Images pinned by digest (controller, agent base, proxies, runner); plugins pinned in `plugins.txt`; JCasC and the job come from a private repo with CODEOWNERS | `verify-ephemeral-agents.sh` (S6, agent bases pinned by digest). There is no script for the plugin pins or the private repo: review `controller/plugins.txt` and the repo | A compromised upstream image at the pinned digest, or a compromised private repo, runs with the controller's rights. |
| Jenkins UI abused | Published on `127.0.0.1` (or the bridge address) only; no anonymous access; the dispatcher can only read, build and cancel; configuration is code (UI changes are lost on restart); port 50000 not published | `verify-jenkins.sh` (anonymous 403, dispatcher 403 on `configure`, `script`, `manage`, cannot delete the job) | `admin` can do everything; anyone with the host can read `jenkins_home`. |

`docker-proxy-agents` allow-list (final, found with `SP_LOGLEVEL=debug`; the plugin sends unversioned paths):

| Call | Why |
|---|---|
| `GET /containers/json` | The plugin counts its containers (cap) and runs its orphan watchdog; the proxy cannot filter on the query, so the controller can list all containers. |
| `GET /containers/{id}/json` | Inspect after create and start. |
| `GET /images/{ref}/json` | Existence check of the image, done even with `PULL_NEVER`. |
| `POST /containers/create`, `POST .../start`, `POST .../stop` | Lifecycle of the agent. |
| `DELETE /containers/{id}` | Removal when the build ends. |

Not allowed: `images/create`, `exec`, networks, volumes, `info`, `_ping`, and (not needed) `kill`, `logs`, `GET /version`.

## Residual risks

1. **The proxies do not inspect the `create` body.** `Privileged`, `CapAdd`, `NetworkMode`, `Devices`
   and the image are not checked; only the API surface and bind sources are bounded.
2. **The controller can create arbitrary containers through `docker-proxy-agents`**, with binds only
   under `GRADER_WORK_DIR`. Whoever controls the controller (or the private repo that configures it)
   controls what the agents run.
3. **A new catalog digest requires pulling the image on the host before the first job**
   ([Runner images by digest](#runner-images-by-digest)); otherwise jobs end in `RUNNER_UNAVAILABLE`.
4. **A compromise of the Docker daemon or of the host kernel breaks every container-based
   mitigation.** Alternatives, not adopted: rootless Docker, gVisor, Sysbox.
5. **ACCEPTED (user decision, 2026-10-17): agents run without a read-only root filesystem and
   without a `pids` limit.** The docker-plugin 1336 `DockerTemplateBase` exposes user, mounts
   (including tmpfs), devices, memory limit, memory swap, cpus, cpu shares, shm size, privileged,
   security options and capabilities to drop, but no read-only rootfs and no pids limit (checked in
   the controller image).
   - Impact: without a `pids` limit a fork bomb inside the agent could exhaust host processes
     (memory is capped at 768m, processes are not). A writable root layer allows limited
     persistence, bounded by the container living one build.
   - Mitigations in place: uid 1000, all capabilities dropped, `no-new-privileges`, memory 768m,
     writes only to the tmpfs mounts and `GRADER_WORK_DIR`, one build per container, no network
     route to the Sandbox or the database, and student code never runs in the agent: it runs in the
     runner container created by `RunnerSpec` with network none, read-only rootfs and all
     capabilities dropped. The agent runs only trusted code: the `Jenkinsfile` of the private repo
     and the grader-agent.
   - Not covered: a compromised agent or controller has no process cap.
   - Follow-up options, in increasing effort, none decided: (1) `default-pids-limit` in
     `/etc/docker/daemon.json` plus a Docker restart (needs root, applies to every container on the
     host; the Docker version that introduced the option is to verify); (2) check whether a newer
     docker-plugin exposes these options (not verified); (3) an own filtering proxy that rewrites the
     `create` body to force a read-only rootfs and a pids limit, which would also close risk 1.
   - The accepted decision is recorded in PR #358; a follow-up task is to be opened by the
     user's team.

## Known limitations and open items

- **Attach hang through `docker-proxy-runner` (open).** The `attach` flow of the grader-agent hangs:
  the proxy's `101` response carries `Content-Length: 0`, the client returns the connection to its pool
  and `start` is never answered. The decision is a dedicated attach client in `grader-agent`, in a
  separate PR, **merged since** (PR #362, 2026-10-17). With an agent image built on a `grader-agent` that includes
  it, a real grading through this proxy completes (HU-5.6-T7, 2026-10-19); an older agent image still hangs.
  `RunnerContainerIntegrationTest` through the proxy is skipped (its `@BeforeAll` calls rejected GETs).
- **No read-only rootfs and no `pids` limit for agents**: ACCEPTED by the user, see residual risk 5.
- **JCasC lives in the private repo** (docker cloud `grader-docker`, template `grader`, job `grade`).
  This repo cannot change them. Their branch for T3 was local only when T3 closed (to verify it was pushed).
- **`.env.example` is maintained by the repository owner.** `DOCKER_GID`, `GRADER_WORK_DIR`,
  `JENKINS_NET_SUBNET`, `GRADER_AGENT_IMAGE`, `GRADER_AGENT_CAP` and `RUNNER_SOCKET_VOLUME` may be missing; the table above wins.
- **Firewall rules** are applied by hand with root, are not persisted by the script, and do not cover
  IPv6; the control test with a rule removed (T2.4) is pending a root user.
- **TLS between the api and Jenkins** is not in place: `app.jenkins.allow-insecure-http` exists for http
  (open item of T12). **PENDING** for the per-destination adapter (HU-10.2): see above.
- The pre-pivot analysis `doc-sandbox/arquitectura/08-decision-repo-y-jenkins.md` lists the blocking
  rules as "not verified" (section 10). It is not edited; the scripts of this directory supersede it
  for the Jenkins host. [Read it](../../doc-sandbox/arquitectura/08-decision-repo-y-jenkins.md) for the original reasoning.

## Real end-to-end run (HU-5.6-T7)

**Status: a real submission graded through Jenkins reached `COMPLETED` with 100/100 on 2026-10-19, after
three fixes (below).** The automated part is `JenkinsEndToEndIT` (Postgres with Testcontainers and a
simulated Jenkins): dispatch, claim, result, score and `ExecutionCompleted` in the outbox, plus the
negatives over HTTP (expired token, token of the other kind, one build per job, cancel stops the build,
token absent from the logs). The real run below is what proves that a real Jenkins, an ephemeral agent and
the real runner finish a grading.

Evidence of the passing run (API built from `develop`, `JENKINS` destination id 2 assigned to a tests
repository with no earlier submissions, Jenkins build `grade#7`):

| Item | Observed |
|---|---|
| `grading_job` | `state = COMPLETED`, `executor_kind = JENKINS`, `pipeline_target_id = 2`, `score_earned = score_max = 100.00` |
| Run identity | `workflow_run_id = claimed_run_id = jenkins:grade#7` |
| Outbox | exactly one `ExecutionCompleted` row, `PUBLISHED` |
| Timing | dispatched to claimed 10 s (queue plus agent start), claimed to completed 4 s, Jenkins build 15 s |
| Isolation | `scripts/verify-isolation.sh` ended with every check passed; `verify-jenkins.sh` passed with `JENKINS_ENV_FILE` set |
| Score against Actions | the same source and tests commits graded by Actions (jobs 2, 3 and 8) and by Jenkins (job 15): 100/100 and the same 9 tests `PASSED` in every one |

Three problems had to be fixed before it passed, in this order. Each one stopped the job as `INFRA_FAILED`
(`INTERNAL_ERROR` through the API) because the manifest was never requested:

1. The `grade` job cloned `git@github.com:...` over SSH port 22, but the firewall allows only DNS and 443
   from the Jenkins network (`ssh: connect to host github.com port 22: Connection timed out`). Fix: URL
   `ssh://git@ssh.github.com:443/...` plus the host key approved also as `[ssh.github.com]:443`
   (`approvedHostKeys` as a literal block `|-`). Proposed to the private repo in its PR #17.
2. GitHub then answered `Permission denied (publickey)`: the key in `secrets/platform-repo-deploy-key` was
   not registered as a deploy key of the private repo. Fix: the owner registered its public half
   (read-only).
3. The agent started and claimed the manifest, but the runner container stayed in `Created` and the build
   hung (the attach hang of [Known limitations](#known-limitations-and-open-items)). Cause: the agent image
   `sandbox-jenkins-agent:local` had been built on a `grader-agent` image that predates the fix of PR #362.
   Fix: build `grader-agent` again from a tree that has #362 and rebuild the agent image from it. The agent
   image carries the `grader-agent` libraries, so **rebuild it every time `grader-agent` changes**.

Until PR #17 is merged, the change of (1) exists only in the local checkout of the private repo (the
Jenkins compose mounts its JCasC directory).

### Negatives and leak checks on the real stack (2026-10-19)

Same stack, same API, run after the passing submission. The tokens used for the replay cases were read from
the masked build parameter `GRADER_JOB_TOKEN` of finished builds through the admin script console (one
consumed, one expired, so both were dead), kept in files with mode 600 and deleted afterwards. A live token is
never printed.

| Negative | How it was run | Observed |
|---|---|---|
| Token replay | token of the finished build (job 15), `GET .../grading-jobs/15/manifest` | `401 SANDBOX_TOKEN_ALREADY_USED` |
| Expired token | token of a job that never claimed (job 12), older than its TTL (15 min for a v1 or v2 job) | `401 SANDBOX_TOKEN_EXPIRED` |
| Token of another job | token of job 15 on the manifest of job 14 | `401 SANDBOX_INVALID_TOKEN` |
| Token of the other kind | the job token with its header `typ` changed to `JWT` (so it goes to the OIDC validator); a GitHub-style RS256 JWT; no token | `401 SANDBOX_INVALID_TOKEN`; `401 SANDBOX_UNKNOWN_KEY_ID`; `401 UNAUTHENTICATED` |
| Two dispatches of one job | `docker-proxy-agents` stopped so the build waits for an agent; job 18 set back to `PENDING` in the database while `DISPATCHED`, and the coordinator dispatched it again | back to `DISPATCHED` in 5 s; still one build for that job (#10), one `jenkins_dispatches` row, build number unchanged |
| Cancel stops the build | same job left to expire (3 min plus the 60 s sweep) | `INFRA_FAILED`, and Jenkins build #10 ended aborted, "Aborted by sandbox-dispatcher" |

The second dispatch was forced by editing the job state; it is not a path the system takes by itself, so
this is the closest reproduction from outside, not a natural one.

Leak checks:

- `scripts/verify-token-not-leaked.sh job/grade` (canary token, with `JENKINS_USER`, `JENKINS_API_TOKEN`,
  `AGENT_FILTER=ancestor=sandbox-jenkins-agent:local`, `JENKINS_URL`): `PASS`. It checked the console and the
  logs of two agent containers; it observed no runner, because the API rejects the canary before one starts.
- Stronger check with the **real** token of a passing submission (job 16, build #9): while it ran, the agent
  logs (36 reads) and `docker inspect` of the runner (3 snapshots) were collected; afterwards the token was
  read from the build and searched in the build console, the logs of the API, the controller and both
  proxies, the agent logs and the runner inspect: **0 matches in all eight sources**.
- The `Config.Env` of the runner is not literally empty: it holds only the defaults of the image (`PATH`, the Java
  home and version, and the locale variables), with no `GRADER_*` variable. While running it had
  `NetworkMode=none`, `Privileged=false` and `CapDrop=[ALL]`.

### Blockers and who owns each

| Blocker | Why it stops the run | Owner |
|---|---|---|
| Public https URL of the API (`GRADER_API_BASE_URL`, ending in `/api/sandbox/public`) | The agent reaches the API from the Jenkins network and accepts only https. Local `http://localhost` is refused. **Not a blocker when the API is registered in the shared gateway** (hybrid compose, API in the netns of `mesh`): the gateway domain already routes to it and the same value Actions uses works; no tunnel is needed. | Whoever operates the shared server (the team's infrastructure owner). |
| Deploy key of the private pipeline repo (`platform-repo-deploy-key`) and its checkout (`PIPELINE_REPO_DIR`) | The `grade` job loads its `Jenkinsfile` from the private repo (`main`) with this key. **Resolved on 2026-10-19:** the key in `secrets/` (a throwaway pair of T12) had its public half registered as a read-only deploy key by the repo admin; before that the clone answered `Permission denied (publickey)`. Check with `ssh -i secrets/platform-repo-deploy-key -p 443 -T git@ssh.github.com`, which must greet the repo by name. Keep `PIPELINE_REPO_DIR` on `main`: the JCasC of the T12 branch has no agent template. | Owner of the private repo (repo admin adds the public half). |
| SSH to GitHub on port 22 versus the firewall (443 only) | The job clones with `git@github.com:` (port 22); the firewall of HU-5.7-T2 allows only DNS and 443 from the Jenkins network, so the clone times out. Fix in the private repo: URL `ssh://git@ssh.github.com:443/<owner>/<repo>.git` and the same ed25519 host key approved also as `[ssh.github.com]:443` (and `approvedHostKeys` as a `\|-` block). Opening port 22 in the firewall is the alternative, but widens the egress the threat model keeps at 443. Proposed in PR #17 of the private repo (open at the time of writing). | Owner of the private repo (JCasC change by PR). |
| Host firewall (`scripts/apply-host-firewall.sh`) | Without it the agents are not isolated from the Sandbox networks and `scripts/verify-isolation.sh` fails. | A user with root on the target host. |
| `app.jenkins.*` and the job-token flag in the API (`JENKINS_ENABLED`, `AGENT_JOB_TOKEN_ENABLED`, keys) | The API only dispatches to Jenkins with both on. | Whoever deploys the API. |
| A `JENKINS` destination assigned to the challenge of the test submission | Jobs go to Jenkins only through their destination (see [the destinations section](#jenkins-destination-default-destination-and-cutover)). | Sandbox administrator. |
| Attach hang through `docker-proxy-runner` | **Resolved on 2026-10-19 for an agent image built on a `grader-agent` that has the dedicated attach client (PR #362):** a real grading went through the proxy and finished. An agent image built before that fix still hangs, leaving the runner in `Created`; rebuild it. See [Known limitations](#known-limitations-and-open-items). | Owner of `grader-agent`. |

### Checklist

Run it in order and keep the evidence of each step. Do not mark a step done without it.

| # | Step | Expected evidence |
|---|---|---|
| 1 | Prerequisites of [Host prerequisites](#host-prerequisites) met; `.env` complete. | `docker compose` renders without asking for a variable. |
| 2 | Apply the firewall as root, then `scripts/verify-isolation.sh`. | The script ends with every check passed. |
| 3 | Start the stack ([Start and stop](#start-and-stop)) and run `JENKINS_ENV_FILE=$PWD/.compose/jenkins/.env .compose/jenkins/verify-jenkins.sh` (without that variable checks 1 and 4 fail because compose cannot render). If `JENKINS_PUBLISH_ADDR` is not loopback, also pass `JENKINS_URL`. | Controller healthy, anonymous access answers 403, no secrets in the checks. |
| 4 | Deploy the API with `JENKINS_ENABLED=true`, `AGENT_JOB_TOKEN_ENABLED=true`, the signing keys and `APP_JENKINS_ALLOW_INSECURE_HTTP=true` while Jenkins is plain http; register the `JENKINS` destination and assign it to a challenge with **no real submissions**: the assignment is locked (`409`, `EXISTING_REAL_SUBMISSIONS`) once any non-dry-run job exists for the `(tests_repo, tests_path)` tuple, so use a fresh tests repository for the Jenkins run. | `GET` of the destinations shows it active and `GET` of the assignment shows `effective_target_id` of the Jenkins destination; the API starts without errors. |
| 5 | Submit one real attempt (see the body of `POST /api/sandbox/executions` in the Sandbox docs). Note the execution id. | `201`/`202` with the execution id; status `QUEUED`. |
| 6 | Follow the job in the database: `grading_job.state` goes `PENDING`, `DISPATCHED`, `RUNNING`, `COMPLETED`. | `executor_kind = 'JENKINS'`, `workflow_run_id = 'jenkins:<job>#<build>'`, and later `claimed_run_id` equal to it. |
| 7 | Watch the build in Jenkins. | A build of `grade` with the parameters `GRADER_JOB_ID` and masked `GRADER_JOB_TOKEN`; one ephemeral agent container that disappears at the end. |
| 8 | Read the execution through the API. | Status `COMPLETED` with `score.earned` and `score.max`. |
| 9 | Check the outbox. | Exactly one `ExecutionCompleted` row for the execution, with the same score. |
| 10 | Run `scripts/verify-token-not-leaked.sh` against that build. | The token appears in neither console, agent logs nor runner inspect. |
| 11 | Check the negatives on the real stack: replay the token of the finished build against the manifest. | `401` with `SANDBOX_TOKEN_ALREADY_USED`. |

### Score comparison against Actions

The same attempt must score the same on both pipelines. After step 9:

1. Submit the same attempt (same `source` and `tests` repository and commit) with a destination of kind
   `GITHUB_ACTIONS`. It needs a new `Idempotency-Key` and uses Actions minutes of the pipeline repo
   owner: warn them first.
2. Read both executions through the API and compare `score.earned`, `score.max` and the final status.
3. Compare the per-test results of both jobs (`grading_job.result`): the same tests `PASSED`/`FAILED`.
4. Record both execution ids, both scores and the verdict in the Taiga task. A difference is a defect of
   one of the pipelines: do not hide it by adjusting the expected score.

Evidence to attach: the two execution ids, the `grading_job` rows (state, executor, run id, score), the
Jenkins build URL and the outbox row.

## Checks index

| Script | Covers |
|---|---|
| `verify-jenkins.sh [--reset]` | Controller up and healthy, anonymous 403, dispatcher permissions, no secrets, reproducibility from an empty `jenkins_home` |
| `scripts/verify-docker-proxy.sh` | Runner proxy allow-list, rejections, who mounts the socket, watchdog |
| `scripts/verify-isolation.sh` | Networks and host isolation (run after `apply-host-firewall.sh`) |
| `scripts/verify-ephemeral-agents.sh` | Agent proxy, agent image, ephemeral and hardened agents |
| `scripts/verify-token-not-leaked.sh` | The job token does not appear in console, agent logs or runner inspect |
| `scripts/verify-runbook.sh` | This document: names exist, sections, threat table, residual risks, architecture paragraph, `pull-runner-images.sh` |

The last acceptance step is human: someone who did not write this runbook follows it from scratch,
and the gaps they find are fixed here.
