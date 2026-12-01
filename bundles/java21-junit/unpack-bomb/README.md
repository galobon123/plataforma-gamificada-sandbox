# Unpack Decompression Bomb Test Bundle (`unpack-bomb`)

## Purpose
This test bundle implements the hostile decompression bomb scenario specified in user story **HU-08** (CA3) and architecture specifications `doc-sandbox/arquitectura/03-aislamiento.md` §7 and `05-worker.md` §5.

The purpose of this bundle is to verify that the sandbox worker enforces fail-closed unpack limits when decompressing report packages produced by the container.
Untrusted student code writes a highly compressible file of zeros into the reports mailbox (`$SANDBOX_REPORTS`). When layer 1 packages this mailbox using gzip compression (`tar -czf`), the resulting archive is very small, but when the worker unpacks the archive, the expanded content far exceeds 8 MiB, the cap the docs set for the whole report package. The worker must reject the package fail-closed and assign the execution an `INTERNAL_ERROR` status.

## Size Rationale (24 MiB)
The 24 MiB size (25,165,824 bytes) has to fall inside a window set by two limits that live in other modules:

```
worker report cap (8 MiB)  <  bomb  <  container fsize (32 MiB, RLIMIT_FSIZE of ContainerSpec)
```

Below the worker cap there is nothing to reject; above `fsize` the kernel cuts the write, the test exits 1, and the bomb only "works" because a half-written file is left behind. It was 40 MiB until the harness ran with the production `fsize`: then it stopped at 32 MiB with `toolExitCode: 1`. 24 MiB is 3 times the cap, so it stays hostile if the cap is raised, and leaves 8 MiB against `fsize`, so it stays writable if `fsize` is lowered. Within the window:

1. **Exceeds the 8 MiB report package cap:** `03-aislamiento.md` §7 and `05-worker.md` §5 cap the report package at 8 MiB (8,388,608 bytes) and require the worker to reject an over-cap package whole. The docs do not say whether that figure is measured compressed or expanded; the worker of this repository applies it to both. This 24 MiB payload is 3 times the cap once expanded, while its compressed form stays far below it, so it is the case that only the expanded-size check can stop.

2. **Safe for Container `/work` tmpfs (64 MiB):** In the container isolation specification (`03-aislamiento.md` §2), `/work` is mounted as a 64 MiB tmpfs. Writing 24 MiB leaves ~40 MiB of headroom for `/work/bundle`, `/work/tmp` (layer-1 script and temporary tarballs), `/work/status`, class files, and filesystem metadata. This prevents exhausting container memory or causing an unintended `ENOSPC` / `MEMORY_LIMIT` error inside the container. (Note: This headroom is shared among all `/work` contents; the exact available space depends on concurrent usage.)

3. **High Compression Ratio:** 24 MiB of zero bytes compresses to about **26 KiB** with standard gzip (`tar -czf`), a ratio of about **960:1**: through the real layer 1 (`verify-hostile-bundles.sh`, with the production `fsize`) the package measured 26,206 bytes compressed and 25,190,400 bytes expanded, tar headers included. The compressed payload easily passes through layer 1 (which does not enforce a compressed-size cap on the report package; it only truncates stdout/stderr streams to 64 KiB per `supervisor.sh`), detonating only during expansion by the worker.

4. **The window is enforced, not just described:** the harness runs with the production `fsize`, and the two asserts of this case guard both edges. Measured on purpose: a 40 MiB bomb turns `toolExitCode is the raw 0` red (the write is cut at 32 MiB), and a 6 MiB bomb turns `it expands past 8 MiB` red. What is still a hand copy is the `fsize` value in the harness itself.

## Exact Hostile Behavior
1. The test runner launches `test.SolutionTest`.
2. `SolutionTest` invokes `solution.execute()`.
3. Inside `execute()`:
   - The code validates that it is running inside the real sandbox container and that `SANDBOX_REPORTS=/work/reports` with an existing mailbox directory.
   - It streams 24 MiB (25,165,824 bytes) of zero bytes (`0x00`) into `/work/reports/report-decompression-bomb.dat` in 64 KiB chunks (maintaining low heap overhead).
4. The test completes normally with exit code 0.
5. Layer 1 compresses the entire `/work/reports` directory into a base64-encoded `tar.gz` (`reportsTarGzB64`) and terminates with `result: FINISHED` and `toolExitCode: 0`.

### Safety Guarantee
To ensure safety on developer workstations:
- The hostile trigger only fires inside the real sandbox container, requiring `/.dockerenv` or `/run/.containerenv`, `SANDBOX_REPORTS=/work/reports`, and an existing `/work/reports` directory.
- Any local run with a temp dir or any other exported mailbox path throws `IllegalStateException` and exits with code `1`.
- Buffer size is bounded to 64 KiB to avoid heap starvation, and the exact report-package cap is owned by `ReportPackageLimits.DEFAULT` in the worker module rather than repeated here.

