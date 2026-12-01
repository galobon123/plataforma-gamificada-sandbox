package ar.edu.utn.frc.tup.p4.agent.config;

import java.util.function.Function;

/** Reads variables through an injected lookup, so tests avoid System.getenv. */
public final class Environment {

    private Environment() {
    }

    /**
     * Reads a mandatory variable.
     *
     * @param lookup the environment, by variable name
     * @param name   the variable
     * @return the value, trimmed, not blank and without control characters
     * @throws AgentConfigException if unset, blank or with control characters
     */
    public static String required(Function<String, String> lookup, String name) throws AgentConfigException {
        String value = lookup.apply(name);
        if (value == null || value.isBlank()) {
            throw new AgentConfigException(name + " is not set or is blank");
        }
        String stripped = value.strip();
        // A line break inside a value would otherwise end up in an HTTP header or a URL.
        if (stripped.chars().anyMatch(Character::isISOControl)) {
            throw new AgentConfigException(name + " has control characters");
        }
        return stripped;
    }
}
