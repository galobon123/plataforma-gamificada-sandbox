-- The grading pipeline pulls the runner by the digest in its RUNNER_IMAGE variable, but the
-- agent creates the runner container with the image of the profile. The V21 seed kept the
-- previous digest, so the container creation failed with INFRA_ERROR. Move only the untouched
-- seed: a profile edited by an administrator keeps its image.
UPDATE grading_profile
SET image = 'ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65',
    updated_at = CURRENT_TIMESTAMP
WHERE id = 'java21-junit'
  AND image = 'ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d';
