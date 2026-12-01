package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The agent creates the runner container with the image of the profile, while the pipeline and the
 * Jenkins controller pull the one they are configured with. If the digests differ, the container
 * creation fails with INFRA_ERROR, so the defaults shipped in the repo must follow the profile seed.
 */
class RunnerImageDefaultsConsistencyTest {

    private static final Pattern RUNNER_IMAGE_DEFAULT =
            Pattern.compile("RUNNER_IMAGE[^\\n]*?([a-z0-9][\\w./-]*@sha256:[0-9a-f]{64})");

    private static Path fromRepoRoot(final String relative) {
        final Path fromModule = Path.of("..", relative);
        return Files.exists(fromModule) ? fromModule : Path.of(relative);
    }

    @DisplayName("the shipped RUNNER_IMAGE default is the image of the seeded java21-junit profile")
    @ParameterizedTest
    @ValueSource(strings = {
            ".compose/docker-compose.jenkins.yml",
            ".compose/jenkins/.env.example"
    })
    void shippedDefaultMatchesTheProfileSeed(final String file) throws IOException {
        final Matcher found = RUNNER_IMAGE_DEFAULT.matcher(Files.readString(fromRepoRoot(file)));

        assertThat(found.find()).as("%s declares a digest-pinned RUNNER_IMAGE", file).isTrue();
        assertThat(found.group(1)).as(file).isEqualTo(GradingProfileTestFixtures.SEED.image());
    }

    @DisplayName("the seeded java21-junit tool_version is the VERSION of its image directory")
    @Test
    void seededToolVersionMatchesTheImageVersionFile() throws IOException {
        final String version = Files.readString(fromRepoRoot("images/java21-junit/VERSION")).trim();

        assertThat(GradingProfileTestFixtures.SEED.toolVersion()).isEqualTo(version);
    }
}
