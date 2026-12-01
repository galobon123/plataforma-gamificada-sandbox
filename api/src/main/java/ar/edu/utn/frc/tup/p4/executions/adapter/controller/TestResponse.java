package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Un método de test y su resultado (HU-7.1-T4). Sin mensaje ni traza: un
 * mensaje de aserción puede revelar un test oculto. Qué ve el alumno lo
 * decide G05.
 * @param suite suite a la que pertenece
 * @param className clase de test
 * @param methodName método de test
 * @param tags etiquetas del test
 * @param status PASSED, FAILED, ERROR, SKIPPED o NOT_RUN (un test que nunca corrió, issue 385)
 */
public record TestResponse(String suite, @JsonProperty("class_name") String className,
                           @JsonProperty("method_name") String methodName,
                           List<String> tags, String status) {
}
