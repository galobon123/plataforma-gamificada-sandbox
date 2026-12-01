# java21-checkstyle Execution Profile

This profile builds a Docker image that runs Checkstyle over student Java source code. It enforces the rules provided in a single XML configuration file.

## What a caller must send

- **runner script**: Sent on `stdin`. The executor should pass the `runner.sh` script, which locates the config file and invokes Checkstyle.
- **Bundle layout**: A tarball sent on `stdin` (after the runner script), containing:
  - Exactly one `*.xml` file at the root (the Checkstyle configuration).
  - The student's `.java` source files (placed anywhere within the bundle).

## How to build

To build this execution image, run from the repository root (i.e. outside this directory):
```bash
docker build -f images/java21-checkstyle/Dockerfile images/
```

## Tool Exit Codes

This profile adds the following specific internal tool exit codes (chosen by the implementer, not fixed by the docs):
- `50`: Configuration problem (no `*.xml` config found, or multiple configs found).
- `51`: No `.java` sources found.

## Source files that do not parse

Checkstyle stops on a `.java` file it cannot parse: it exits with its own code (254 was observed), writes the exception to stderr and leaves its report file empty. All of that is returned as produced (HU-08); this profile adds no special behavior for that case.

## Memory

The runner starts the JVM with `-XX:MaxRAMPercentage=75.0`: on the profile's 512 MB container that is a 384 MB heap, the minimum measured for the worst case (`03-aislamiento.md` §4, A2). A JVM that runs out of memory leaves a marker through `-XX:OnOutOfMemoryError` and exits (`-XX:+ExitOnOutOfMemoryError`); the runner then exits with `43`, which the supervisor reports as `OUT_OF_MEMORY` (`MEMORY_LIMIT` in the worker) with no tool exit code. A marker is needed because Checkstyle's own exit code is its violation count, so no exit code can be reserved to mean "out of memory".

## Signals

For the same reason, a `137` or a `152` from Checkstyle could be a violation count as well as a signal. The runner starts the JVM through a small `perl` wrapper (perl-base is part of the base image) that records whether the JVM exited or was killed by a signal. A signal is reported as in `java21-pmd`: SIGKILL makes the runner exit with `137` (`KILLED`), and any other signal becomes a runner error (`INTERNAL_ERROR`). SIGKILL covers both the cgroup OOM killer on native memory and the 20 s CPU brake of the container (A1): with `--ulimit cpu=20:20` (soft = hard) the kernel sends SIGKILL, not SIGXCPU. Only a real exit of the JVM is written to `tool-exit-code`, raw.

## Tests

`tests/checkstyle.sh` runs this runner through the real supervisor of the image, with the production limits of the profile (`IMAGE_TAG`, `SKIP_BUILD=1` and `KEEP_IMAGE=1` as in the other image tests). CI runs it on every change under `images/` or `bundles/`.
