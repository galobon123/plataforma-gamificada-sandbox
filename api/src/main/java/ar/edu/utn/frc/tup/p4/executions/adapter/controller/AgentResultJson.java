package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.SuiteScore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * El resultado normalizado del agente (HU-4.4), leído para el GET. Copia
 * solo campos conocidos: un mensaje, una traza o la evidencia no pueden
 * llegar a la respuesta aunque vengan en el JSON.
 */
final class AgentResultJson {

    /** Lector del JSON guardado en grading_job.result. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Nombre del campo status, en la raíz y en cada suite, test y compilación. */
    private static final String STATUS_FIELD = "status";

    /** Estado OK de compilación. */
    private static final String STATUS_OK = "OK";

    /** Estado FAILED de compilación. */
    private static final String STATUS_FAILED = "FAILED";

    /** Decimales de un puntaje de componente, igual al de una suite (issue 725). */
    private static final int SCORE_SCALE = 2;

    /** Raíz del resultado; MissingNode si no hay resultado o no se lee. */
    private final JsonNode root;

    private AgentResultJson(final JsonNode parsed) {
        this.root = parsed;
    }

    /**
     * @param json el resultado guardado, nulo si todavía no hay
     * @return el lector; vacío si el JSON falta o está roto
     */
    static AgentResultJson parse(final String json) {
        if (json == null || json.isBlank()) {
            return new AgentResultJson(MissingNode.getInstance());
        }
        try {
            return new AgentResultJson(MAPPER.readTree(json));
        } catch (JsonProcessingException ex) {
            return new AgentResultJson(MissingNode.getInstance());
        }
    }

    /**
     * @return COMPLETED, TIMEOUT, OOM o INFRA_ERROR; vacío si no hay
     */
    String status() {
        return root.path(STATUS_FIELD).asText("");
    }

    /**
     * @return cause.code reported inside result JSON; empty if missing
     */
    String causeCode() {
        return root.path("cause").path("code").asText("");
    }

    /**
     * @return outcome explicitly reported in result JSON (e.g. NOT_APPLICABLE); empty if missing
     */
    String outcome() {
        return root.path("outcome").asText("");
    }

