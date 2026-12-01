-- Grading profile for C# challenges run with MSTest (image built from images/dotnet10-mstest).
-- Idempotent: the deployed database already has the profile (loaded by hand through the admin API on 2026-11-06),
-- so that row is left untouched; a fresh database gets it from here instead of failing with "unsupported profile".
INSERT INTO grading_profile (
    id, display_name, active, image, desktop_toolchain_image, desktop_alignment_note,
    cpus, pids, default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,
    timeout_options_sec, memory_options_mb, card_types, tool_version
) VALUES (
    'dotnet10-mstest',
    '.NET 10 + MSTest',
    TRUE,
    'ghcr.io/2026-p4-be/sandbox-dotnet10-mstest@sha256:0507b553dc3777219afdfbc4b8dd7848485da4d0781978bd80ea953c8198a722',
    'ghcr.io/ramiroreyna421291/tpi-dotnet-desktop@sha256:e8f811246fd1c9d05073993a3d64c6669fda9452171a0a4afd46470aaa5a6124',
    NULL,
    1.00,
    128,
    60,
    512,
    60,
    1024,
    '[30, 60]'::jsonb,
    '[512, 1024]'::jsonb,
    '[{"id":"class","label":"Whole class","selectors":[{"field":"classes","label":"Type","format":"dotnet-type-name","min":1,"max":1}]},{"id":"methods","label":"Specific methods","selectors":[{"field":"classes","label":"Type","format":"dotnet-type-name","min":1,"max":1},{"field":"methods","label":"Methods","format":"dotnet-method-name","min":1,"max":100}]}]'::jsonb,
    '10.0.401/MSTest4.0.2'
)
ON CONFLICT (id) DO NOTHING;
