package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.adapter.controller.ResultEnvelopeReader;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultEnvelope;

import java.nio.charset.StandardCharsets;

/**
 * Fluent builder for creating {@link ResultEnvelope} payload fixtures.
 */
public final class ResultEnvelopeTestBuilder {

    /** Default job identifier. */
    private static final long DEFAULT_JOB_ID = 42L;

    /** Default status. */
    private static final String DEFAULT_STATUS = "PASSED";

    /** Default score. */
    private static final double DEFAULT_SCORE = 10.0;

    /** Default max score. */
    private static final double DEFAULT_MAX_SCORE = 10.0;

    private long jobId = DEFAULT_JOB_ID;
    private String status = DEFAULT_STATUS;
    private double score = DEFAULT_SCORE;
    private double maxScore = DEFAULT_MAX_SCORE;
    private String suitesJson = "[{\"id\":\"suite-1\",\"status\":\"COMPLETED\"}]";

    private ResultEnvelopeTestBuilder() {
    }

    /**
     * Entrypoint for builder with valid defaults.
     * @return a new builder
     */
    public static ResultEnvelopeTestBuilder aResultEnvelope() {
        return new ResultEnvelopeTestBuilder();
    }

    /**
     * Overrides job identifier.
     * @param id job id
     * @return this builder
     */
    public ResultEnvelopeTestBuilder withJobId(final long id) {
        this.jobId = id;
        return this;
    }

    /**
     * Overrides agent status.
     * @param agentStatus status string
     * @return this builder
     */
    public ResultEnvelopeTestBuilder withStatus(final String agentStatus) {
        this.status = agentStatus;
        return this;
    }

    /**
     * Overrides score values.
     * @param earned earned points
     * @param max max points
     * @return this builder
     */
    public ResultEnvelopeTestBuilder withScores(final double earned, final double max) {
        this.score = earned;
        this.maxScore = max;
        return this;
    }

    /**
     * Overrides suites JSON snippet.
     * @param json suites JSON array
     * @return this builder
     */
    public ResultEnvelopeTestBuilder withSuitesJson(final String json) {
        this.suitesJson = json;
        return this;
    }

    /**
     * Serializes the payload to raw JSON text.
     * @return serialized JSON
     */
    public String toJson() {
        return "{"
                + "\"job_id\":\"" + jobId + "\","
                + "\"status\":\"" + status + "\","
                + "\"score\":" + score + ","
                + "\"max_score\":" + maxScore + ","
                + "\"suites\":" + suitesJson
                + "}";
    }

    /**
     * Builds the parsed {@link ResultEnvelope} validating the schema.
     * @return parsed envelope
     */
    public ResultEnvelope build() {
        final byte[] bytes = toJson().getBytes(StandardCharsets.UTF_8);
        return ResultEnvelopeReader.parse(jobId, bytes);
    }
}