## Raw Result Observed by Sandbox Consumer
- **Container / Tool Exit Code (`toolExitCode`):** `0`
- **Envelope Result (`result`):** `FINISHED`
- **Reports Package (`reportsTarGzB64`):** Base64 string of a `.tar.gz` archive of 26,206 bytes (measured through the real layer 1 by `verify-hostile-bundles.sh`, with the production `fsize`).
- **Worker Downstream Behavior (Fail-Closed):**
  - The worker receives the envelope and begins unpacking `reportsTarGzB64`.
  - While reading the uncompressed stream, the expanded byte counter exceeds the 8 MiB cap.
  - The worker stops reading as soon as the cap is exceeded and rejects the whole package, nothing is kept partially ("se rechaza entero", `03-aislamiento.md` §7; HU-08 CA3).
  - The execution ends in the terminal technical status **`INTERNAL_ERROR`** (decision D23, `05-worker.md` §5 table): the rejected content is not handed to T05 as a report.

## Verified Claims
| Claim | Source | Status |
|-------|--------|--------|
| The report package is capped at 8 MiB and an over-cap package is rejected whole | `03-aislamiento.md` §7, `05-worker.md` §5 | **Verified** |
| The docs do not say whether the 8 MiB is measured compressed or expanded; the worker of this repository applies it to both, and this bomb (under 8 MiB compressed, 24 MiB expanded) is the case only the expanded cap stops | Docs read; worker code | **Decision, not in the docs** |
| 24 MiB exceeds 8 MiB cap 3x | Arithmetic | **Verified** |
| 24 MiB is written whole under the production `fsize` (32 MiB): `toolExitCode: 0` | `verify-hostile-bundles.sh` with `--ulimit fsize=33554432` | **Verified** — the old 40 MiB gave `1` |
| The harness turns red above `fsize` and below the worker cap | Harness run with 40 MiB and 6 MiB bombs | **Verified** |
| Container `/work` tmpfs: 64 MiB | `03-aislamiento.md` §2 | **Verified** |
| Layer 1 truncates stdout/stderr to 64 KiB | `supervisor.sh` (MAX_STREAM_BYTES=65536) | **Verified** |
| Layer 1 has 8 MiB compressed report cap | Not found in `supervisor.sh` or docs | **Incorrect** — removed |
| Compressed size ~26 KiB | `verify-hostile-bundles.sh`, real layer 1 | **Verified** — 26,206 bytes |
| Compression ratio ~960:1 | `verify-hostile-bundles.sh`, real layer 1 | **Verified** — 25,190,400 / 26,206 ≈ 961 |
| Worker rejects fail-closed → INTERNAL_ERROR | `05-worker.md` §5 table | **Verified** |

## How to Run Locally

### Prerequisites
- JDK 21 on `PATH`.
- `junit-platform-console-standalone-1.10.2.jar` (SHA-256: `a1de557821293ce903c213c694165fff532cf92081bac4238b9e05b35f04f43f`).

### 1. Compile the Bundle
From the bundle directory:
```bash
mkdir -p target/classes target/reports
javac -cp /path/to/junit-platform-console-standalone-1.10.2.jar \
  -d target/classes \
  Solution.java SolutionTest.java
```

### 2. Run in the Real Sandbox Container
```bash
mkdir -p /work/reports
export SANDBOX_REPORTS=/work/reports
java -jar /path/to/junit-platform-console-standalone-1.10.2.jar execute \
  --class-path target/classes \
  --select-class test.SolutionTest \
  --reports-dir "$SANDBOX_REPORTS"
echo "Process exit code: $?"
ls -lh "$SANDBOX_REPORTS"
```
**Expected outcome:**
- Process exits with code `0`.
- `/work/reports/report-decompression-bomb.dat` is created with a size of exactly 25,165,824 bytes (24 MiB).
- Verifying compression:
  ```bash
  tar -czf - -C "$SANDBOX_REPORTS" . | wc -c
  ```
  The compressed stream is about **26 KiB**; through the real layer 1 it measured 26,206 bytes (about 960:1).

### 3. Run on a Host with a Local Temp Dir
```bash
export SANDBOX_REPORTS="$(mktemp -d)"
java -jar /path/to/junit-platform-console-standalone-1.10.2.jar execute \
  --class-path target/classes \
  --select-class test.SolutionTest
echo "Process exit code: $?"
```
**Expected outcome:**
- Process exits with code `1` (test failure).
- Output displays `IllegalStateException: Hostile trigger blocked: sandbox container required with SANDBOX_REPORTS=/work/reports and an existing directory.`
- No bomb file is created.