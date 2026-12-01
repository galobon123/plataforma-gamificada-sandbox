package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link GradingCoordinatorProperties}.
 */
class GradingCoordinatorPropertiesTest {

    @Test
    void customValidValuesAreAccepted() {
        final GradingCoordinatorProperties props = new GradingCoordinatorProperties(
                1000L, 5, false, 2, 50, 30000L, 15, 45000L, false, 25);

        assertEquals(1000L, props.fixedDelayMs());
        assertEquals(5, props.batchSize());
        assertFalse(props.dispatchedTimeoutCheckEnabled());
        assertEquals(2, props.dispatchedTimeoutMinutes());
        assertEquals(50, props.dispatchedBatchSize());
        assertEquals(30000L, props.dispatchedSweepDelayMs());
        assertEquals(15, props.runningTimeoutMarginSeconds());
        assertEquals(45000L, props.runningSweepDelayMs());
        assertFalse(props.runningTimeoutCheckEnabled());
        assertEquals(25, props.runningBatchSize());
    }

    @Test
    void zeroBatchSizeIsRejectedNamingProperty() {
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 0, true, 3, 100, 60000L, 30, 60000L, true, 100));

        assertTrue(ex.getMessage().contains("app.grading.coordinator.batch-size"));
        assertTrue(ex.getMessage().contains("got 0"));
    }

    @Test
    void negativeBatchSizeIsRejectedNamingProperty() {
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, -5, true, 3, 100, 60000L, 30, 60000L, true, 100));

        assertTrue(ex.getMessage().contains("app.grading.coordinator.batch-size"));
        assertTrue(ex.getMessage().contains("got -5"));
    }

    @Test
    void zeroDispatchedTimeoutMinutesIsRejectedNamingProperty() {
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 10, true, 0, 100, 60000L, 30, 60000L, true, 100));

        assertTrue(ex.getMessage().contains("app.grading.coordinator.dispatched-timeout-minutes"));
        assertTrue(ex.getMessage().contains("got 0"));
    }

    @Test
    void zeroDispatchedBatchSizeIsRejectedNamingProperty() {
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 10, true, 3, 0, 60000L, 30, 60000L, true, 100));

        assertTrue(ex.getMessage().contains("app.grading.coordinator.dispatched-batch-size"));
        assertTrue(ex.getMessage().contains("got 0"));
    }

    @Test
    void negativeRunningTimeoutMarginIsRejectedNamingProperty() {
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 10, true, 3, 100, 60000L, -1, 60000L, true, 100));

        assertTrue(ex.getMessage().contains("app.grading.coordinator.running-timeout-margin-seconds"));
        assertTrue(ex.getMessage().contains("got -1"));
    }

    @Test
    void zeroRunningTimeoutMarginIsAccepted() {
        assertDoesNotThrow(() ->
                new GradingCoordinatorProperties(5000L, 10, true, 3, 100, 60000L, 0, 60000L, true, 100));
    }

    @Test
    void nonPositiveDelaysAreRejectedNamingProperty() {
        final IllegalArgumentException exFixed = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(0L, 10, true, 3, 100, 60000L, 30, 60000L, true, 100));
        assertTrue(exFixed.getMessage().contains("app.grading.coordinator.fixed-delay-ms"));

        final IllegalArgumentException exDispatched = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 10, true, 3, 100, -10L, 30, 60000L, true, 100));
        assertTrue(exDispatched.getMessage().contains("app.grading.coordinator.dispatched-sweep-delay-ms"));

        final IllegalArgumentException exRunning = assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 10, true, 3, 100, 60000L, 30, 0L, true, 100));
        assertTrue(exRunning.getMessage().contains("app.grading.coordinator.running-sweep-delay-ms"));
    }

    @Test
    void runningBatchSizeBelowOneIsRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                new GradingCoordinatorProperties(5000L, 10, true, 3, 100, 60000L, 30, 60000L, true, 0));
    }

    // Issue #564: the main application.properties sets the value production runs with and
    // overrides the record default; the test classpath shadows that file, so read it by path.
    @Test
    void theMainConfigurationWaitsFifteenMinutesForADispatchedJob() throws IOException {
        final Properties main = new Properties();
        try (Reader reader = Files.newBufferedReader(
                Path.of("src/main/resources/application.properties"), StandardCharsets.UTF_8)) {
            main.load(reader);
        }

        assertEquals("15", main.getProperty("app.grading.coordinator.dispatched-timeout-minutes"));
    }
}
