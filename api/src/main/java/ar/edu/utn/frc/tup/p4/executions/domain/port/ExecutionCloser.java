package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;

/**
 * Cierre de la ejecución ligada a un job de corrección. Participa de la
 * transacción de quien llama.
 */
public interface ExecutionCloser {

    /**
     * Cierra la ejecución si sigue en curso y registra ExecutionCompleted.
     * @param jobId identificador del job de corrección
     * @param status estado terminal de la ejecución
     * @return 1 si esta llamada la cerró, 0 si ya estaba cerrada, no existe
     *     o el job es un dry-run
     */
    int closeByJob(long jobId, ExecutionStatus status);
}
