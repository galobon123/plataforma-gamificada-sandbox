package ar.edu.utn.frc.tup.p4.grading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JenkinsEndpointTest {

    @Test
    void toStringNeverContainsTheToken() {
        final JenkinsEndpoint endpoint = new JenkinsEndpoint("https://ci.example.org", "grade", "bot", "s3cr3t-token");

        assertThat(endpoint.toString()).contains("https://ci.example.org", "grade", "bot").doesNotContain("s3cr3t-token");
    }
}
