package ar.edu.utn.frc.tup.p4.grading.adapter.credentials;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PipelineTargetPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PipelineTargetCredentialsConfiguration.class);

    @Test
    void bindsDefaultThreeAllowedPrefixes() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            final PipelineTargetProperties props =
                    context.getBean(PipelineTargetProperties.class);
            assertEquals(
                    List.of("GITHUB_ACTIONS_", "JENKINS_", "PIPELINE_TARGET_"),
                    props.allowedCredentialPrefixes());
        });
    }

    @Test
    void overridesPrefixesFromProperty() {
        contextRunner
                .withPropertyValues(
                        "app.pipeline-targets.allowed-credential-prefixes=CUSTOM_CI_,OTHER_CI_")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final PipelineTargetProperties props =
                            context.getBean(PipelineTargetProperties.class);
                    assertEquals(
                            List.of("CUSTOM_CI_", "OTHER_CI_"),
                            props.allowedCredentialPrefixes());
                });
    }

    @Test
    void normalizesPrefixesToUpperCase() {
        final PipelineTargetProperties props =
                new PipelineTargetProperties(List.of("github_actions_", "Jenkins_"));

        assertEquals(List.of("GITHUB_ACTIONS_", "JENKINS_"), props.allowedCredentialPrefixes());
    }

    @Test
    void rejectsEmptyOrBlankPrefixList() {
        assertThrows(IllegalArgumentException.class,
                () -> new PipelineTargetProperties(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new PipelineTargetProperties(null));
        assertThrows(IllegalArgumentException.class,
                () -> new PipelineTargetProperties(List.of("GITHUB_ACTIONS_", "   ")));
    }
}
