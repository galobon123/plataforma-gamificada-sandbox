package ar.edu.utn.frc.tup.p4.shared.errors;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Writes an {@code application/problem+json} body straight onto an
 * {@link HttpServletResponse}, for the callers that never reach
 * {@link GlobalExceptionHandler}: Spring Security's entry point and
 * access-denied handler run inside the filter chain, before the
 * {@code DispatcherServlet} exists to dispatch to a
 * {@code @RestControllerAdvice} (issue #108).
 */
@Component
public final class ProblemResponseWriter {

    /** Serializes the flattened problem+json body. */
    private final ObjectMapper objectMapper;

    /** Builds the body, the same as every other error of the API. */
    private final ProblemFactory problems;

    /**
     * @param jacksonObjectMapper the application's configured Jackson mapper
     * @param problemFactory builds the problem body
     */
    public ProblemResponseWriter(final ObjectMapper jacksonObjectMapper, final ProblemFactory problemFactory) {
        this.objectMapper = jacksonObjectMapper;
        this.problems = problemFactory;
    }

    /**
     * @param response the response to write to
     * @param request the request that triggered the error
     * @param status the HTTP status to set
     * @param code the stable error code
     * @param detail the human-readable detail message
     * @throws IOException if writing the response body fails
     */
    public void write(final HttpServletResponse response, final HttpServletRequest request,
            final HttpStatus status, final ErrorCode code, final String detail) throws IOException {
        write(response, problems.of(status, code, detail, request));
    }

    /**
     * @param response the response to write to
     * @param problem the problem to send, with its status and headers
     * @throws IOException if writing the response body fails
     */
    public void write(final HttpServletResponse response, final ProblemFactory.Builder problem)
            throws IOException {
        response.setStatus(problem.status().value());
        problem.responseHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), flatten(problem.body()));
    }

    // Mismo shape flattened que ProblemDetail vía HttpMessageConverter
    // (ProblemDetailJacksonMixin): se arma a mano porque este ObjectMapper,
    // fuera del converter de MVC, no lo aplica.
    private static Map<String, Object> flatten(final ProblemDetail problem) {
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", problem.getType().toString());
        body.put("title", problem.getTitle());
        body.put("status", problem.getStatus());
        body.put("detail", problem.getDetail());
        body.put("instance", problem.getInstance().toString());
        if (problem.getProperties() != null) {
            body.putAll(problem.getProperties());
        }
        return body;
    }
}
