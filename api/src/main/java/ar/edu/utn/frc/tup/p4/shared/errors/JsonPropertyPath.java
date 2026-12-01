package ar.edu.utn.frc.tup.p4.shared.errors;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Rewrites a Java property path ({@code profileId}, {@code source.repo})
 * with the names Jackson reads ({@code profile_id}): the client never saw
 * the Java names, only the JSON it sent.
 */
final class JsonPropertyPath {

    private JsonPropertyPath() {
    }

    /**
     * @param root the type the path starts at, such as the request body
     * @param javaPath the path as Bean Validation reports it
     * @return the same path with each segment's JSON name; a segment that
     *         cannot be resolved, and the ones after it, keep their name
     */
    static String of(final Class<?> root, final String javaPath) {
        final String[] segments = javaPath.split("\\.");
        final List<String> names = new ArrayList<>(segments.length);
        Class<?> type = root;
        int resolved = 0;
        while (resolved < segments.length) {
            final String segment = segments[resolved];
            final int index = segment.indexOf('[');
            final String property = index < 0 ? segment : segment.substring(0, index);
            final Field field = findField(type, property);
            if (field == null) {
                break;
            }
            names.add(jsonName(field) + segment.substring(property.length()));
            type = field.getType();
            resolved++;
        }
        for (int rest = resolved; rest < segments.length; rest++) {
            names.add(segments[rest]);
        }
        return String.join(".", names);
    }

    private static String jsonName(final Field field) {
        final JsonProperty annotation = field.getAnnotation(JsonProperty.class);
        return annotation == null || annotation.value().isEmpty() ? field.getName() : annotation.value();
    }

    private static Field findField(final Class<?> type, final String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (final Field field : current.getDeclaredFields()) {
                if (field.getName().equals(name)) {
                    return field;
                }
            }
        }
        return null;
    }
}
