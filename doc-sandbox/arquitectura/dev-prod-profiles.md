# Dev and prod profiles

The `api` module has no default profile: `application.properties` holds only values common to every
environment. The profile is always chosen explicitly.

| Profile | Selected with | Database | Notes |
|---------|---------------|----------|-------|
| `dev` | `SPRING_PROFILES_ACTIVE=dev` (e.g. `SPRING_PROFILES_ACTIVE=dev ./mvnw -pl api spring-boot:run`) | in-memory H2, Flyway off | neutral placeholders, `localhost` Kafka and Eureka (Eureka disabled), all overridable by env |
| `prod` | `SPRING_PROFILES_ACTIVE=prod` | PostgreSQL, `ddl-auto=validate`, Flyway on | no defaults for required values; no demo data (`spring.sql.init.mode=never`, no seed migrations) |
| `test` | set by the test suite | H2 | test resources carry their own values |

## Required in prod (no default)

If one is missing, the application fails at startup. Spring Boot leaves an unresolvable `${VAR}` as a
literal string, so the failure comes from validation: the datasource and `APP_URL`
reject the literal, the OIDC values are written as `${VAR:}` (blank when unset) and rejected
as blank by `OidcProperties`, and `KafkaBootstrapServersValidator` rejects a
blank `spring.kafka.bootstrap-servers` (`SPRING_KAFKA_BOOTSTRAP_SERVERS`).

- `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`
- `SPRING_KAFKA_BOOTSTRAP_SERVERS`
- `APP_URL`
- `OIDC_EXPECTED_REPOSITORY`, `OIDC_EXPECTED_JOB_WORKFLOW_REF`, `OIDC_EXPECTED_REPOSITORY_ID`, `OIDC_EXPECTED_REPOSITORY_OWNER_ID`

The pipeline destination (owner, repo, workflow, ref) is no longer configured per environment: it lives
in the `pipeline_target` table (HU-10.1). `GITHUB_ACTIONS_TOKEN` is not a Spring property either; it is
read from the environment at dispatch time through the default target's `credential_ref`
(`env:GITHUB_ACTIONS_TOKEN`). Without it the app still boots and dispatches fail with
`CredentialUnavailableException`.

Optional in prod: `EUREKA_ENABLED` (default `false`), `EUREKA_URL`. `EUREKA_ENABLED=true` requires `EUREKA_URL`:
`EurekaUrlValidator` fails the startup when the URL is blank or still a literal `${...}`.

## Compose files

All three set `SPRING_PROFILES_ACTIVE=prod` and pass the required variables above.

| File | How the required values are supplied |
|------|--------------------------------------|
| `.compose/docker-compose.yml` (local) | `${VAR:-placeholder}`: neutral placeholders (`unconfigured`, a zero-digest runner image, `http://localhost:8092`) keep the local flow booting; OIDC rejects every token. Override in `.compose/.env`. |
| `.compose/docker-compose.mesh-hybrid.yml` | Overlay of the file above; inherits the same variables. |
| `.tpi/platform/docker-compose.yml` (deployment) | `${VAR:?message}`: `docker compose config` fails when one is unset. Set them in the untracked `.env`. The mesh and vault overlays do not touch these variables. |

Both `.compose/.env.example` and `.tpi/platform/.env.example` were updated with these variables (commit 78aa5a7a).

## `sandbox_worker` role

V6 creates the `sandbox_worker` role with login. V16 revokes its grants and runs
`ALTER ROLE sandbox_worker NOLOGIN`, so after Flyway the role cannot log in in any environment.
V6 is not edited (checksum). A guard test (`ProfileSeparationGuardTest`) fails if V16 loses `NOLOGIN`.

## Guard tests

`ProfileSeparationGuardTest` reads the real `application*.properties`: no forced profile, no
`localhost` or personal literals in the prod-effective config, exactly the keys above unresolvable
against an empty environment (bare `${VAR}` for keys no validator checks, `${VAR:}` for keys rejected by a blank validator), Flyway enabled in prod.
