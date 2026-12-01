package ar.edu.utn.frc.tup.p4.sqlops.adapter.controller;

import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationException;
import java.net.URI;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Safe errors, with no SQL or private material in Problem Details. Ordered first: otherwise the
 * global catch-all {@code Exception} handler wins and every operation failure becomes a 500. */
@RestControllerAdvice(assignableTypes = SqlOperationController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SqlOperationProblems {
    /** Maps safe use-case errors.
     * @param failure operation failure
     * @return bounded Problem Details
     */
    @ExceptionHandler(SqlOperationException.class)
    public ProblemDetail handle(SqlOperationException failure) {
        org.springframework.http.HttpStatus status = switch (failure.code()) {
            case NOT_FOUND -> org.springframework.http.HttpStatus.NOT_FOUND;
            case CONFLICT -> org.springframework.http.HttpStatus.CONFLICT;
            case BAD_INPUT -> org.springframework.http.HttpStatus.BAD_REQUEST;
            case CAPACITY -> org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
            case UNAVAILABLE -> org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, failure.getMessage());
        problem.setType(URI.create("urn:sandbox:sql:" + failure.code().name().toLowerCase(java.util.Locale.ROOT)));
        return problem;
    }
}
