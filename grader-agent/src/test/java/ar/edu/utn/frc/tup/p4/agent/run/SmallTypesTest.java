package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Limits, the output tail and the daemon transport policy. */
class SmallTypesTest {

    @Test
    void limitsAcceptTheRunnersRangeAndRejectEverythingElse() {
        assertThatCode(() -> new RunnerLimits(1024, 65_536, 1_048_576, 86_400)).doesNotThrowAnyException();
        assertThatCode(() -> new RunnerLimits(0.1, 1, 1, 1)).doesNotThrowAnyException();

        assertThatThrownBy(() -> new RunnerLimits(0, 512, 100, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(Double.NaN, 512, 100, 60))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(1025, 512, 100, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(1, 0, 100, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(1, 65_537, 100, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(1, 512, 0, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(1, 512, 100, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RunnerLimits(1, 512, 100, 86_401)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theTailKeepsEverythingUnderTheCapacity() {
        TailBuffer tail = new TailBuffer(10);
        tail.append("abc".getBytes(StandardCharsets.UTF_8));
        tail.append("def".getBytes(StandardCharsets.UTF_8));

        assertThat(tail.text()).isEqualTo("abcdef");
        assertThat(tail.truncated()).isFalse();
    }

    @Test
    void theTailDropsTheOldestBytesAcrossChunks() {
        TailBuffer tail = new TailBuffer(5);
        tail.append("abcd".getBytes(StandardCharsets.UTF_8));
        tail.append("efg".getBytes(StandardCharsets.UTF_8));
        assertThat(tail.text()).isEqualTo("cdefg");
        assertThat(tail.truncated()).isTrue();

        tail.append("0123456789".getBytes(StandardCharsets.UTF_8));
        assertThat(tail.text()).isEqualTo("56789");
    }

    @Test
    void aChunkExactlyAsBigAsTheCapacityIsNotACut() {
        TailBuffer tail = new TailBuffer(3);
        tail.append("abc".getBytes(StandardCharsets.UTF_8));

        assertThat(tail.text()).isEqualTo("abc");
        assertThat(tail.truncated()).isFalse();
    }

    @Test
    void theTailNeverStartsInTheMiddleOfACharacter() {
        TailBuffer tail = new TailBuffer(5);
        // 2 bytes per e-acute: the last 5 bytes start with the second half of a character
        tail.append("ééé".getBytes(StandardCharsets.UTF_8));

        assertThat(tail.text()).isEqualTo("éé");
        assertThat(tail.truncated()).isTrue();
    }

    @Test
    void onlyLocalSocketsAreAcceptedForTheDaemon() {
        assertThatCode(() -> DockerClients.requireLocalSocket(URI.create("unix:///var/run/docker.sock")))
                .doesNotThrowAnyException();
        assertThatCode(() -> DockerClients.requireLocalSocket(URI.create("npipe:////./pipe/docker_engine")))
                .doesNotThrowAnyException();

        for (String host : new String[] {"tcp://127.0.0.1:2375", "ssh://host", "UNIX:///x"}) {
            assertThatThrownBy(() -> DockerClients.requireLocalSocket(URI.create(host)))
                    .isInstanceOf(RunException.class);
        }
        assertThatThrownBy(() -> DockerClients.requireLocalSocket(null)).isInstanceOf(RunException.class);
    }
}
