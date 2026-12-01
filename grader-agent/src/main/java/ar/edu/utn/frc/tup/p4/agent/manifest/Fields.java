package ar.edu.utn.frc.tup.p4.agent.manifest;

import ar.edu.utn.frc.tup.p4.runner.suites.Untrusted;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** A JSON object with only known keys. */
final class Fields {

    /** Name of the document in messages. */
    private static final String DOCUMENT = "manifest";

    /** The object. */
    private final JsonNode node;
    /** Dotted path of the object, empty for the document. */
    private final String prefix;

    private Fields(JsonNode object, String path) {
        this.node = object;
        this.prefix = path;
    }

    /**
     * Opens the document.
     *
     * @param node  the parsed document
     * @param known the keys it may have
     * @return the fields of the document
     * @throws ManifestException if it is not an object or has another key
     */
    static Fields root(JsonNode node, Set<String> known) throws ManifestException {
        return open(node, "", known);
    }

    private static Fields open(JsonNode node, String prefix, Set<String> known) throws ManifestException {
        String label = prefix.isEmpty() ? DOCUMENT : prefix;
        if (node == null || !node.isObject()) {
            throw new ManifestException(label + " must be an object");
        }
        for (String key : node.propertyNames()) {
            if (!known.contains(key)) {
                throw new ManifestException(label + " has an unknown key " + Untrusted.quote(key));
            }
        }
        return new Fields(node, prefix);
    }

    /**
     * Full name of a key, for messages.
     *
     * @param key the key of this object
     * @return its dotted path
     */
    String name(String key) {
        return prefix.isEmpty() ? key : prefix + "." + key;
    }

    JsonNode value(String key) {
        return node.get(key);
    }

    /**
     * Reads a nested object.
     *
     * @param key   the key holding it
     * @param known the keys it may have
     * @return its fields
     * @throws ManifestException if missing, not an object or with another key
     */
    Fields object(String key, Set<String> known) throws ManifestException {
        return open(node.get(key), name(key), known);
    }

    /**
     * Reads an array of objects.
     *
     * @param key   the key holding it
     * @param known the keys each element may have
     * @return the fields of each element, in order
     * @throws ManifestException if missing, not an array or an element is invalid
     */
    List<Fields> objects(String key, Set<String> known) throws ManifestException {
        JsonNode array = node.get(key);
        if (array == null || !array.isArray()) {
            throw new ManifestException(name(key) + " must be an array");
        }
        List<Fields> elements = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            elements.add(open(array.get(i), name(key) + "[" + i + "]", known));
        }
        return elements;
    }

    /**
     * Reads a required string.
     *
     * @param key the key holding it
     * @return the string
     * @throws ManifestException if missing or not a string
     */
    String text(String key) throws ManifestException {
        JsonNode value = node.get(key);
        if (value == null || !value.isString()) {
            throw new ManifestException(name(key) + " is required and must be a string");
        }
        return value.asString();
    }

    /**
     * Reads a required whole number.
     *
     * @param key the key holding it
     * @return the number
     * @throws ManifestException if missing, fractional or beyond a long
     */
    long whole(String key) throws ManifestException {
        JsonNode value = node.get(key);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new ManifestException(name(key) + " is required and must be a whole number");
        }
        return value.asLong();
    }

    /**
     * Reads an optional string.
     *
     * @param key the key holding it
     * @return the string, empty when absent
     * @throws ManifestException if present and not a string
     */
    Optional<String> textOptional(String key) throws ManifestException {
        JsonNode value = node.get(key);
        if (value == null) {
            return Optional.empty();
        }
        if (!value.isString()) {
            throw new ManifestException(name(key) + " must be a string");
        }
        return Optional.of(value.asString());
    }

    /**
     * Reads an optional whole number.
     *
     * @param key the key holding it
     * @return the number, empty when absent
     * @throws ManifestException if fractional or beyond a long
     */
    OptionalLong wholeOptional(String key) throws ManifestException {
        JsonNode value = node.get(key);
        if (value == null) {
            return OptionalLong.empty();
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw new ManifestException(name(key) + " must be a whole number");
        }
        return OptionalLong.of(value.asLong());
    }

    /**
     * Reads a required number, whole or decimal.
     *
     * @param key the key holding it
     * @return the number
     * @throws ManifestException if missing or not a number
     */
    double number(String key) throws ManifestException {
        JsonNode value = node.get(key);
        if (value == null || !value.isNumber()) {
            throw new ManifestException(name(key) + " is required and must be a number");
        }
        return value.asDouble();
    }

    /**
     * Reads an array of strings.
     *
     * @param key      the key holding it
     * @param required whether a missing key is an error
     * @return the strings, empty when optional and missing
     * @throws ManifestException if not an array of strings, or missing and required
     */
    List<String> texts(String key, boolean required) throws ManifestException {
        JsonNode array = node.get(key);
        if (array == null && !required) {
            return List.of();
        }
        if (array == null || !array.isArray()) {
            throw new ManifestException(name(key) + " is required and must be an array of strings");
        }
        List<String> values = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            if (!array.get(i).isString()) {
                throw new ManifestException(name(key) + "[" + i + "] must be a string");
            }
            values.add(array.get(i).asString());
        }
        return values;
    }
}
