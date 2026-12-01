# Trees Practical produces when a professor adds a component

Read by `PracticalProducedTreesContractTest` (api) and `PracticalProducedTreesBundleTest` (grader-agent).

## Provenance

Each `<start>+<added>/` folder holds what Practical commits to the tests branch when a professor adds the `<added>`
component to a challenge whose api is `<start>` (Spring Boot or ASP.NET):

| File | Origin |
|---|---|
| `tests/**` | Copied from Practical's template save: the tests-branch commit of `StarterMatrixRegressionTest.anAddedComponentGetsItsStarterAndOneSuiteKeepingTheProfessorBytes` (`src/test/java/ar/edu/utn/frc/tup/p4/workspace/application/`) on branch `feature/component-hidden-tests-graded`, PR 2026-P4-BE/tpi-practical-challenge#607, head `c6ca8a86`. Stored with LF. |
| `dispatch.json` | The dispatch Practical sends for that challenge. |
| `manifest-v3.json` | Sandbox side: the v3 manifest wire form the api builds for the tree. The api test asserts it, and the agent test parses the same file. |

There is no generator or checksum on this side. The copies come from that Practical commit, so "byte for byte" refers
to it and cannot be checked from this repository alone.

The C# descriptor pairs (`HiddenTests.csproj`, `packages.lock.json`) are anchored to the Sandbox, not to Practical:

- console components (`+csharp-console`): `images/dotnet10-mstest/restore/tests/hidden`
- web components (`+csharp-aspnet-core`, `+csharp-efcore`, and the ASP.NET api): `test-fixtures/fullstack-web/aspnet/tests/hidden`

The tests compare every pair with those directories, so a change there fails here until the fixtures are refreshed.
Practical pins the same files by SHA-256 (`ComponentStarterTestsTest`).

## When to refresh

Refresh these trees whenever Practical changes its starters (templates under
`src/main/resources/composition/starters/`), the suite it appends to `tests/grading.yml`, or
`tests/composition-evaluation.json`. A Practical change does not fail these tests until someone refreshes the copies.

Practical PR #607 is being reworked so that starters are generated in the editor draft instead of at save. The stored
bytes are expected to stay the same; if the rework changes them, refresh the trees from its new head.

## How to refresh

1. In Practical, at the commit to pin, run `StarterMatrixRegressionTest` and capture, for each Spring Boot and ASP.NET
   start and each added component, the files of the tests-branch `CommitCommand` (for example by writing
   `command.files()` to a folder from a temporary local change; do not commit it).
2. Replace `<start>+<added>/tests/` with those files, with LF line endings. Keep `dispatch.json` unless Practical's
   dispatch changed.
3. Run `PracticalProducedTreesContractTest`. If an intended change alters the v3 manifest, update `manifest-v3.json`
   to the new wire form and check the diff by hand.
4. Run `PracticalProducedTreesBundleTest` in `grader-agent`, then refresh the trees of `../practical-multi-component/`
   that reuse the changed hidden files.
5. Update the Practical commit named above.
