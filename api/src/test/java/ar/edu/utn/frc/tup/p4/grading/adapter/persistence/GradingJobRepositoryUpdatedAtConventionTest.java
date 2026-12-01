package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

/**
 * Guards the convention behind issue #462: every native {@code UPDATE} of the
 * grading_job table stamps {@code updated_at}, because the table has no trigger
 * for it. A new UPDATE added without the stamp fails here instead of silently
 * leaving the column frozen at its insert value.
 */
class GradingJobRepositoryUpdatedAtConventionTest {

    /** Column assignment every UPDATE of the repository must contain. */
    private static final String STAMP = "updated_at = now()";

    @Test
    @DisplayName("every native UPDATE of GradingJobRepository stamps updated_at")
    void everyNativeUpdateStampsUpdatedAt() {
        final var updates = Arrays.stream(GradingJobRepository.class.getDeclaredMethods())
                .map(method -> method.getAnnotation(Query.class))
                .filter(Objects::nonNull)
                .map(Query::value)
                .filter(sql -> sql.contains("UPDATE grading_job"))
                .toList();

        assertThat(updates).as("the repository declares native UPDATEs").isNotEmpty();
        assertThat(updates).allSatisfy(sql -> assertThat(sql).contains(STAMP));
    }
}
