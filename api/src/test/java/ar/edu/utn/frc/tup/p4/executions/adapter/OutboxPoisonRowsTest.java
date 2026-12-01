package ar.edu.utn.frc.tup.p4.executions.adapter;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboxPoisonRowsTest {

    @Test
    void rejectsNonPositiveMaxAttempts() {
        assertThrows(IllegalArgumentException.class, () -> new OutboxPoisonRows(0));
        assertThrows(IllegalArgumentException.class, () -> new OutboxPoisonRows(-5));
    }

    @Test
    void tracksFailuresAndReportsQuarantineMomentOnce() {
        OutboxPoisonRows tracker = new OutboxPoisonRows(3);
        UUID rowId = UUID.randomUUID();

        assertFalse(tracker.isQuarantined(rowId));

        assertFalse(tracker.recordFailure(rowId));
        assertFalse(tracker.isQuarantined(rowId));

        assertFalse(tracker.recordFailure(rowId));
        assertFalse(tracker.isQuarantined(rowId));

        assertTrue(tracker.recordFailure(rowId));
        assertTrue(tracker.isQuarantined(rowId));

        assertFalse(tracker.recordFailure(rowId));
        assertTrue(tracker.isQuarantined(rowId));
    }

    @Test
    void recordSuccessClearsFailuresAndRemovesFromQuarantine() {
        OutboxPoisonRows tracker = new OutboxPoisonRows(2);
        UUID rowId = UUID.randomUUID();

        tracker.recordFailure(rowId);
        assertTrue(tracker.recordFailure(rowId));
        assertTrue(tracker.isQuarantined(rowId));

        tracker.recordSuccess(rowId);
        assertFalse(tracker.isQuarantined(rowId));

        assertFalse(tracker.recordFailure(rowId));
        assertTrue(tracker.recordFailure(rowId));
        assertTrue(tracker.isQuarantined(rowId));
    }

    @Test
    void rejectsNullArguments() {
        OutboxPoisonRows tracker = new OutboxPoisonRows(3);

        assertThrows(NullPointerException.class, () -> tracker.recordFailure(null));
        assertThrows(NullPointerException.class, () -> tracker.isQuarantined(null));
        assertThrows(NullPointerException.class, () -> tracker.recordSuccess(null));
    }

    @Test
    void reportsQuarantineMomentExactlyOnceConcurrently() throws InterruptedException, ExecutionException {
        int threads = 10;
        int attempts = 50;
        OutboxPoisonRows tracker = new OutboxPoisonRows(attempts);
        UUID rowId = UUID.randomUUID();

        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                tasks.add(() -> tracker.recordFailure(rowId));
            }
            List<Future<Boolean>> results = executor.invokeAll(tasks);

            long quarantineTransitions = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    quarantineTransitions++;
                }
            }

            assertThat(quarantineTransitions).isEqualTo(1);
            assertTrue(tracker.isQuarantined(rowId));
        } finally {
            executor.shutdownNow();
        }
    }
}
