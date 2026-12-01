-- The Spring Boot runner (runner kind java_web) needs a profile of its own: its image carries the Spring dependency
-- closure and the JUnit 6 launcher, and its CPU budget is larger than the one of a plain Java suite.
-- Idempotent: a database that already has the profile (loaded by hand through the admin API) is left untouched.
--
-- The digest below is the real one of the published image, read from the registry after the push
-- (scripts/release-runner-images.ps1 -Images java21-spring -Push):
--   ghcr.io/2026-p4-be/sandbox-java21-spring@sha256:d3436031fe07613f945d56f68b8b3ad0e4be964cc73a84c6ec197ebc180d8545
-- The tool_version is the content of images/java21-spring/VERSION, the rule
-- RunnerImageDefaultsConsistencyTest enforces for a seeded profile.
--
-- The timeout is the one the supervisor can honour: the Spring script gets 50 s of wall clock inside the fixed
-- 55-second backstop of the layer 1 supervisor, so a larger value would never be reached.
INSERT INTO grading_profile (
    id, display_name, active, image, desktop_toolchain_image, desktop_alignment_note,
    cpus, pids, default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,
    timeout_options_sec, memory_options_mb, card_types, tool_version
) VALUES (
    'java21-spring',
    'Java 21 + Spring Boot',
    TRUE,
    'ghcr.io/2026-p4-be/sandbox-java21-spring@sha256:d3436031fe07613f945d56f68b8b3ad0e4be964cc73a84c6ec197ebc180d8545',
    NULL,
    'A Spring exercise is graded with the same desktop toolchain as a plain Java one: the runner image adds the '
        || 'dependency closure and the launcher, not a different toolchain.',
    2,
    512,
    60,
    1024,
    60,
    1024,
    '[10, 20, 30, 60]'::jsonb,
    '[512, 1024]'::jsonb,
    '[{"id":"class","label":"Clase completa","selectors":[{"field":"classes","label":"Clase","format":"java-binary-name","min":1,"max":1}]}]'::jsonb,
    '1.0.0'
)
ON CONFLICT (id) DO NOTHING;
