package ar.edu.utn.frc.tup.p4.security;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Answers an unauthenticated request with 401 as
 * {@code application/problem+json}, instead of Spring Security's default
 * empty body (issue #108).
 */
@Component
public final class ProblemDetailAuthenticationEntryPoint implements AuthenticationEntryPoint {

    /** Detail message returned alongside {@link ErrorCode#UNAUTHENTICATED}. */
    private static final String NOT_AUTHENTICATED_DETAIL = "Authentication is required to access this resource.";

    /** Writes the problem+json body. */
    private final ProblemResponseWriter problemResponseWriter;

    /**
     * @param responseWriter writes the problem+json body
     */
    public ProblemDetailAuthenticationEntryPoint(final ProblemResponseWriter responseWriter) {
        this.problemResponseWriter = responseWriter;
    }

    @Override
    public void commence(final HttpServletRequest request, final HttpServletResponse response,
            final AuthenticationException authException) throws IOException {
        problemResponseWriter.write(response, request, HttpStatus.UNAUTHORIZED,
                ErrorCode.UNAUTHENTICATED, NOT_AUTHENTICATED_DETAIL);
    }
}
