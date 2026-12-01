package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La tabla de E7 (HU-7.1-T1): una fila por caso. El status del agente solo cuenta cuando el job
 * está COMPLETED, es decir, cuando el resultado fue aceptado.
 */
class PublicExecutionStatusTest {

    @ParameterizedTest(name = "{0} + agente {1} -> {2}")
    @CsvSource(nullValues = "null", value = {
        // Ciclo de vida: el agente todavía no informó nada.
        "PENDING,      null,        QUEUED",
        "DISPATCHED,   null,        QUEUED",
        "RUNNING,      null,        RUNNING",
        // Fallas de infraestructura del ciclo de vida: nunca una nota cero.
        "INFRA_FAILED, null,        INTERNAL_ERROR",
        "TIMED_OUT,    null,        INTERNAL_ERROR",
        // Resultado aceptado: manda lo que informó el agente.
        "COMPLETED,    COMPLETED,   COMPLETED",
        "COMPLETED,    TIMEOUT,     TIMEOUT",
        "COMPLETED,    OOM,         MEMORY_LIMIT",
        "COMPLETED,    INFRA_ERROR, INTERNAL_ERROR"
    })
    void translatesEachRowOfTheTable(final GradingJobState state, final String agentStatus,
                                     final ExecutionStatus expected) {
        assertThat(PublicExecutionStatus.of(state, agentStatus)).isEqualTo(expected);
    }

    /**
     * Un error de compilación del alumno es nota, no infraestructura: el agente informa COMPLETED (con la
     * compilación FAILED adentro) y el puntaje da 0. Lo mismo una suite sola con timeout u OOM: el agente
     * informa COMPLETED y el detalle va en suites[]. La traducción no ve las suites, solo el status del job.
     */
    @Test
    void aCompilationErrorOrASingleSuiteTimeoutIsStillCompleted() {
        assertThat(PublicExecutionStatus.of(GradingJobState.COMPLETED, "COMPLETED"))
                .isEqualTo(ExecutionStatus.COMPLETED);
    }

    /** Un resultado aceptado sin status, o con uno que no es del vocabulario del agente, es falla nuestra. */
    @ParameterizedTest(name = "agente \"{0}\" -> INTERNAL_ERROR")
    @CsvSource(nullValues = "null", value = {"null", "''", "completed", "MEMORY_LIMIT", "INTERNAL_ERROR", "ERROR"})
    void anUnknownAgentStatusIsAnInternalErrorNeverAGrade(final String agentStatus) {
        assertThat(PublicExecutionStatus.of(GradingJobState.COMPLETED, agentStatus))
                .isEqualTo(ExecutionStatus.INTERNAL_ERROR);
    }

    /** Fuera de COMPLETED el status del agente se ignora: un resultado tardío no cambia un job ya cerrado. */
    @ParameterizedTest(name = "{0} ignora al agente")
    @CsvSource({
        "PENDING,      OOM,       QUEUED",
        "DISPATCHED,   COMPLETED, QUEUED",
        "RUNNING,      COMPLETED, RUNNING",
        "INFRA_FAILED, COMPLETED, INTERNAL_ERROR",
        "TIMED_OUT,    COMPLETED, INTERNAL_ERROR"
    })
    void ignoresTheAgentStatusOutsideCompleted(final GradingJobState state, final String agentStatus,
                                               final ExecutionStatus expected) {
        assertThat(PublicExecutionStatus.of(state, agentStatus)).isEqualTo(expected);
    }

    /** Ningún estado del job queda sin traducción. */
    @ParameterizedTest
    @EnumSource(GradingJobState.class)
    void everyJobStateHasAPublicStatus(final GradingJobState state) {
        assertThat(PublicExecutionStatus.of(state, "COMPLETED")).isNotNull();
        assertThat(PublicExecutionStatus.of(state, null)).isNotNull();
    }
}
