package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.EvaluationOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.SuiteScore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Respuesta de GET /executions/{id} (CA1-CA3): result se omite en cola.
 * @param executionId id de la ejecución
 * @param status estado técnico
 * @param outcome GRADED con puntaje o ERROR con INTERNAL_ERROR; ausente sin puntaje ni falla (HU-12.2-T3, D51)
 * @param result salida cruda de las ejecuciones históricas de {@code executions}, solo en terminales
 * @param score puntaje de los tests del camino nuevo (HU-7.1-T4)
 * @param scoreRatio earned / max entre 0 y 1 con cuatro decimales, solo con GRADED (HU-12.2-T3, D50)
 * @param suites estado de cada suite del camino nuevo (HU-7.1-T4)
 * @param tests resultado de cada test del camino nuevo (HU-7.1-T4)
 * @param compilation estado de la compilación (OK o FAILED), solo si el agente lo informó (issue 283)
 * @param failure información técnica del fallo cuando status es INTERNAL_ERROR (HU-12.1-T2, HU-12.2-T3)
 * @param createdAt creación persistida, solo para jobs terminales
 * @param completedAt cierre persistido, solo para jobs terminales
 * @param durationMs milisegundos desde claim a cierre, ausente si falta alguna fecha
 * @param attemptId intento evaluado, solo para jobs terminales
 * @param sourceSha commit evaluado, solo para jobs terminales
 * @param profileId perfil evaluado, solo para jobs terminales
 * @param toolVersion versión de la herramienta con la que corrió, solo en terminales; ausente en filas
 *                    anteriores a V44 (HU-12.3-T2, D66)
 * @param runnerImageDigest imagen del runner fijada por digest, solo en terminales; el mismo valor que el
 *                          evento (HU-12.3-T2)
 * @param components estado, compilación y puntaje de cada componente en un job multi-componente (issue 725)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExecutionResponse(@JsonProperty("execution_id") String executionId, String status,
                               String outcome,
                               RawResultResponse result, ScoreResponse score,
                               @JsonProperty("score_ratio") BigDecimal scoreRatio,
                               List<SuiteResponse> suites, List<TestResponse> tests,
                               CompilationResponse compilation,
                               FailureResponse failure,
                               @JsonProperty("created_at") Instant createdAt,
                               @JsonProperty("completed_at") Instant completedAt,
                               @JsonProperty("duration_ms") Long durationMs,
                               @JsonProperty("attempt_id") String attemptId,
                               @JsonProperty("source_sha") String sourceSha,
                               @JsonProperty("profile_id") String profileId,
                               @JsonProperty("tool_version") String toolVersion,
                               @JsonProperty("runner_image_digest") String runnerImageDigest,
                               @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ComponentResponse> components) {

    /**
     * Respuesta de una ejecución histórica (tabla {@code executions}): sin score, suites ni tests.
     * @param execId id de la ejecución
     * @param technicalStatus estado técnico
     * @param rawResult salida cruda, solo en estados terminales
     */
    public ExecutionResponse(final String execId, final String technicalStatus,
                             final RawResultResponse rawResult) {
        this(execId, technicalStatus, rawResult, null, null, null, null);
    }

    /**
     * Conserva el constructor previo sin inventar metadatos de ejecuciones históricas.
     * @param id identificador público
     * @param technicalStatus estado técnico
     * @param rawResult resultado histórico
     * @param jobScore puntaje
     * @param jobSuites suites
     * @param jobTests tests
     * @param jobCompilation compilación
     */
    public ExecutionResponse(final String id, final String technicalStatus, final RawResultResponse rawResult,
                             final ScoreResponse jobScore, final List<SuiteResponse> jobSuites,
                             final List<TestResponse> jobTests, final CompilationResponse jobCompilation) {
        this(id, technicalStatus, null, rawResult, jobScore, null, jobSuites, jobTests, jobCompilation, null,
                null, null, null, null, null, null, null, null, null);
    }

    /**
     * @param detail el detalle de la ejecución
     * @return la respuesta equivalente, con o sin resultado según la fase
     */
    public static ExecutionResponse from(final ExecutionDetail detail) {
        final ExecutionStatus status = detail.status();
        final RawResultResponse result = isTerminal(status) ? RawResultResponse.from(detail) : null;
        return new ExecutionResponse(detail.id().toString(), status.name(), result);
    }

    /**
     * El camino nuevo: estado público de E7 (HU-7.1-T1) y, con el
     * resultado aceptado, puntaje y detalle (HU-7.1-T4). Las suites y los
     * tests solo existen si el agente informó COMPLETED; la compilación
     * (issue 283) sigue la misma regla.
     * @param job la proyección del job de corrección
     * @return la respuesta del camino nuevo
     */
    public static ExecutionResponse from(final GradingJobView job) {
        final GradingJobState state = GradingJobState.valueOf(job.state());
        final AgentResultJson agentResult = AgentResultJson.parse(job.result());
        final ExecutionStatus status = PublicExecutionStatus.of(state, agentResult.status());
        final ScoreResponse score = state == GradingJobState.COMPLETED
                ? ScoreResponse.of(job.scoreEarned(), job.scoreMax()) : null;
        final RunMetadata run = isTerminal(status) ? RunMetadata.of(job) : RunMetadata.ABSENT;
        final boolean graded = status == ExecutionStatus.COMPLETED;
        final FailureResponse failure = status == ExecutionStatus.INTERNAL_ERROR
                ? FailureResponse.of(job.result(), job.failureCause()) : null;
        final Optional<EvaluationOutcome> outcome = EvaluationOutcome.of(status, score != null,
                agentResult.outcome());
        final BigDecimal scoreRatio = outcome.filter(EvaluationOutcome.GRADED::equals)
                .map(gradedOutcome -> score.toRatio()).orElse(null);
        final Map<String, String> visibilityById = graded
                ? SuiteVisibilityIndex.parse(job.gradingConfig()) : null;
        final Map<String, SuiteScore> scoresById = graded && job.suiteScores() != null
                ? indexSuiteScores(job.suiteScores()) : null;
        return new ExecutionResponse(job.executionId().toString(), status.name(),
                outcome.map(Enum::name).orElse(null), null, score, scoreRatio,
                graded ? agentResult.suites(visibilityById, scoresById) : null,
                graded ? agentResult.tests(visibilityById) : null,
                graded ? agentResult.compilation() : null,
                failure,
                run.createdAt(), run.completedAt(), run.durationMs(), run.attemptId(), run.sourceSha(),
                run.profileId(), run.toolVersion(), run.runnerImageDigest(),
                graded ? agentResult.components(scoresById) : null);
    }

    private static Map<String, SuiteScore> indexSuiteScores(final List<SuiteScore> suiteScores) {
        final Map<String, SuiteScore> index = new HashMap<>();
        for (final SuiteScore suiteScore : suiteScores) {
            index.put(suiteScore.suiteId(), suiteScore);
        }
        return index;
    }

    private static boolean isTerminal(final ExecutionStatus status) {
        return switch (status) {
            case COMPLETED, TIMEOUT, MEMORY_LIMIT, INTERNAL_ERROR -> true;
            case QUEUED, RUNNING -> false;
        };
    }
}
