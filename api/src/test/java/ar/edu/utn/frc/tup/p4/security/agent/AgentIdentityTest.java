package ar.edu.utn.frc.tup.p4.security.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentIdentityTest {

    @Test
    void twoArgumentConstructorLeavesTheTokenIdNull() {
        final AgentIdentity identity = new AgentIdentity("7", 2);

        assertThat(identity.tokenId()).isNull();
        assertThat(identity).isEqualTo(new AgentIdentity("7", 2, null));
    }

    @Test
    void carriesTheTokenIdOfAJobToken() {
        assertThat(new AgentIdentity("jenkins:job-1", 1, "jti-1").tokenId()).isEqualTo("jti-1");
    }
}
