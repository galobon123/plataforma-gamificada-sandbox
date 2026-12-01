package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.regex.Pattern;

/**
 * The composition component id format, shared with Practical's {@code CompositionValidator}: what
 * {@code suite_to_component} of {@code grading.yml} and a composition plan accept as a component id.
 */
public final class ComponentIdFormat {

    /** The format, as written in error messages. */
    public static final String FORMAT = "[a-z][a-z0-9-]{1,30}[a-z0-9]";

    /** Compiled once. */
    private static final Pattern PATTERN = Pattern.compile(FORMAT);

    private ComponentIdFormat() {
        // Utility class
    }

    /**
     * @param id a candidate component id, possibly null
     * @return whether it is a well-formed component id
     */
    public static boolean matches(final String id) {
        return id != null && PATTERN.matcher(id).matches();
    }
}
