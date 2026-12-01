package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GradingJobViewTest {

    @Test
    @DisplayName("withSuiteScores replaces only the suite scores and keeps every other component")
    void withSuiteScoresKeepsTheRest() {
        final GradingJobView view = new GradingJobView(UUID.randomUUID(), "COMPLETED", "{}",
                new BigDecimal("1"), new BigDecimal("2"), "cfg", List.of(),
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:01Z"),
                Instant.parse("2026-01-01T00:00:02Z"), "attempt", "sha", "java21-junit", "cause",
                "1.2.2", "repo@sha256:" + "a".repeat(64));
        final List<SuiteScore> scores = List.of(
                new SuiteScore("s1", new BigDecimal("1"), new BigDecimal("2"), 1, 2));

        final GradingJobView changed = view.withSuiteScores(scores);

        assertThat(changed.suiteScores()).isEqualTo(scores);
        assertThat(changed).usingRecursiveComparison().ignoringFields("suiteScores").isEqualTo(view);
    }
}
