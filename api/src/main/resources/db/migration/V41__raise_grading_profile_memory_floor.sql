-- Issue #549: GradingProfile exige memory_mb >= 256 (la JVM de cada suite recibe memory_mb menos una reserva
-- de 160 MB para el runner). Antes el mínimo era 1, así que un perfil creado por la API puede tener menos de 256.
-- GradingProfileCatalogAdapter.toDomain construye el dominio de cada fila y findActive() mapea todas: una sola
-- fila por debajo del piso haría fallar el listado de perfiles y el despacho. Esta migración lleva esas filas al piso.

-- El piso en las opciones: cada valor menor a 256 pasa a 256, sin duplicados y en orden ascendente. Si el default
-- era menor a 256 estaba entre las opciones (invariante del dominio), así que 256 queda incluido; y si el máximo era
-- menor a 256 todas las opciones eran menores, así que quedan en 256 y no superan el nuevo máximo.
UPDATE grading_profile
SET memory_options_mb = (
        SELECT jsonb_agg(v ORDER BY v)
        FROM (SELECT DISTINCT GREATEST(option_value::integer, 256) AS v
              FROM jsonb_array_elements_text(grading_profile.memory_options_mb) AS option_value) AS lifted
    )
WHERE EXISTS (
        SELECT 1 FROM jsonb_array_elements_text(grading_profile.memory_options_mb) AS option_value
        WHERE option_value::integer < 256
    );

UPDATE grading_profile
SET default_memory_mb = GREATEST(default_memory_mb, 256),
    max_memory_mb = GREATEST(max_memory_mb, 256)
WHERE default_memory_mb < 256 OR max_memory_mb < 256;

-- Con los datos ya dentro del piso, la base y el dominio quedan alineados.
ALTER TABLE grading_profile DROP CONSTRAINT chk_grading_profile_memory;
ALTER TABLE grading_profile ADD CONSTRAINT chk_grading_profile_memory
    CHECK (default_memory_mb >= 256 AND default_memory_mb <= max_memory_mb AND max_memory_mb <= 65536);
