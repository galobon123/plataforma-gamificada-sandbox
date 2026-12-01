-- G05: grading profile for JavaScript challenges run with Vitest (image built from images/node22-vitest).
-- Idempotent: a database that already has the profile (loaded by hand through the admin API) is left untouched.
INSERT INTO grading_profile (
    id, display_name, active, image, desktop_toolchain_image, desktop_alignment_note,
    cpus, pids, default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,
    timeout_options_sec, memory_options_mb, card_types
) VALUES (
    'node22-vitest',
    'Node 22 + Vitest',
    TRUE,
    'ghcr.io/lautarogperez/ms-sandbox-node22-vitest@sha256:0b02a256eb5781468e8233f7013da0f3f8572c83c201806263089442b36c86e0',
    NULL,
    NULL,
    2.00,
    256,
    60,
    512,
    60,
    1024,
    '[30, 60]'::jsonb,
    '[512, 1024]'::jsonb,
    '[{"id":"methods","label":"Archivo de tests","selectors":[{"field":"classes","label":"Archivo","format":"vitest-test-file","min":1,"max":1},{"field":"methods","label":"Tests","format":"vitest-test-name","min":1,"max":100}]},{"id":"class","label":"Archivo completo","selectors":[{"field":"classes","label":"Archivo","format":"vitest-test-file","min":1,"max":1}]}]'::jsonb
)
ON CONFLICT (id) DO NOTHING;
