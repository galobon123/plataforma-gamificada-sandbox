package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.UUID;

/**
 * Proyección de lectura de una ejecución.
 * @param id identificador de la ejecución
 * @param status estado técnico
 * @param stdout salida estándar cruda
 * @param stderr salida de error cruda
 * @param reports arreglo JSON de reportes crudos
 * @param toolExitCode código de salida de la herramienta
 */
public record ExecutionDetail(UUID id, ExecutionStatus status, String stdout,
                             String stderr, String reports, Integer toolExitCode) {
}
