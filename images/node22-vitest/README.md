# node22-vitest Execution Profile

Execution image for JavaScript and plain TypeScript challenges: it runs a [Vitest](https://vitest.dev) suite over student code. It is the exact mirror of
[`java21-junit`](../java21-junit/Dockerfile): same layer-1 isolation (`common/supervisor.sh`, `bash-nd`, user `1000:1000`, `/work` as tmpfs, same
entrypoint), same envelope, same clocks and same exit code mapping. Only the language toolchain changes.
Architecture: `doc-sandbox/arquitectura/03-aislamiento.md` and `04-ejecutor.md`.

## TypeScript activation (version 1.1.0)

The image now pins TypeScript 5.9.3 alongside Vitest 3.2.7. The lockfile records package integrity hashes, and the Docker build verifies both versions. The agent includes `.ts`, `.mts` and `.cts` sources and trusted hidden tests in its bundle, while excluding student-owned `*.test.*` and `*.spec.*` files. A trusted TypeScript test adds a runner marker that selects `tsc --noEmit --strict` before Vitest; student files cannot select that phase. The compiler uses fixed command-line options and ignores the student's `tsconfig.json`. The type check skips `vite.config.*` and `vitest.config.*`: they are Node build tooling (they read `process.env`) and the compiler has no Node types. Type and syntax errors receive a compilation-failed result; absent JUnit evidence or zero tests cannot become a passing grade. JavaScript hidden tests keep the existing `node --check` path.

The owner publishes the verified image, then updates the existing `node22-vitest` grading profile to the new image digest. The release helper supports selecting only this image:

```powershell
./scripts/release-runner-images.ps1 -Images node22-vitest -Tag 1.2.0 -Push
```

Pass `-Tag` explicitly: without it the script tags the image `sandbox-<short sha>`, not its version.

Without `-Push` it only builds and reports an unpublished image. Keep the previous profile payload and digest for rollback; restore that digest with the profile admin PUT if the new image fails the deployed canary. Activate Practical only after the new profile and agent are deployed and a passing, failing, type-error, zero-test and timeout canary has run.

The existing published 1.0.0 digest below is the JavaScript-only rollback image, not the new 1.2.0 image. No new digest is recorded until the owner publishes it.

## Frontend grading (version 1.2.0)

Version 1.2.0 grades the JavaScript and TypeScript frontend components of a composition (stacks `javascript-frontend` and
`typescript-frontend` of `web-stacks-v1.json`, schema_version 3 manifests only). Changes from 1.1.0:

- **Vitest 5.0.3**, the version the challenge templates pin (was 3.2.7). TypeScript stays 5.9.3.
- **jsdom 31.0.0**, pinned in `libs/package.json` and the lock with its integrity, and `environment: 'jsdom'` in `libs/vitest.config.mjs` for
  every test: a frontend hidden test gets `document` and `window` without declaring anything. It is global rather than a per-file opt-in so the
  hidden tests of the templates run unchanged; Node globals (`Buffer`, `process`, `fetch`, timers) stay available, and a test that needs the plain
  Node environment asks for it with `// @vitest-environment node`. This also applies to the JavaScript challenges graded by this image.
- Vitest 4 removed `poolOptions`: the single worker thread is now `pool: 'threads'`, `maxWorkers: 1`, `isolate: false` (the same behavior).
- Vitest 4 removed the `onFinished` reporter hook and no longer hands `ERR_WORKER_OUT_OF_MEMORY` to reporters: `libs/oom-guard.mjs`, preloaded
  with `node --import` in the main process, now writes the out-of-memory marker (see Memory).
- The agent bundle (`VitestBundle`) carries the `.json`, `.css` and `.html` files of the student, so `import './app.css'` and
  `import data from './data.json'` resolve.

The Node version is the one of the pinned base image (22.23.4), which satisfies the engines of Vitest 5 (`^22.12.0`) and jsdom 31 (`^22.22.2`).

**Published.** `ghcr.io/2026-p4-be/sandbox-node22-vitest@sha256:9e83472e3ebdf52c632d42f7ae7af3d46616eb91a20da9b53b90a1b802db7e93` (tag `1.2.0`), verified with the
`output-guards`, runner and hostile bundle suites. Migration `V59` repoints the `node22-vitest` profile to it; on a deployed database the
profile admin PUT does the same. Deploy the image together with the agent and the API of the same commit (the agent sends the `runner.sh`
that sets `XDG_DATA_HOME`). Keep the previous digest for rollback.

## How to build

From the repository root (the build context is `images/`, as for the other profiles):

```bash
docker build -f images/node22-vitest/Dockerfile --build-arg IMAGE_VERSION=$(cat images/node22-vitest/VERSION) -t ms-sandbox-node22-vitest images/
```

## Publishing and access

`.github/workflows/build-and-push.yml` builds only the backend; it does **not** build `images/*`. From 1.1.0 this image is published by hand to the
organization registry, as `ghcr.io/2026-p4-be/sandbox-node22-vitest`, the same namespace as the other runner images. See
[Publishing the runner images](../../docs/app_doc/runner-images-release.md) for the steps. Publish from a tree whose `images/node22-vitest` is the one to
publish:

```powershell
docker login ghcr.io   # a token with write:packages
./scripts/release-runner-images.ps1 -Images node22-vitest -Tag 1.2.0 -Push
docker buildx imagetools inspect ghcr.io/2026-p4-be/sandbox-node22-vitest:1.2.0   # field Digest
```

Read the digest back from the registry and record it as `name@sha256:<64 hex>`. Profiles and runners always use the digest, never the tag: a tag can be
overwritten.

**Access model.** The package stays **private**: that is the final decision of the Sandbox and Practical teams. Whoever pulls it needs an account with read
access to the package and a token with `read:packages`, and an anonymous pull is refused.

**Verifying access** on the executor host. The script logs in with the credentials of the operator's environment and accepts only pinned digests:

```bash
GHCR_USER=<user> GHCR_TOKEN=<read:packages token> \
  .compose/jenkins/scripts/pull-runner-images.sh ghcr.io/2026-p4-be/sandbox-node22-vitest@sha256:<64 hex>
```

**Previous image.** Version `1.0.0` remains the JavaScript-only rollback image: `ghcr.io/lautarogperez/ms-sandbox-node22-vitest`, digest
`sha256:0b02a256eb5781468e8233f7013da0f3f8572c83c201806263089442b36c86e0`. That package is **private** and belongs to `usuario-demo`, so a pull without access
answers 403.

On the Jenkins host the same pull is done by `.compose/jenkins/scripts/pull-runner-images.sh` (see `.compose/jenkins/README.md`, "Runner images by digest").

## What a caller must send

Same stdin protocol as `java21-junit`: nonce, runner script length, the runner script (`images/node22-vitest/runner.sh`) and an uncompressed
tar with the bundle. The runner script is not baked into the image, the caller sends it.

## Pre-baked dependencies (`/libs`)

The container runs with `--network none`: there is no `npm install` at run time. Vitest and every transitive dependency are installed at
build time in `/libs/node_modules` with `npm ci --ignore-scripts` from `libs/package.json` and `libs/package-lock.json`. The lock pins the exact
version (**vitest 5.0.3**, **jsdom 31.0.0**, **typescript 5.9.3**) and the sha512 integrity of every package, and the build fails if any of
them is not exactly that version.

`/libs` is owned by root and read-only, and holds four more files: `vitest.config.mjs` (the only Vitest configuration that is ever read),
`oom-reporter.mjs` and `oom-guard.mjs` (see Memory) and `package*.json`.

To update Vitest: change the version in `libs/package.json`, regenerate `libs/package-lock.json` (`npm install --ignore-scripts` in a
`node:22-bookworm-slim` container, npm 10.9 fails to resolve `vitest@4.1.x` at the time of writing), update the version check in the
`Dockerfile` and `VERSION`.

The student project runs against that installation: the runner discards any `node_modules` of the bundle and links `/libs/node_modules` into
`$SANDBOX_IN`, so a bundle cannot replace `vitest` with a package of its own (the equivalent of the libraries going first in the classpath of
`java21-junit`). `vitest.config.*` and `vite.config.*` of the bundle are never read.

## Test layout (JavaScript equivalent of `10-contrato-cli-del-runner.md` §4.1)

- **Source root.** The runner looks for every `.js`, `.mjs` and `.cjs` under the bundle (it does not require `src/`), skipping `node_modules`.
  CommonJS and ES modules both work; `package.json` of the bundle is not required.
- **Test file.** Files that match `**/*.{test,spec}.{js,mjs,cjs}` are the suite. The one G05 generates and commits is
  `generated.test.js`, next to a `grading.yml`, in the same commit as the cases. It imports from `vitest` (`import { describe, it, expect } from 'vitest'`);
  `describe`/`it`/`expect` are also available as globals.
- **`grading.yml` does not reach the runner.** The caller packs only the `.js` files into the bundle tar, never the `grading.yml`.
- **No per-test timeout.** Like JUnit, the clocks of the runner govern (see below), not Vitest's 5 s default. A test that never finishes
  ends the whole run with `WALL_LIMIT`.

## Phases and exit codes

| Phase | What it does | Clock |
|---|---|---|
| 1. Syntax check | `node --check` on every `.js`/`.mjs`/`.cjs` (each file as CommonJS, then as ESM). Does not run student code. | 20 s wall (`timeout 20s`) |
| 2. Tests | `vitest run --config /libs/vitest.config.mjs` with the JUnit reporter | 10 s CPU (`ulimit -S -t 10`, hard 15) and 30 s wall with `SIGKILL` after 5 s (`timeout -k 5s 30s`) |

| Runner exit | Supervisor result | Cause |
|---|---|---|
| `0` + `tool-exit-code` `0`/`1` | `FINISHED` | Tests passed (0) or failed (1) |
| `0` + `tool-exit-code` `1`, empty reports | `FINISHED` | A file does not parse (phase 1) |
| `42` | `COMPILE_TIMEOUT` | Phase 1 timed out or was killed by a signal |
| `43` | `OUT_OF_MEMORY` | A Vitest worker ran out of V8 heap |
| `44` | `CPU_LIMIT` | 10 s of CPU used (`SIGXCPU`, 152) |
| `45` | `WALL_LIMIT` | 30 s wall clock (also when `SIGKILL` had to be sent after 35 s) |
| `137` | `KILLED` | `SIGKILL` before 30 s (cgroup OOM killer on native memory, or the 20 s container brake) |
| `1` | `LAYER2_ERROR` | No `.js`/`.mjs`/`.cjs` in the bundle |

### Memory

Node does not exit with a code of its own when V8 runs out of heap. `node --max-old-space-size` is 75% of `$SANDBOX_MEM_MB` (384 MB on the 512 MB
profile), like `-XX:MaxRAMPercentage=75.0`, and the Vitest worker threads respect it. A worker that dies for lack of memory raises the structured
error `ERR_WORKER_OUT_OF_MEMORY` on its `Worker` object in the main process; `oom-guard.mjs` (preloaded with `node --import`, because Vitest 4+
no longer forwards that error to reporters) and `oom-reporter.mjs` (a Vitest reporter) turn it into the marker `$SANDBOX_TMP/oom.mark` and the runner exits
with `43`. Vitest itself exits with `1` in that case, so without the marker it would be indistinguishable from a failing test.

### Why one process with worker threads

The CPU limit (`ulimit -t`) and the heap limit belong to a process. `vitest.config.mjs` uses `pool: 'threads'` with a single thread (`maxWorkers: 1`) so that the
student code and Vitest share one process: `SIGXCPU` terminates it (152 → 44) exactly as it does the JVM in `java21-junit`.

## Reports

`$SANDBOX_REPORTS/junit.xml`, the JUnit XML of Vitest (`<testsuites>/<testsuite>/<testcase>`; `classname` is the test file and `name` is the
`describe > it` path). It is a different shape than the JUnit Platform XML (`TEST-junit-jupiter.xml`) of `java21-junit`: nobody in this repository parses the
reports (the supervisor packs them raw in `reportsTarGzB64`, decision D22), the consumer does.

## Differences with `java21-junit`

- Phase 1 is a syntax check, not a compilation: there is nothing to compile.
- Phase 1 checks the files 25 at a time on 2 parallel processes (`xargs -P 2`, the container runs with `--cpus 2`): one at a time, 480 files (the tar cap is 500 entries) did not fit in the 20 s and ended in exit 42.
- `ulimit -c 0` before the tests: a Node core dump on `SIGXCPU` takes several seconds.
- `early-exit-zero` and `forged-report` are ported with `process.reallyExit(0)` (`process.exit()` in a Vitest worker is intercepted by Vitest). The forged
  report limitation (same uid, same process) is the same as in Java and is documented in `03-aislamiento.md` §10; the sandbox returns it raw (D22).

## Tests

- `tests/output-guards.sh`: the layer-1 output guards (stdout/stderr caps, inherited descriptors, `/proc/1`) over this image.
- `tests/tar-validation.sh`: the tar validation of the supervisor (entries, path length and depth, links, devices, sparse files, sizes). Needs `python3`.
- `bundles/node22-vitest/verify-runner-bundles.sh`: the functional and hostile bundles through the real layer 1 and layer 2, with the production
  limits (see `bundles/node22-vitest/README.md`).

`IMAGE_TAG`, `SKIP_BUILD=1` and `KEEP_IMAGE=1` work as in the other image tests.
