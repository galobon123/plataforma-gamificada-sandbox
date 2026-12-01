package ar.edu.utn.frc.tup.p4.security;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Answers an authenticated but unauthorized request with 403 as
 * {@code application/problem+json}, instead of Spring Security's default
 * empty body (issue #108).
 */
@Component
public final class ProblemDetailAccessDeniedHandler implements AccessDeniedHandler {

    /** Detail message returned alongside {@link ErrorCode#FORBIDDEN}. */
    private static final String ACCESS_DENIED_DETAIL = "The authenticated principal is not allowed to perform this action.";

    /** Writes the problem+json body. */
    private final ProblemResponseWriter problemResponseWriter;

    /**
     * @param responseWriter writes the problem+json body
     */
    public ProblemDetailAccessDeniedHandler(final ProblemResponseWriter responseWriter) {
        this.problemResponseWriter = responseWriter;
    }

    @Override
    public void handle(final HttpServletRequest request, final HttpServletResponse response,
            final AccessDeniedException accessDeniedException) throws IOException {
        problemResponseWriter.write(response, request, HttpStatus.FORBIDDEN,
                ErrorCode.FORBIDDEN, ACCESS_DENIED_DETAIL);
    }
}
