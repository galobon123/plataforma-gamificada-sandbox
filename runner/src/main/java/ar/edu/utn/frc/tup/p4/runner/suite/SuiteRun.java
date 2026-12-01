package ar.edu.utn.frc.tup.p4.runner.suite;

import java.util.List;
import java.util.Objects;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;

/**
 * The outcome of a single suite run, including its overall status and individual invocations.
 *
 * @param result      the suite execution result, containing status and discovered tests
 * @param invocations the list of test invocations that were executed and logged
 */
@SuppressWarnings("PMD.CommentSize")
public record SuiteRun(SuiteResult result, List<Invocation> invocations) {

    /**
     * Validates and keeps an immutable copy of the invocations.
     */
    public SuiteRun {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(invocations, "invocations");
        invocations = List.copyOf(invocations);
    }
}
