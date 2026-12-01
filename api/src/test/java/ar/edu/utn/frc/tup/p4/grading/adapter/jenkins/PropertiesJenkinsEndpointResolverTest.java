package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import org.junit.jupiter.api.Test;

class PropertiesJenkinsEndpointResolverTest {

    private final PropertiesJenkinsEndpointResolver resolver = new PropertiesJenkinsEndpointResolver(
            new JenkinsProperties("https://ci.example.org/", "folder/grade", "bot", "api-token", false));

    @Test
    void resolvesTheConfiguredJenkins() {
        assertThat(resolver.resolve(null)).isEqualTo(
                new JenkinsEndpoint("https://ci.example.org", "folder/grade", "bot", "api-token"));
    }

    @Test
    void aStoredJenkinsKeepsItsLocationWithTheConfiguredCredentials() {
        assertThat(resolver.resolveStored("https://old.example.org", "old/job"))
                .isEqualTo(new JenkinsEndpoint("https://old.example.org", "old/job", "bot", "api-token"));
    }
}
