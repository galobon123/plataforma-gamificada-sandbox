-- Issue #552: la clave del desafío (tests_repo, tests_path) pasa a guardarse y compararse con
-- tests_repo en minúsculas, porque los repositorios de GitHub no distinguen mayúsculas.
-- El código normaliza en cada punto de entrada; esta migración lleva las filas existentes a la
-- misma forma canónica. Así las consultas usan igualdad simple sobre idx_grading_job_challenge
-- (V24) en lugar de LOWER(tests_repo), que el planificador no puede servir con ese índice.

-- challenge_target_assignment: la clave primaria (tests_repo, tests_path) puede tener dos filas
-- que difieren solo en mayúsculas. Al bajar la clave colisionarían, así que antes se conserva
-- una sola por desafío: la de assigned_at más reciente. Ante un empate gana la de menor
-- tests_repo en orden binario (COLLATE "C"), para que el resultado sea determinista.
DELETE FROM challenge_target_assignment loser
USING challenge_target_assignment winner
WHERE lower(loser.tests_repo) = lower(winner.tests_repo)
  AND loser.tests_path = winner.tests_path
  AND loser.tests_repo <> winner.tests_repo
  AND (loser.assigned_at < winner.assigned_at
       OR (loser.assigned_at = winner.assigned_at
           AND loser.tests_repo COLLATE "C" > winner.tests_repo COLLATE "C"));

UPDATE challenge_target_assignment
SET tests_repo = lower(tests_repo)
WHERE tests_repo <> lower(tests_repo);

-- grading_job: no hay restricción única sobre tests_repo (el único índice único es
-- (attempt_id, source_sha)), así que alcanza con el UPDATE.
UPDATE grading_job
SET tests_repo = lower(tests_repo)
WHERE tests_repo <> lower(tests_repo);
