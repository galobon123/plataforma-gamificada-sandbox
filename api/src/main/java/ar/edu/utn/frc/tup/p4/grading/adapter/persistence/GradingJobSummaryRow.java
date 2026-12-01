package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Native projection that avoids hydrating large job payloads for issue #401. */
public interface GradingJobSummaryRow {

    /** @return public execution identifier */
    UUID getExecutionId();

    /** @return coordinator state */
    String getState();

    /** @return status scalar from the result */
    String getAgentStatus();

    /** @return earned points */
    BigDecimal getScoreEarned();

    /** @return available points */
    BigDecimal getScoreMax();

    /** @return enqueue timestamp */
    Instant getCreatedAt();

    /** @return completion timestamp */
    Instant getCompletedAt();

    /** @return evaluated commit */
    String getSourceSha();

    /** @return execution profile */
    String getProfileId();
}
