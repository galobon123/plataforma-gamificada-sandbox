package ar.edu.utn.frc.tup.p4.runner.suites;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * One suite to run: which tests it selects and how long it may take.
 *
 * <p>A suite selects whole classes, or the listed methods of a single class. Selecting methods across several classes
 * would be ambiguous (which class does each method belong to?), so it is not accepted. Ids and names are checked here
 * because they end up in file names and in {@code results.json}.
 *
 * @param id      identifier, ASCII letters, digits, dot, underscore and dash, at most 64 characters
 * @param classes binary names of the test classes, at least one, without repeats
 * @param methods simple names of the methods to run; empty means every test of the class
 * @param timeout how long the suite may run before it is killed
 */
@SuppressWarnings("PMD.CommentSize")
public record SuiteSpec(String id, List<String> classes, List<String> methods, Duration timeout) {

    /** Most characters of an id. */
    private static final int MAX_ID_LENGTH = 64;

    /** Most characters of a class name, as in the archive policy of the hidden tests. */
    private static final int MAX_CLASS_LENGTH = 256;

    /** A safe name: it is used in file names and in the result. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /**
     * Validates the suite and keeps its own immutable copies of the lists.
     */
    public SuiteSpec {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(classes, "classes");
        Objects.requireNonNull(methods, "methods");
        Objects.requireNonNull(timeout, "timeout");
        if (id.length() > MAX_ID_LENGTH || !ID.matcher(id).matches() || id.endsWith(".")) {
            throw new IllegalArgumentException("id " + Untrusted.quote(id) + " must have 1 to " + MAX_ID_LENGTH
                    + " characters, start with a letter or digit, not end with a dot, and contain only letters, digits, '.', '_' and '-'");
        }
        classes = List.copyOf(classes);
        methods = List.copyOf(methods);
        if (classes.isEmpty()) {
            throw new IllegalArgumentException("classes must list at least one class");
        }
        requireNames(classes, SuiteSpec::validateClassName, MAX_CLASS_LENGTH, "classes");
        requireNames(methods, SuiteSpec::validateIdentifier, MAX_CLASS_LENGTH, "methods");
        if (!methods.isEmpty() && classes.size() != 1) {
            throw new IllegalArgumentException(
                    "methods can only narrow a suite that selects a single class, and this one selects " + classes.size());
        }
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(SuitesFile.MAX_TIMEOUT) > 0) {
            throw new IllegalArgumentException(
                    "timeout_seconds must be between 1 and " + SuitesFile.MAX_TIMEOUT_SECONDS + ": " + timeout.toSeconds());
        }
    }

    /** A binary class name: Java identifiers separated by single dots. */
    private static Optional<String> validateClassName(String name) {
        for (String part : name.split("\\.", -1)) {
            Optional<String> reason = validateIdentifier(part);
            if (reason.isPresent()) {
                return reason;
            }
        }
        return Optional.empty();
    }

    /**
     * A real Java identifier: what the language accepts, minus the characters it ignores (control and format characters
     * such as a zero-width space or a soft hyphen), which would let two different names look the same.
     */
    private static Optional<String> validateIdentifier(String name) {
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.codePointAt(0))) {
            return Optional.of(Untrusted.quote(name) + " is not a valid Java identifier");
        }
        if (javax.lang.model.SourceVersion.isKeyword(name)) {
            return Optional.of(Untrusted.quote(name) + " is a reserved keyword");
        }
        if (!name.codePoints().allMatch(c -> Character.isJavaIdentifierPart(c) && !Character.isIdentifierIgnorable(c))) {
            return Optional.of(Untrusted.quote(name) + " contains invalid characters");
        }
        return Optional.empty();
    }

    private static void requireNames(List<String> names, Function<String, Optional<String>> validate, int maxLength,
            String what) {
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            if (name.length() > maxLength) {
                throw new IllegalArgumentException(
                        what + " has an invalid name " + Untrusted.quote(name) + ": length exceeds " + maxLength);
            }
            Optional<String> reason = validate.apply(name);
            if (reason.isPresent()) {
                throw new IllegalArgumentException(what + " has an invalid name: " + reason.get());
            }
            if (!seen.add(name)) {
                throw new IllegalArgumentException(what + " lists " + Untrusted.quote(name) + " twice");
            }
        }
    }
}
