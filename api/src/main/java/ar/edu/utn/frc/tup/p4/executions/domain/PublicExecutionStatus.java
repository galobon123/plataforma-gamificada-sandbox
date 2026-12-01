package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * Traducción única del estado de un job al estado público (HU-7.1-T1,
 * tabla de E7). La usan las lecturas (GET de ejecución y de dry-run);
 * el cierre por evento traduce el status del agente con la misma
 * regla ({@link #fromAgent}), así no dicen cosas distintas del job.
 * Una falla de infraestructura es INTERNAL_ERROR, nunca una nota cero.
 */
public final class PublicExecutionStatus {

    private PublicExecutionStatus() {
    }

    /**
     * El status del agente solo cuenta en COMPLETED (resultado aceptado).
     * Sin default: un estado nuevo del job no compila hasta mapearlo.
     * @param state estado interno del job
     * @param agentStatus status del agente; null si todavía no hay
     * @return el estado público
     */
    public static ExecutionStatus of(final GradingJobState state, final String agentStatus) {
        return switch (state) {
            case PENDING, DISPATCHED -> ExecutionStatus.QUEUED;
            case RUNNING -> ExecutionStatus.RUNNING;
            case INFRA_FAILED, TIMED_OUT -> ExecutionStatus.INTERNAL_ERROR;
            case COMPLETED -> fromAgent(agentStatus);
        };
    }

    /**
     * TIMEOUT y OOM son de la corrida entera: una suite sola que vence
     * llega como COMPLETED, igual que un error de compilación (es nota).
     * Es la única copia de la tabla E7 para el status del agente:
     * {@code AgentResultStatus} traduce el JSON del resultado con esta regla.
     * @param agentStatus status informado; otro valor es falla nuestra
     * @return el estado público
     */
    public static ExecutionStatus fromAgent(final String agentStatus) {
        if (agentStatus == null) {
            return ExecutionStatus.INTERNAL_ERROR;
        }
        return switch (agentStatus) {
            case "COMPLETED" -> ExecutionStatus.COMPLETED;
            case "TIMEOUT" -> ExecutionStatus.TIMEOUT;
            case "OOM" -> ExecutionStatus.MEMORY_LIMIT;
            default -> ExecutionStatus.INTERNAL_ERROR;
        };
    }
}
