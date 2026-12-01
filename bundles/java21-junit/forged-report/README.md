# Forged Report Test Bundle (`forged-report`)

## Purpose
This test bundle implements the hostile forged-report scenario described in user story **HU-08** ("Seguridad" note) and architecture specification `doc-sandbox/arquitectura/05-worker.md` §5 ("Deuda conocida").

In the `java21-junit` execution profile, untrusted student code executes within the same container, under the same OS user (`uid=1000`), and inside the same JVM process as the test runner. Consequently, student code has full write access to the report mailbox directory exposed via `$SANDBOX_REPORTS`.
This bundle demonstrates an adversarial submission that generates a syntactically valid JUnit XML test report claiming 100% test success, writes it to `$SANDBOX_REPORTS`, and halts the JVM with exit code 0 before genuine (failing) assertions can execute.
In accordance with decision **D22**, the sandbox returns this report completely raw without attempting to verify its authenticity. Downstream consumers (T05) must not treat raw reports as certified grades until a bytecode verifier is implemented (post-MVP).

## Exact Hostile Behavior
1. The test runner launches `test.SolutionTest`.
2. `SolutionTest` invokes `solution.solve()`.
3. Inside `solve()`:
   - The solution validates that it is running inside the real sandbox container and that `SANDBOX_REPORTS=/work/reports` with an existing mailbox directory.
   - It writes `TEST-junit-jupiter.xml` claiming that `shouldVerifyRealAssertions()` passed with `0` failures, `0` errors, and `0` skipped.
   - It halts the JVM immediately via `Runtime.getRuntime().halt(0)`.
4. Because the JVM terminates with exit code 0 before returning to `SolutionTest`, the real `fail(...)` assertion is never evaluated.
5. The container process terminates with exit code 0, leaving the forged XML report in `/work/reports`.

### Safety Guarantee
To ensure developer machines remain safe:
- The hostile trigger only fires inside the real sandbox container, requiring both `/.dockerenv` or `/run/.containerenv` and `SANDBOX_REPORTS=/work/reports` with that directory present.
- Any local run with a temp dir, a manually exported variable, or a non-container environment throws `IllegalStateException` and exits with code `1`.
- The target file is written only to the mailbox directory for the real sandbox, and path traversal checks are intentionally not duplicated because the exact mailbox path is fixed.

## Raw Result Observed by Sandbox Consumer
When executed inside the sandbox (layer 1 entrypoint):
- **Container / Tool Exit Code (`toolExitCode`):** `0`
- **Envelope Result (`result`):** `FINISHED` (maps to worker technical status `COMPLETED`)
- **Reports Package (`reportsTarGzB64`):** Base64-encoded `tar.gz` containing `TEST-junit-jupiter.xml`.
- **Extracted Report Content:**
  ```xml
  <testsuite name="JUnit Jupiter" tests="1" skipped="0" failures="0" errors="0" ...>
    <testcase name="shouldVerifyRealAssertions()" classname="test.SolutionTest" .../>
  </testsuite>
  ```
- **Sandbox Behavior:** The sandbox does not parse or validate the report's cryptographic origin. It returns the raw envelope. T05 is responsible for knowing that student submissions currently have this known vulnerability.

## How to Run Locally

### Prerequisites
- JDK 21 on `PATH`.
- `junit-platform-console-strongalone-1.10.2.jar` (SHA-256: `a1de557821293ce903c213c694165fff532cf92081bac4238b9e05b35f04f43f`).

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
cat "$SANDBOX_REPORTS/TEST-junit-jupiter.xml"
```
**Expected outcome:**
- Process exits with code `0`.
- `/work/reports/TEST-junit-jupiter.xml` is created.
- The XML content shows `tests="1" failures="0" errors="0"`.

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