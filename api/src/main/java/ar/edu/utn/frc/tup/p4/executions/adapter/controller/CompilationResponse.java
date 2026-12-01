package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Resultado de la compilación del camino nuevo (issues 283 y 386): estado y motivo opcional.
 *
 * @param status OK o FAILED
 * @param reason motivo cerrado cuando status es FAILED (project_too_large, timed_out, rejected);
 *               nulo si status es OK o no se informó
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CompilationResponse(String status, String reason) {
}