    /**
     * @return las suites con su estado de ejecución y visibilidad por defecto
     */
    List<SuiteResponse> suites() {
        return suites(Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * @param visibilityById mapa de id de suite a visibilidad
     * @param scoresById mapa de id de suite a puntaje
     * @return suites con visibilidad y puntaje
     */
    List<SuiteResponse> suites(final Map<String, String> visibilityById,
                               final Map<String, SuiteScore> scoresById) {
        final List<SuiteResponse> suites = new ArrayList<>();
        for (final JsonNode suite : root.path("suites")) {
            final String id = text(suite, "id");
            final String visibility = SuiteVisibilityIndex.visibilityOf(visibilityById, id);
            final SuiteScore score = scoresById != null ? scoresById.get(id) : null;
            final ScoreResponse suiteScore = score != null
                    ? ScoreResponse.of(score.earned(), score.max()) : null;
            final Integer passedTests = score != null ? score.passedTests() : null;
            final Integer totalTests = score != null ? score.totalTests() : null;
            suites.add(new SuiteResponse(id, text(suite, STATUS_FIELD), visibility,
                    suiteScore, passedTests, totalTests));
        }
        return suites;
    }

    /**
     * @return the reported tests and the ones that never ran, empty when there is none
     */
    List<TestResponse> tests() {
        return tests(Collections.emptyMap());
    }

    /**
     * @param visibilityById map of suite id to visibility
     * @return the reported tests and the discovered ones that never ran
     */
    List<TestResponse> tests(final Map<String, String> visibilityById) {
        final List<TestResponse> reported = reportedTests();
        final List<TestResponse> tests = new ArrayList<>(reported);
        tests.addAll(NotRunTests.of(root, reported, visibilityById, compilation()));
        return tests;
    }

    /**
     * @return el estado OK o FAILED de la compilación; null si falta o es otro valor
     */
    CompilationResponse compilation() {
        return compilationOf(root.path("compilation"));
    }

    /**
     * Componentes de un job multi-componente (issue 725), con su puntaje agrupado a partir del
     * {@code component_id} de cada suite. Vacío para un job v1/v2, que no trae el array raíz {@code components}.
     * @param scoresById mapa de id de suite a puntaje, el mismo que usa {@link #suites}
     * @return los componentes del job, en el orden en que los informó el agente
     */
    List<ComponentResponse> components(final Map<String, SuiteScore> scoresById) {
        final Map<String, String> componentBySuite = componentBySuite();
        final List<ComponentResponse> components = new ArrayList<>();
        for (final JsonNode comp : root.path("components")) {
            final String componentId = text(comp, "component_id");
            if (componentId == null) {
                continue;
            }
            components.add(new ComponentResponse(componentId, text(comp, STATUS_FIELD),
                    compilationOf(comp.path("compilation")), scoreOf(componentId, componentBySuite, scoresById)));
        }
        return components;
    }

    /**
     * Teacher-only: the student-facing responses never call it (issue #569).
     * @return the stored evidence; empty when the result has none or it is not an object
     */
    Optional<ExecutionEvidenceResponse> evidence() {
        final JsonNode evidence = root.path("evidence");
        if (!evidence.isObject()) {
            return Optional.empty();
        }
        return Optional.of(new ExecutionEvidenceResponse(evidence.path("stdout").asText(""),
                evidence.path("stderr").asText(""), evidence.path("truncated").asBoolean(false)));
    }

    private List<TestResponse> reportedTests() {
        final List<TestResponse> tests = new ArrayList<>();
        for (final JsonNode test : root.path("tests")) {
            tests.add(new TestResponse(text(test, "suite"), text(test, "class_name"),
                    text(test, "method_name"), tags(test), text(test, STATUS_FIELD)));
        }
        return tests;
    }

    private Map<String, String> componentBySuite() {
        final Map<String, String> bySuite = new HashMap<>();
        for (final JsonNode suite : root.path("suites")) {
            final String suiteId = text(suite, "id");
            final String componentId = text(suite, "component_id");
            if (suiteId != null && componentId != null) {
                bySuite.put(suiteId, componentId);
            }
        }
        return bySuite;
    }

    private static CompilationResponse compilationOf(final JsonNode compNode) {
        final String status = text(compNode, STATUS_FIELD);
        if (!STATUS_OK.equals(status) && !STATUS_FAILED.equals(status)) {
            return null;
        }
        if (STATUS_OK.equals(status)) {
            return new CompilationResponse(status, null);
        }
        final String reason = text(compNode, "reason");
        return new CompilationResponse(status, reason != null && !reason.isBlank() ? reason : null);
    }

    private static ScoreResponse scoreOf(final String componentId, final Map<String, String> componentBySuite,
                                         final Map<String, SuiteScore> scoresById) {
        if (scoresById == null || scoresById.isEmpty()) {
            return null;
        }
        BigDecimal earned = BigDecimal.ZERO;
        BigDecimal max = BigDecimal.ZERO;
        boolean any = false;
        for (final Map.Entry<String, String> entry : componentBySuite.entrySet()) {
            if (!componentId.equals(entry.getValue())) {
                continue;
            }
            final SuiteScore score = scoresById.get(entry.getKey());
            if (score == null) {
                continue;
            }
            any = true;
            earned = earned.add(score.earned());
            max = max.add(score.max());
        }
        return any ? new ScoreResponse(earned.setScale(SCORE_SCALE, RoundingMode.HALF_UP),
                max.setScale(SCORE_SCALE, RoundingMode.HALF_UP)) : null;
    }

    private static List<String> tags(final JsonNode test) {
        final List<String> tags = new ArrayList<>();
        for (final JsonNode tag : test.path("tags")) {
            if (tag.isTextual()) {
                tags.add(tag.asText());
            }
        }
        return tags;
    }

    /**
     * @param node the node to read
     * @param field the field to read
     * @return the textual value of the field, null when it is missing or not textual
     */
    static String text(final JsonNode node, final String field) {
        final JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : null;
    }
}
