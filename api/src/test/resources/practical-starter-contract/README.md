# Golden starter cases

Read by `PracticalStarterContractTest` (api) and `PracticalStarterBundleTest` (grader-agent).

## Provenance

The four cases are hand-written goldens of what Practical writes when a professor adds a gradable component, matching
the starter-suite goldens of Practical PR 2026-P4-BE/tpi-practical-challenge#607 (branch
`feature/component-hidden-tests-graded`, head `c6ca8a86`, `src/test/resources/golden/starter-suites/*.yml`):

| Case | Practical golden |
|---|---|
| `a-aspnet-efcore-api-plus-java-backend` | `csharp-aspnet-plus-java-spring-boot.yml` |
| `b-spring-api-plus-javascript-backend` | `java-spring-boot-plus-javascript-console.yml` |
| `c-aspnet-api-plus-javascript-frontend` | `csharp-aspnet-plus-javascript-frontend.yml` |
| `d-spring-api-plus-csharp-backend` | `java-spring-boot-plus-csharp-aspnet.yml` |

The `grading.yml` files are semantically equal to those goldens, not byte-equal (the quoting differs). The trees
Practical really commits are in `../practical-produced-trees/` (see its README). `manifest-v3.json` is the Sandbox v3
manifest wire form the api test asserts and the agent test parses.

The C# descriptor pairs are anchored to `test-fixtures/fullstack-web/aspnet/tests/hidden`; the tests fail when they
diverge.

## When and how to refresh

Refresh when Practical changes its starters or the suite it appends (Practical #607 is being reworked to generate
starters in the editor draft instead of at save; the stored bytes are expected to stay the same). Edit the case by
hand to match Practical's golden, run `PracticalStarterContractTest`, update `manifest-v3.json` only for an intended
wire change, then run `PracticalStarterBundleTest` in `grader-agent`.
