package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.time.Duration;
import java.util.Map;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.key;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.withTtlAndSkew;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.withTtlMaxAndMargin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobTokenPropertiesTest {

    @Test
    void acceptsAValidConfiguration() {
        assertThatCode(JobTokenTestSupport::properties).doesNotThrowAnyException();
        assertThat(properties().keyring()).containsOnlyKeys("k1");
    }

    @Test
    void rejectsATtlBelowOneMinute() {
        assertThatThrownBy(() -> withTtlAndSkew(Duration.ofSeconds(59), Duration.ofSeconds(30)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("app.security.agent-job-token.ttl");
    }

    @Test
    void rejectsATtlAboveOneHour() {
        assertThatThrownBy(() -> withTtlAndSkew(Duration.ofMinutes(61), Duration.ofSeconds(30)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("app.security.agent-job-token.ttl");
    }

    @Test
    void acceptsTheTtlBounds() {
        assertThatCode(() -> withTtlAndSkew(Duration.ofMinutes(1), Duration.ofSeconds(30))).doesNotThrowAnyException();
        assertThatCode(() -> withTtlAndSkew(Duration.ofHours(1), Duration.ofSeconds(30))).doesNotThrowAnyException();
    }

    @Test
    void rejectsAMaxTtlBelowTheTtl() {
        assertThatThrownBy(() -> withTtlMaxAndMargin(
                Duration.ofMinutes(15), Duration.ofMinutes(14), Duration.ofMinutes(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.max-ttl");
    }

    @Test
    void rejectsAMaxTtlAboveTwoHours() {
        assertThatThrownBy(() -> withTtlMaxAndMargin(
                Duration.ofMinutes(15), Duration.ofMinutes(121), Duration.ofMinutes(10)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.max-ttl");
    }

    @Test
    void acceptsTheMaxTtlAndQueueMarginBounds() {
        assertThatCode(() -> withTtlMaxAndMargin(Duration.ofMinutes(15), Duration.ofMinutes(15), Duration.ZERO))
                .doesNotThrowAnyException();
        assertThatCode(() -> withTtlMaxAndMargin(Duration.ofMinutes(15), Duration.ofHours(2), Duration.ofHours(1)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsANegativeQueueMargin() {
        assertThatThrownBy(() -> withTtlMaxAndMargin(
                Duration.ofMinutes(15), Duration.ofHours(1), Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.queue-margin");
    }

    @Test
    void rejectsAQueueMarginAboveOneHour() {
        assertThatThrownBy(() -> withTtlMaxAndMargin(
                Duration.ofMinutes(15), Duration.ofHours(1), Duration.ofMinutes(61)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.queue-margin");
    }

    @Test
    void bindsTheDefaultsOfTheNewProperties() {
        final JobTokenProperties bound = new Binder(new MapConfigurationPropertySource(Map.of(
                "app.security.agent-job-token.active-key-id", "k1",
                "app.security.agent-job-token.keys", "k1:" + key('a', 32))))
                .bind("app.security.agent-job-token", JobTokenProperties.class).get();

        assertThat(bound.ttl()).isEqualTo(Duration.ofMinutes(15));
        assertThat(bound.maxTtl()).isEqualTo(Duration.ofHours(1));
        assertThat(bound.queueMargin()).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void rejectsAClockSkewAboveTwoMinutes() {
        assertThatThrownBy(() -> withTtlAndSkew(Duration.ofMinutes(15), Duration.ofSeconds(121)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.clock-skew");
    }

    @Test
    void rejectsAMissingActiveKeyId() {
        assertThatThrownBy(() -> properties("", "k1:" + key('a', 32)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.active-key-id");
    }

    @Test
    void rejectsAnActiveKeyIdThatIsNotInTheKeys() {
        assertThatThrownBy(() -> properties("k2", "k1:" + key('a', 32)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.active-key-id");
    }

    @Test
    void rejectsEmptyKeys() {
        assertThatThrownBy(() -> properties("k1", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.keys");
    }

    @Test
    void rejectsAKeyShorterThan32Bytes() {
        assertThatThrownBy(() -> properties("k1", "k1:" + key('a', 31)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.keys");
    }

    @Test
    void rejectsInvalidBase64() {
        assertThatThrownBy(() -> properties("k1", "k1:***not base64***"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.keys");
    }

    @Test
    void rejectsAnEntryWithoutAKeyId() {
        assertThatThrownBy(() -> properties("k1", key('a', 32)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.security.agent-job-token.keys");
    }

    @Test
    void acceptsTwoKeysForRotation() {
        final JobTokenProperties props = properties("k2", "k1:" + key('a', 32) + ",k2:" + key('b', 40));
        assertThat(props.keyring()).containsOnlyKeys("k1", "k2");
    }

    @Test
    void toStringDoesNotLeakTheKeys() {
        assertThat(properties().toString()).doesNotContain(key('a', 32));
    }
}
