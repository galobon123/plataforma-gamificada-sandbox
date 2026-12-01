package ar.edu.utn.frc.tup.p4.runner.result;

import java.util.List;
import java.util.Objects;

/**
 * One invocation of a test method. A parameterized, repeated or dynamic ({@code @TestFactory}) method yields
 * several invocations, all reported under the declaring method; the agent groups them afterwards. It carries no
 * message nor stack trace: those can reveal a hidden test and travel only in the raw reports.
 *
 * @param suite  identifier of the suite that ran it
 * @param test   the test method
 * @param tags   JUnit tags of the method, possibly empty
 * @param status outcome of this invocation
 */
@SuppressWarnings("PMD.CommentSize")
public record Invocation(String suite, TestId test, List<String> tags, InvocationStatus status) {

    /**
     * Validates the invocation and keeps its own immutable copy of the tags.
     */
    public Invocation {
        Objects.requireNonNull(suite, "suite");
        if (suite.isBlank()) {
            throw new IllegalArgumentException("suite must not be blank");
        }
        Objects.requireNonNull(test, "test");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(tags, "tags");
        tags = List.copyOf(tags);
    }
}
