package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotReadyException;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultJobMismatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotServableException;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Error mapping of the agent routes: status, stable code, problem+json and no
 * leak of run ids or internal messages.
 */
class GradingAgentExceptionHandlerTest {

    private static final String PATH = "/api/sandbox/public/grading-jobs/7/manifest";

    private final GradingAgentExceptionHandler handler = new GradingAgentExceptionHandler(TestProblems.factory());

    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", PATH);

    @Test
    @DisplayName("Job inexistente responde 404 SANDBOX_GRADING_JOB_NOT_FOUND")
    void notFound() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleNotFound(new GradingJobNotFoundException(7L), request);

        assertProblem(response, HttpStatus.NOT_FOUND, "SANDBOX_GRADING_JOB_NOT_FOUND");
    }

    @Test
    @DisplayName("El jobId sale del path de la ruta y viaja en params")
    void jobIdComesFromThePath() {
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "7"));

        final ResponseEntity<ProblemDetail> response =
                handler.handleStaleClaim(new StaleClaimException("Grading job 7 is not running for run RUN-B"), request);

        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of("jobId", 7L));
        assertThat(response.getBody().getDetail()).doesNotContain("RUN-B");
    }

    @Test
    @DisplayName("Sin la variable del path, params queda vacio en vez de inventar un id")
    void noJobIdWithoutThePathVariable() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleNotReady(new JobNotReadyException(7L), request);

        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of());
    }

    @Test
    @DisplayName("Job ya reclamado responde 409 SANDBOX_JOB_ALREADY_CLAIMED sin run id")
    void alreadyClaimed() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleAlreadyClaimed(new JobAlreadyClaimedException(7L), request);

        assertProblem(response, HttpStatus.CONFLICT, "SANDBOX_JOB_ALREADY_CLAIMED");
    }

    @Test
    @DisplayName("Job pendiente responde 409 JOB_NOT_READY (reintentable) sin run id")
    void notReady() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleNotReady(new JobNotReadyException(7L), request);

        assertProblem(response, HttpStatus.CONFLICT, "JOB_NOT_READY");
        assertThat(response.getBody().getTitle()).isEqualTo("JOB_NOT_READY");
        assertThat(response.getBody().getDetail()).isEqualTo("The grading job is not ready yet; retry later.");
    }

    @Test
    @DisplayName("Job terminal responde 409 SANDBOX_JOB_NOT_SERVABLE (final) sin run id")
    void notServable() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleNotServable(new JobNotServableException(7L), request);

        assertProblem(response, HttpStatus.CONFLICT, "SANDBOX_JOB_NOT_SERVABLE");
        assertThat(response.getBody().getTitle()).isEqualTo("SANDBOX_JOB_NOT_SERVABLE");
        assertThat(response.getBody().getDetail())
                .isEqualTo("The grading job is not in a state that can be served.");
    }

    @Test
    @DisplayName("Reclamo vencido responde 409 SANDBOX_STALE_CLAIM sin filtrar el run id")
    void staleClaim() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleStaleClaim(new StaleClaimException("not running for run RUN-SECRET"), request);

        assertProblem(response, HttpStatus.CONFLICT, "SANDBOX_STALE_CLAIM");
        assertThat(response.getBody().getDetail()).doesNotContain("RUN-SECRET");
    }

    @Test
    @DisplayName("Manifiesto no disponible responde 500 con detalle fijo, sin el mensaje interno")
    void manifestUnavailable() {
        final ResponseEntity<ProblemDetail> response = handler.handleManifestUnavailable(
                new ManifestUnavailableException("grading_config of job 7 is null"), request);

        assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "SANDBOX_MANIFEST_UNAVAILABLE");
        assertThat(response.getBody().getDetail()).isEqualTo("The grading job cannot be graded.");
    }

    @Test
    @DisplayName("Configuracion guardada ilegible responde 500 SANDBOX_STORED_CONFIG_UNREADABLE con detalle fijo")
    void storedConfigUnreadable() {
        final ResponseEntity<ProblemDetail> response = handler.handleGradingParse(
                new GradingParseException("SECRET: yaml is malformed"), request);

        assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "SANDBOX_STORED_CONFIG_UNREADABLE");
        assertThat(response.getBody().getDetail()).isEqualTo("The grading job configuration cannot be read.");
        assertThat(response.getBody().getDetail()).doesNotContain("SECRET");
    }

    @Test
    @DisplayName("Configuracion guardada invalida responde 500 SANDBOX_STORED_CONFIG_UNREADABLE")
    void invalidGradingConfigSubclass() {
        final ResponseEntity<ProblemDetail> response = handler.handleGradingParse(
                new InvalidGradingConfigurationException("schemaVersion", "SECRET: unsupported version"), request);

        assertProblem(response, HttpStatus.INTERNAL_SERVER_ERROR, "SANDBOX_STORED_CONFIG_UNREADABLE");
        assertThat(response.getBody().getDetail()).isEqualTo("The grading job configuration cannot be read.");
    }

    @Test
    @DisplayName("Los rechazos de /result viajan con el jobId del path en params")
    void resultRejectionsCarryTheJobId() {
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "7"));

        assertThat(handler.handleResultLengthRequired(new ResultLengthRequiredException(), request)
                .getBody().getProperties()).containsEntry("params", Map.of("jobId", 7L));
        assertThat(handler.handleResultTooLarge(new ResultTooLargeException(1024), request)
                .getBody().getProperties()).containsEntry("params", Map.of("jobId", 7L, "max", 1024));
        assertThat(handler.handleResultBodyIncomplete(
                new ResultBodyIncompleteException(new java.io.IOException("x")), request)
                .getBody().getProperties()).containsEntry("params", Map.of("jobId", 7L));
        assertThat(handler.handleResultInvalid(new InvalidAgentResultException("x"), request)
                .getBody().getProperties()).containsEntry("params", Map.of("jobId", 7L));
    }

    @Test
    @DisplayName("Sin Content-Length responde 400 SANDBOX_RESULT_LENGTH_REQUIRED")
    void resultLengthRequired() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleResultLengthRequired(new ResultLengthRequiredException(), request);

        assertProblem(response, HttpStatus.BAD_REQUEST, "SANDBOX_RESULT_LENGTH_REQUIRED");
        assertThat(response.getBody().getTitle()).isEqualTo("SANDBOX_RESULT_LENGTH_REQUIRED");
    }

    @Test
    @DisplayName("Resultado sobre el maximo responde 413 SANDBOX_RESULT_TOO_LARGE")
    void resultTooLarge() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleResultTooLarge(new ResultTooLargeException(1024), request);

        assertProblem(response, HttpStatus.PAYLOAD_TOO_LARGE, "SANDBOX_RESULT_TOO_LARGE");
        assertThat(response.getBody().getTitle()).isEqualTo("SANDBOX_RESULT_TOO_LARGE");
        assertThat(response.getBody().getProperties()).containsEntry("params", Map.of("max", 1024));
    }

    @Test
    @DisplayName("Body incompleto responde 400 SANDBOX_RESULT_BODY_INCOMPLETE sin el mensaje de la causa")
    void resultBodyIncomplete() {
        final ResponseEntity<ProblemDetail> response = handler.handleResultBodyIncomplete(
                new ResultBodyIncompleteException(new java.io.IOException("SECRET-CAUSE")), request);

        assertProblem(response, HttpStatus.BAD_REQUEST, "SANDBOX_RESULT_BODY_INCOMPLETE");
        assertThat(response.getBody().getTitle()).isEqualTo("SANDBOX_RESULT_BODY_INCOMPLETE");
        assertThat(response.getBody().getDetail()).doesNotContain("SECRET-CAUSE");
    }

    @Test
    @DisplayName("Resultado invalido responde 400 SANDBOX_RESULT_INVALID sin el contenido del body")
    void resultInvalid() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleResultInvalid(new InvalidAgentResultException("SECRET-BODY"), request);

        assertProblem(response, HttpStatus.BAD_REQUEST, "SANDBOX_RESULT_INVALID");
        assertThat(response.getBody().getTitle()).isEqualTo("SANDBOX_RESULT_INVALID");
        assertThat(response.getBody().getDetail()).doesNotContain("SECRET-BODY");
    }

    @Test
    @DisplayName("job_id distinto responde 400 SANDBOX_RESULT_JOB_MISMATCH sin el job_id recibido")
    void resultJobMismatch() {
        final ResponseEntity<ProblemDetail> response =
                handler.handleResultJobMismatch(new ResultJobMismatchException("SECRET-99"), request);

        assertProblem(response, HttpStatus.BAD_REQUEST, "SANDBOX_RESULT_JOB_MISMATCH");
        assertThat(response.getBody().getTitle()).isEqualTo("SANDBOX_RESULT_JOB_MISMATCH");
        assertThat(response.getBody().getDetail()).doesNotContain("SECRET-99");
    }

    @Test
    @DisplayName("El advice se limita al controller del agente y corre antes que el catch-all")
    void adviceIsScopedAndOrdered() {
        final RestControllerAdvice advice = GradingAgentExceptionHandler.class.getAnnotation(RestControllerAdvice.class);
        final Order order = GradingAgentExceptionHandler.class.getAnnotation(Order.class);

        assertThat(advice.assignableTypes()).containsExactly(GradingAgentController.class);
        assertThat(order.value()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 1);
    }

    private void assertProblem(final ResponseEntity<ProblemDetail> response, final HttpStatus status,
                               final String code) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        final ProblemDetail body = response.getBody();
        assertThat(body.getProperties()).containsEntry("code", code);
        assertThat(body.getInstance()).hasToString(PATH);
        assertThat(body.getType()).hasToString("https://tpi.utn.frc/errors/" + code.toLowerCase().replace('_', '-'));
        assertThat(body.getDetail()).doesNotContain("RUN-");
    }
}
