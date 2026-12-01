package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CompilationResponse;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionResponse;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ScoreResponse;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.SuiteResponse;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.TestResponse;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Fluent test builder for {@link ExecutionResponse} and related HTTP DTOs (HU-7.1-T4).
 * Constructs response envelopes simulating completed, queued, and error scenarios.
 */
public final class ExecutionResponseTestBuilder {

    private String executionId = UUID.randomUUID().toString();
    private String status = "COMPLETED";
    private BigDecimal earnedScore = new BigDecimal("100.00");
    private BigDecimal maxScore = new BigDecimal("100.00");
    private String compilationStatus = "OK";
    private final List<SuiteResponse> suites = new ArrayList<>();
    private final List<TestResponse> tests = new ArrayList<>();

    private ExecutionResponseTestBuilder() {
        suites.add(new SuiteResponse("unit-tests", "COMPLETED"));
        tests.add(new TestResponse("unit-tests", "org.example.AppTest", "testOne", List.of("smoke"), "PASSED"));
        tests.add(new TestResponse("unit-tests", "org.example.AppTest", "testTwo", List.of(), "PASSED"));
    }

    public static ExecutionResponseTestBuilder anExecutionResponse() {
        return new ExecutionResponseTestBuilder();
    }

    public ExecutionResponseTestBuilder withExecutionId(String executionId) {
        this.executionId = executionId;
        return this;
    }

    public ExecutionResponseTestBuilder withStatus(String status) {
        this.status = status;
        return this;
    }

    public ExecutionResponseTestBuilder withScore(BigDecimal earned, BigDecimal max) {
        this.earnedScore = earned;
        this.maxScore = max;
        return this;
    }

    public ExecutionResponseTestBuilder withCompilation(String compilationStatus) {
        this.compilationStatus = compilationStatus;
        return this;
    }

    public ExecutionResponseTestBuilder addSuite(String suiteId, String suiteStatus) {
        this.suites.add(new SuiteResponse(suiteId, suiteStatus));
        return this;
    }

    public ExecutionResponseTestBuilder addTest(String suiteId, String className, String methodName, String status) {
        this.tests.add(new TestResponse(suiteId, className, methodName, List.of(), status));
        return this;
    }

    public ExecutionResponseTestBuilder asQueued() {
        this.status = "QUEUED";
        this.earnedScore = null;
        this.maxScore = null;
        this.compilationStatus = null;
        this.suites.clear();
        this.tests.clear();
        return this;
    }

    public ExecutionResponse build() {
        ScoreResponse score = (earnedScore != null && maxScore != null)
                ? new ScoreResponse(earnedScore, maxScore)
                : null;
        return new ExecutionResponse(
                executionId,
                status,
                null,
                score,
                suites.isEmpty() ? null : Collections.unmodifiableList(new ArrayList<>(suites)),
                tests.isEmpty() ? null : Collections.unmodifiableList(new ArrayList<>(tests)),
                compilationStatus == null ? null : new CompilationResponse(compilationStatus, null)
        );
    }
}
