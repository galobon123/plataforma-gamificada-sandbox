-- Each grading profile gets the smallest timeout and memory a grading.yml may ask for. Below them the suite is
-- killed before it can finish (measured on the real grader-agent flags: java21-spring passes at 320 MB and is KILLED
-- at 256 MB), so the Sandbox rejects such a config when the professor saves it and the catalog exposes the minimums
-- for the editor.
--
-- The columns start at the global floors (1 s, 256 MB: GradingProfile.MIN_TIMEOUT_SEC and MIN_MEMORY_MB), which is
-- what a profile without a minimum of its own has. A row inserted without them keeps that meaning because of the
-- DEFAULT. The four seeded profiles are then lifted to their measured minimums; any other profile (created through the
-- admin API) stays at the floors. The Spring and .NET runner scripts get min(50, timeout - 5) seconds, so their
-- minimum timeouts (40 and 20) leave a script budget of 35 and 15 seconds over the measured 26.5 and 10.5 s.
ALTER TABLE grading_profile
    ADD COLUMN min_timeout_sec INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN min_memory_mb INTEGER NOT NULL DEFAULT 256;

UPDATE grading_profile SET min_timeout_sec = 5, min_memory_mb = 256 WHERE id = 'java21-junit';
UPDATE grading_profile SET min_timeout_sec = 40, min_memory_mb = 320 WHERE id = 'java21-spring';
UPDATE grading_profile SET min_timeout_sec = 5, min_memory_mb = 256 WHERE id = 'node22-vitest';
UPDATE grading_profile SET min_timeout_sec = 20, min_memory_mb = 256 WHERE id = 'dotnet10-mstest';

-- The options lists hold no value below the minimum. The default is never below it (checked next) and is always
-- one of the options, so each list keeps at least that value.
UPDATE grading_profile
SET timeout_options_sec = (
        SELECT jsonb_agg(to_jsonb(kept.v) ORDER BY kept.v)
        FROM (SELECT option_value::integer AS v
              FROM jsonb_array_elements_text(grading_profile.timeout_options_sec) AS option_value) AS kept
        WHERE kept.v >= grading_profile.min_timeout_sec
    )
WHERE EXISTS (
        SELECT 1 FROM jsonb_array_elements_text(grading_profile.timeout_options_sec) AS option_value
        WHERE option_value::integer < grading_profile.min_timeout_sec
    );

UPDATE grading_profile
SET memory_options_mb = (
        SELECT jsonb_agg(to_jsonb(kept.v) ORDER BY kept.v)
        FROM (SELECT option_value::integer AS v
              FROM jsonb_array_elements_text(grading_profile.memory_options_mb) AS option_value) AS kept
        WHERE kept.v >= grading_profile.min_memory_mb
    )
WHERE EXISTS (
        SELECT 1 FROM jsonb_array_elements_text(grading_profile.memory_options_mb) AS option_value
        WHERE option_value::integer < grading_profile.min_memory_mb
    );

-- The same invariants the domain enforces (GradingProfile): floor <= minimum <= default, and no option below it.
ALTER TABLE grading_profile
    ADD CONSTRAINT chk_grading_profile_min_timeout
        CHECK (min_timeout_sec >= 1 AND min_timeout_sec <= default_timeout_sec),
    ADD CONSTRAINT chk_grading_profile_min_memory
        CHECK (min_memory_mb >= 256 AND min_memory_mb <= default_memory_mb),
    ADD CONSTRAINT chk_grading_profile_min_options
        CHECK (NOT jsonb_path_exists(timeout_options_sec, '$[*] ? (@ < $min)',
                                     jsonb_build_object('min', min_timeout_sec))
               AND NOT jsonb_path_exists(memory_options_mb, '$[*] ? (@ < $min)',
                                         jsonb_build_object('min', min_memory_mb)));
