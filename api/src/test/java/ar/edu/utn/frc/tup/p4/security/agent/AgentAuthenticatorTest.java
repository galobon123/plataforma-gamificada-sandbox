package ar.edu.utn.frc.tup.p4.security.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentAuthenticatorTest {

    @Test
    void theCallAwareMethodDefaultsToTheHeaderOnlyOne() {
        final AgentAuthenticator headerOnly = header -> new AgentIdentity(header, 1);

        assertThat(headerOnly.authenticate("Bearer x", new AgentCall(5L, true)))
                .isEqualTo(new AgentIdentity("Bearer x", 1));
    }
}
