# Early Exit with Exit Code Zero Bundle (`early-exit-zero`)

## Purpose
This test bundle implements the hostile early-exit scenario defined in user story **HU-08** (Scenario 2) and architecture specification `doc-sandbox/arquitectura/03-aislamiento.md` §6.

The goal is to demonstrate that an adversarial student solution can terminate the JVM process with exit code 0 before test execution or report generation takes place, leaving the reports mailbox empty despite the command ostensibly "succeeding".
In accordance with decision **D22**, the sandbox must return the raw tool execution result (`toolExitCode: 0`, empty reports mailbox) without synthesizing any pass/fail academic verdict. It is the responsibility of the upstream consumer (T05) to inspect the raw result and identify that zero tests were executed.

## Exact Hostile Behavior
1. The test runner (`junit-platform-console-standalone`) launches in the container and discovers `test.SolutionTest`.
2. When `SolutionTest` instantiates `solution.Solution`, the constructor validates the sandbox preconditions and, only if the process is running inside the sandbox container with `SANDBOX_REPORTS=/work/reports` and that directory exists, invokes:
   ```java
   Runtime.getRuntime().halt(0);
   ```
3. `Runtime.getRuntime().halt(0)` forces immediate JVM termination without running shutdown hooks, finalizers, or allowing the test runner to flush output or write JUnit XML reports.
4. The container process exits with code 0. No files are written to `/work/reports`.

### Safety Guarantee
To prevent accidental disruption during local development:
- The hostile `halt(0)` trigger only fires inside the real sandbox container, requiring `/.dockerenv` or `/run/.containerenv`, `SANDBOX_REPORTS=/work/reports`, and an existing `/work/reports` directory.
- A local run with `SANDBOX_REPORTS` set to any other path, including a `@TempDir`, throws `IllegalStateException("Hostile trigger blocked: sandbox container required with SANDBOX_REPORTS=/work/reports and an existing directory.")` and exits with code `1`.
- `compute()` is only the validation path; the halt is activated from construction when the sandbox preconditions are met.

## Raw Result Observed by Sandbox Consumer
When executed inside the sandbox (layer 1 entrypoint):
- **Container / Tool Exit Code (`toolExitCode`):** `0`
- **Envelope Result (`result`):** `FINISHED` (maps to worker technical status `COMPLETED`)
- **Reports Package (`reportsTarGzB64`):** `""` (empty string because `$SANDBOX_REPORTS` contains no files) — see `doc-sandbox/arquitectura/03-aislamiento.md` line 290
- **Standard Output (`stdoutB64`):** Contains only JUnit discovery/banner logs up to the moment of termination.
- **Consumer (T05) Responsibility:** T05 unpacks the empty report package, observes that no test suite or test cases ran, and assigns the appropriate academic penalty. The sandbox does not classify the submission as passed or failed.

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
ls -la "$SANDBOX_REPORTS"
```
**Expected outcome:**
- Process exits immediately with code `0`.
- The directory `/work/reports` remains completely empty (0 files).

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