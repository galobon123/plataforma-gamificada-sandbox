-- node22-vitest 1.2.0: Vitest 5.0.3, jsdom 31.0.0 and TypeScript 5.9.3, the image that grades the JavaScript and TypeScript
-- frontend components (stacks javascript-frontend and typescript-frontend) as well as the existing JavaScript challenges.
-- Only the image digest and the tool version change; limits, options and card types stay as V45 (or the admin API) left them.
-- Attempts already created keep the image pinned in their tool snapshot.
UPDATE grading_profile
SET image = 'ghcr.io/2026-p4-be/sandbox-node22-vitest@sha256:9e83472e3ebdf52c632d42f7ae7af3d46616eb91a20da9b53b90a1b802db7e93',
    tool_version = 'vitest 5.0.3, jsdom 31.0.0, typescript 5.9.3'
WHERE id = 'node22-vitest';
