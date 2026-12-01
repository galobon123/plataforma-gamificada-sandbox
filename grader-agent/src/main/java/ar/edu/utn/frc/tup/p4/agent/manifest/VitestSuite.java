package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One suite of a {@link RunnerKind#VITEST} job: the test files it groups and, optionally, the tests it keeps. The
 * manifest carries them under {@code classes} (the files) and {@code methods} (the {@code describe > it} names), the
 * same keys of a Java suite, so the server builds both shapes alike.
 *
 * @param id      suite id from {@code grading.yml}
 * @param files   test files, relative to the tests path
 * @param names   {@code describe > it} names to keep; empty keeps every test of the files
 * @param timeout time for the suite
 */
public record VitestSuite(String id, List<String> files, List<String> names, Duration timeout) {

    /** Suite id rule of the runner contract. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    /** A test file: relative path segments without control characters and a Vitest test extension. */
    private static final Pattern FILE = Pattern.compile("[^\\p{Cntrl}\\\\]+\\.(?:test|spec)\\.(?:js|mjs|cjs|ts|mts|cts)");
    /** Longest file or test name, in characters. */
    private static final int MAX_NAME = 256;
    /** Most files or names in one suite. */
    private static final int MAX_ITEMS = 100;
    /** Largest suite timeout, in seconds. */
    private static final long MAX_TIMEOUT_SECONDS = 3600;

    /** Validates the suite and keeps immutable copies of the lists. */
    public VitestSuite {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(files, "files");
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(timeout, "timeout");
        if (!ID.matcher(id).matches() || id.endsWith(".")) {
            throw new IllegalArgumentException("id must match " + ID.pattern() + " and not end in '.'");
        }
        files = checked(files, "classes", true);
        names = checked(names, "methods", false);
        if (!names.isEmpty() && files.size() != 1) {
            throw new IllegalArgumentException("methods need exactly one class");
        }
        if (timeout.isNegative() || timeout.isZero() || timeout.toSeconds() > MAX_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("timeout_seconds must be within 1.." + MAX_TIMEOUT_SECONDS);
        }
    }

    private static List<String> checked(List<String> values, String key, boolean required) {
        if (required && values.isEmpty()) {
            throw new IllegalArgumentException(key + " must not be empty");
        }
        if (values.size() > MAX_ITEMS) {
            throw new IllegalArgumentException(key + " must hold at most " + MAX_ITEMS + " entries");
        }
        for (String value : values) {
            if (value.isBlank() || value.length() > MAX_NAME || value.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException(key + " has an empty, long or control-character entry");
            }
            if (required && !isTestFile(value)) {
                throw new IllegalArgumentException(key + " entries must be relative Vitest test files");
            }
        }
        return List.copyOf(values);
    }

    // A relative path: no leading slash and no empty, dot or parent segment.
    private static boolean isTestFile(String value) {
        if (!FILE.matcher(value).matches() || value.startsWith("/")) {
            return false;
        }
        for (String segment : value.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }
}
