package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Estado, compilación y puntaje de un componente seleccionado, en un job de grading multi-componente
 * (issue 725, schema_version 3).
 * @param componentId identificador del componente, del manifest
 * @param status COMPLETED, TIMEOUT, OOM o INFRA_ERROR, propio de ese componente
 * @param compilation estado de compilación propio de ese componente
 * @param score suma de los puntajes de las suites de ese componente, nulo si ninguna tiene puntaje
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ComponentResponse(@JsonProperty("component_id") String componentId, String status,
                                CompilationResponse compilation, ScoreResponse score) {
}
