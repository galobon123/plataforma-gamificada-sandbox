package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Backoff for transient failures: growing waits and an attempt cap (HU-1.2-T4). */
class RetryPolicyTest {

    private static final RetryConfig CONFIG = new RetryConfig(3,
            Duration.ofSeconds(1), Duration.ofSeconds(30), 2.0);

    @Test
    void theFirstRetryWaitsOneSecond() {
        final RetryOutcome outcome = new RetryPolicy(CONFIG).next(0, null);

        assertThat(outcome).isInstanceOf(RetryOutcome.Wait.class);
        assertThat(((RetryOutcome.Wait) outcome).delay()).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void eachRetryWaitsTwiceAsLongUntilTheAttemptsRunOut() {
        final RetryPolicy policy = new RetryPolicy(CONFIG);

        assertThat(policy.next(1, null))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofSeconds(2)));
        assertThat(policy.next(2, null))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofSeconds(4)));
        assertThat(policy.next(3, null)).isInstanceOf(RetryOutcome.GiveUp.class);
    }

    @Test
    void theWaitGrowsByTheConfiguredMultiplier() {
        final RetryConfig multiplier = new RetryConfig(5, Duration.ofMillis(500),
                Duration.ofSeconds(300), 3.0);

        assertThat(new RetryPolicy(multiplier).next(1, null))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofMillis(1500)));
    }

    @Test
    void aServerSuggestionReplacesTheCalculatedBackoff() {
        final RetryPolicy policy = new RetryPolicy(CONFIG);

        assertThat(policy.next(0, 5L))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofSeconds(5)));
        assertThat(policy.next(2, 5L))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofSeconds(5)));
    }

    @Test
    void aServerSuggestionBeyondTheMaxDelayIsCapped() {
        assertThat(new RetryPolicy(CONFIG).next(0, 120L))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofSeconds(30)));
    }

    @Test
    void aBackoffBeyondTheMaxDelayIsCapped() {
        final RetryConfig steep = new RetryConfig(2, Duration.ofSeconds(20),
                Duration.ofSeconds(30), 10.0);

        assertThat(new RetryPolicy(steep).next(1, null))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ofSeconds(30)));
    }

    @Test
    void givingUpExplainsThatTheAttemptsRanOut() {
        assertThat(new RetryPolicy(CONFIG).next(3, null))
                .isInstanceOfSatisfying(RetryOutcome.GiveUp.class,
                        giveUp -> assertThat(giveUp.reason()).contains("3"));
    }

    @Test
    void givingUpIgnoresAServerSuggestion() {
        assertThat(new RetryPolicy(CONFIG).next(3, 5L))
                .isInstanceOf(RetryOutcome.GiveUp.class);
    }

    @Test
    void aNegativeAttemptCountIsRejected() {
        assertThatThrownBy(() -> new RetryPolicy(CONFIG).next(-1, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNullConfigIsRejected() {
        assertThatThrownBy(() -> new RetryPolicy(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void aConfigWithoutAttemptsIsRejected() {
        assertThatThrownBy(() -> new RetryConfig(0, Duration.ZERO,
                Duration.ofSeconds(1), 2.0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConfigWithNegativeInitialDelayIsRejected() {
        assertThatThrownBy(() -> new RetryConfig(3, Duration.ofMillis(-1),
                Duration.ofSeconds(1), 2.0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConfigWhoseInitialDelayExceedsTheMaxIsRejected() {
        assertThatThrownBy(() -> new RetryConfig(3, Duration.ofSeconds(2),
                Duration.ofSeconds(1), 2.0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConfigBelowOneMultiplierIsRejected() {
        assertThatThrownBy(() -> new RetryConfig(3, Duration.ofSeconds(1),
                Duration.ofSeconds(5), 0.5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConfigWithANotANumberMultiplierIsRejected() {
        assertThatThrownBy(() -> new RetryConfig(3, Duration.ofSeconds(1),
                Duration.ofSeconds(5), Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aZeroInitialDelayIsAllowed() {
        final RetryPolicy policy = new RetryPolicy(new RetryConfig(2, Duration.ZERO,
                Duration.ofSeconds(1), 2.0));

        assertThat(policy.next(0, null))
                .isInstanceOfSatisfying(RetryOutcome.Wait.class,
                        wait -> assertThat(wait.delay()).isEqualTo(Duration.ZERO));
    }
}