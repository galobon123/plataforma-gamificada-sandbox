package ar.edu.utn.frc.tup.p4.agent.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The fixed provider is for tests; it hands out the same redacted token. */
class FixedCredentialProviderTest {

    @Test
    void returnsTheSameTokenEveryTime() {
        FixedCredentialProvider provider = new FixedCredentialProvider("fixed-jwt");

        assertThat(provider.token().value()).isEqualTo("fixed-jwt");
        assertThat(provider.token()).isEqualTo(provider.token());
    }

    @Test
    void theTokenIsRedactedInToString() {
        assertThat(new FixedCredentialProvider("fixed-jwt").token().toString()).doesNotContain("fixed-jwt");
    }

    @Test
    void aBlankOrNullTokenIsRefused() {
        assertThatThrownBy(() -> new FixedCredentialProvider(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FixedCredentialProvider(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
