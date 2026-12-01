package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import org.junit.jupiter.api.Test;

/** The runner container is only ever supervised through a local socket (HU-3.2). */
class DockerClientsTest {

    @Test
    void connectRefusesARemoteDaemonInsteadOfBuildingClientsForIt() {
        DockerClientConfig remote = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withApiVersion(DockerClients.API_VERSION)
                .withDockerHost("tcp://127.0.0.1:2375").build();

        assertThatThrownBy(() -> DockerClients.connect(remote))
                .isInstanceOf(RunException.class)
                .hasMessage("docker host must be a local unix or npipe socket");
    }
}
