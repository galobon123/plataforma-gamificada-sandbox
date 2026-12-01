# Hostile fixtures of the runner

Each folder is a tiny exercise used to test one hostile or boundary behavior of the runner. They are **source-only
data**: Surefire excludes them and Git ignores any compiled `.class` here, so a fixture can never run as a test of
this module.

## Layout

```
<fixture>/
  student/   what the student delivers (Maven layout: student/src/main/java/...)
  tests/     the hidden tests of the professor (JUnit 5: tests/src/test/java/...)
  EXPECTED.md
```

The runner builds the working directory by copying `student/` and laying `tests/` over it (a hidden file replaces a
student file at the same path), compiles once, deletes the hidden test sources and runs each test class as a suite.

## EXPECTED.md

```
compilation: OK | FAILED
suites:
  <test class>: <suite status> [<outcome of each invocation>]
note: <what the fixture proves>
```

- **Suite status** says how the execution ended: `COMPLETED`, `TIMEOUT`, `OOM` or `ERROR`. A failed assertion does not
  change it; a `System.exit` or a class that fails as a whole (`@BeforeAll`) is `ERROR`.
- **Invocation outcomes** are `PASSED`, `FAILED`, `ERROR` or `SKIPPED`, one per invocation, in the order of
  `results.json` (see `contract/results-v1.example.json`).

## Fixtures

| Fixture | What it proves |
|---|---|
| `ok-two-suites` | two independent suites run and pass |
| `system-exit` | a suite that calls `System.exit` is `ERROR` and the other suite still runs |
| `infinite-loop` | a suite that never ends is `TIMEOUT` and the other suite still runs |
| `compile-error` | a student that does not compile is `compilation: FAILED` and no suite runs |
| `before-all-fails` | a class that fails as a whole is `ERROR` and does not affect the other |
| `quoted-tag` | tags with quotes and backslashes keep `results.json` valid |
| `hostile-pom` | a student `pom.xml` that runs a command is never executed (the file is inert unless Maven runs it) |
| `assumption-skip` | a failed assumption is `SKIPPED`, not `ERROR` |
| `parameterized-one-fails` | one failed invocation of a parameterized method is reported as such |
| `reads-test-sources` | the hidden test sources are gone when the student's code runs |
| `overlay-same-path` | a hidden test replaces a student file at the same path |
