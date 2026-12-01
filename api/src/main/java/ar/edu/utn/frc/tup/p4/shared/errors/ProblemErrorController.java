package ar.edu.utn.frc.tup.p4.shared.errors;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Answers the container's error dispatch to {@code /error} as
 * {@code application/problem+json} (issue #287, rule 9). A
 * {@code sendError}, a firewall rejection or a read the container aborts
 * never reach a {@code @RestControllerAdvice}; without this, Boot's
 * {@code BasicErrorController} answered them with its own
 * {@code {timestamp,status,error,path}} body. Declaring an
 * {@link ErrorController} bean is what makes Boot back that one off.
 */
@RestController
public class ProblemErrorController implements ErrorController {

    /** Logs the cause of a 5xx; the body never carries it. */
    private static final Logger LOGGER = LoggerFactory.getLogger(ProblemErrorController.class);

    /** Builds the problem body. */
    private final ProblemFactory problems;

    /**
     * @param problemFactory builds the problem body
     */
    public ProblemErrorController(final ProblemFactory problemFactory) {
        this.problems = problemFactory;
    }

    /**
     * @param request the error dispatch, or a direct, authenticated GET /error
     * @return the original status, with the code that status maps to
     */
    @RequestMapping("${server.error.path:${error.path:/error}}")
    public ResponseEntity<ProblemDetail> error(final HttpServletRequest request) {
        final HttpStatus status = originalStatus(request);
        if (status.is5xxServerError()) {
            LOGGER.error("Server error dispatched to /error",
                    (Throwable) request.getAttribute(RequestDispatcher.ERROR_EXCEPTION));
        }
        // The reason phrase, never the container's message: it can quote
        // the request or an exception.
        return problems.of(status, ErrorCode.forStatus(status), status.getReasonPhrase(), originalUri(request))
                .response();
    }

    // A direct GET /error has no error attributes: there is no error to
    // report, so it is a path that does not exist.
    private static HttpStatus originalStatus(final HttpServletRequest request) {
        final Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        final HttpStatus status = code instanceof Integer value ? HttpStatus.resolve(value) : null;
        return status != null && status.isError() ? status : HttpStatus.NOT_FOUND;
    }

    private static String originalUri(final HttpServletRequest request) {
        final Object uri = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        return uri instanceof String value ? value : request.getRequestURI();
    }
}
