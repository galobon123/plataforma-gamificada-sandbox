package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Estado de ejecución de una suite (HU-7.1-T4, HU-8.4-T2, HU-8.4-T7).
 * @param id identificador de la suite en el grading.yml
 * @param status COMPLETED, TIMEOUT, OOM o ERROR
 * @param visibility tests, status o score
 * @param score puntaje obtenido y máximo de la suite (HU-8.4-T7)
 * @param passedTests cantidad de tests aprobados de la suite (HU-8.4-T7)
 * @param totalTests cantidad total de tests evaluados de la suite (HU-8.4-T7)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SuiteResponse(String id, String status, String visibility,
                            ScoreResponse score,
                            @JsonProperty("passed_tests") Integer passedTests,
                            @JsonProperty("total_tests") Integer totalTests) {

    /**
     * Backward-compatible constructor defaulting visibility to tests and without scores.
     * @param suiteId identificador de la suite en el grading.yml
     * @param suiteStatus COMPLETED, TIMEOUT, OOM o ERROR
     */
    public SuiteResponse(final String suiteId, final String suiteStatus) {
        this(suiteId, suiteStatus, "tests", null, null, null);
    }

    /**
     * Backward-compatible constructor without scores.
     * @param suiteId identificador de la suite en el grading.yml
     * @param suiteStatus COMPLETED, TIMEOUT, OOM o ERROR
     * @param suiteVisibility tests, status o score
     */
    public SuiteResponse(final String suiteId, final String suiteStatus, final String suiteVisibility) {
        this(suiteId, suiteStatus, suiteVisibility, null, null, null);
    }
}
