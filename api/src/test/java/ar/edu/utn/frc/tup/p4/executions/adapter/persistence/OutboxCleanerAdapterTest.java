package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test for {@link OutboxCleanerAdapter} (issue #398).
 */
class OutboxCleanerAdapterTest {

    @Test
    @DisplayName("Delegates purgePublishedBefore to repository and returns deleted count")
    void delegatesToRepository() {
        final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
        final OutboxCleanerAdapter adapter = new OutboxCleanerAdapter(repository);

        final Instant cutoff = Instant.parse("2026-10-01T00:00:00Z");
        final int batchSize = 50;

        when(repository.deletePublishedBefore(cutoff, batchSize)).thenReturn(12);

        final int deleted = adapter.purgePublishedBefore(cutoff, batchSize);

        assertThat(deleted).isEqualTo(12);
        verify(repository).deletePublishedBefore(cutoff, batchSize);
    }

    @Test
    @DisplayName("Rejects null repository in constructor")
    void rejectsNullRepository() {
        assertThatThrownBy(() -> new OutboxCleanerAdapter(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("repository");
    }

    @Test
    @DisplayName("Rejects null cutoff in purgePublishedBefore")
    void rejectsNullCutoff() {
        final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
        final OutboxCleanerAdapter adapter = new OutboxCleanerAdapter(repository);

        assertThatThrownBy(() -> adapter.purgePublishedBefore(null, 10))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("cutoff");
    }

    @Test
    @DisplayName("Rejects non-positive batchSize in purgePublishedBefore")
    void rejectsNonPositiveBatchSize() {
        final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
        final OutboxCleanerAdapter adapter = new OutboxCleanerAdapter(repository);
        final Instant cutoff = Instant.now();

        assertThatThrownBy(() -> adapter.purgePublishedBefore(cutoff, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("batchSize must be positive");

        assertThatThrownBy(() -> adapter.purgePublishedBefore(cutoff, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("batchSize must be positive");
    }
}
