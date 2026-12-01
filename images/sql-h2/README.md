# SQL image (local build)

Build from the repository root:

```powershell
docker build -f images/sql-h2/Dockerfile -t sandbox-sql-h2:local .
.\mvnw.cmd -B -pl grader-agent -am test '-Dtest=SqlContainerIntegrationTest' '-Dsurefire.failIfNoSpecifiedTests=false' '-Dsandbox.sql.integration=true'
```

This runs the production supervised container lifecycle, with a test-only binding to
the locally inspected image ID. Production requires a registry image pinned by digest.
No image is published by this build. H2 dependencies are resolved and verified at
build time; execution has no network or dependency restore.

See [operation, rollout and safety contract](../../docs/app_doc/sql-sandbox-migration.md)
and [future Desktop contract](../../docs/app_doc/sql-desktop-contract.md).
