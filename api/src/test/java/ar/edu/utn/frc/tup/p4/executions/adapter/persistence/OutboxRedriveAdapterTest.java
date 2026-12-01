package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link OutboxRedriveAdapter} (issue #563).
 */
class OutboxRedriveAdapterTest {

    private final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
    private final OutboxRedriveAdapter adapter = new OutboxRedriveAdapter(repository);

    @Test
    @DisplayName("redriveById reports true when the repository reset one quarantined row")
    void redriveByIdReportsTrueWhenARowWasReset() {
        final UUID id = UUID.randomUUID();
        when(repository.redriveQuarantinedById(id)).thenReturn(1);

        assertThat(adapter.redriveById(id)).isTrue();
        verify(repository).redriveQuarantinedById(id);
    }

    @Test
    @DisplayName("redriveById reports false when the row is missing or not quarantined")
    void redriveByIdReportsFalseWhenNothingWasReset() {
        final UUID id = UUID.randomUUID();
        when(repository.redriveQuarantinedById(id)).thenReturn(0);

        assertThat(adapter.redriveById(id)).isFalse();
    }

    @Test
    @DisplayName("redriveQuarantinedBetween delegates the window and returns the reset count")
    void redriveQuarantinedBetweenDelegatesTheWindow() {
        final Instant from = Instant.parse("2026-10-21T00:00:00Z");
        final Instant to = Instant.parse("2026-10-22T00:00:00Z");
        when(repository.redriveQuarantinedBetween(from, to)).thenReturn(7);

        assertThat(adapter.redriveQuarantinedBetween(from, to)).isEqualTo(7);
        verify(repository).redriveQuarantinedBetween(from, to);
    }

    @Test
    @DisplayName("Rejects a null repository in the constructor")
    void rejectsNullRepository() {
        assertThatThrownBy(() -> new OutboxRedriveAdapter(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("repository");
    }

    @Test
    @DisplayName("Rejects null arguments")
    void rejectsNullArguments() {
        final Instant now = Instant.parse("2026-10-22T00:00:00Z");

        assertThatThrownBy(() -> adapter.redriveById(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> adapter.redriveQuarantinedBetween(null, now))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> adapter.redriveQuarantinedBetween(now, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Rejects an empty or inverted window")
    void rejectsEmptyOrInvertedWindow() {
        final Instant from = Instant.parse("2026-10-22T00:00:00Z");

        assertThatThrownBy(() -> adapter.redriveQuarantinedBetween(from, from))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("before");
        assertThatThrownBy(() -> adapter.redriveQuarantinedBetween(from, from.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
