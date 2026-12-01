# Jobs grading three or more components

Read by `PracticalMultiComponentContractTest` (api) and `PracticalMultiComponentBundleTest` (grader-agent).

## Provenance

Practical's save matrix adds one component at a time, so it produces no tree with three or more graded components.
Each tree here is assembled by hand from the hidden files Practical really wrote for each component in
`../practical-produced-trees/` (Practical PR 2026-P4-BE/tpi-practical-challenge#607, branch
`feature/component-hidden-tests-graded`, head `c6ca8a86`, test `StarterMatrixRegressionTest`; see that README). Each
tree has one starter suite per added component and the professor's `students` suite on `api`. `grading.yml`,
`composition-evaluation.json` and `dispatch.json` are written for the combination; `manifest-v3.json` is the Sandbox
v3 manifest wire form the api test asserts and the agent test parses.

The C# descriptor pairs are anchored to `images/dotnet10-mstest/restore/tests/hidden` (console) and
`test-fixtures/fullstack-web/aspnet/tests/hidden` (web); the tests fail when they diverge.

## When and how to refresh

Refresh after `../practical-produced-trees/` is refreshed, that is, whenever Practical changes its starters (Practical
#607 is being reworked to generate starters in the editor draft instead of at save; the stored bytes are expected to
stay the same). Copy the changed hidden files of each component from the produced trees, run
`PracticalMultiComponentContractTest`, update `manifest-v3.json` only for an intended wire change, then run
`PracticalMultiComponentBundleTest` in `grader-agent`.
