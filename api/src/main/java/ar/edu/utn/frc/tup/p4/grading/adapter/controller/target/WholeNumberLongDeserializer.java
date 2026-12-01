package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Reads a {@code Long} and rejects JSON decimals such as {@code 2.9}.
 *
 * <p>Jackson coerces a float into an integer by truncating it, so {@code 2.9} used
 * to become {@code 2} and pointed at a different resource (issue #783).
 */
final class WholeNumberLongDeserializer extends ValueDeserializer<Long> {

    @Override
    public Long deserialize(final JsonParser parser, final DeserializationContext context) {
        final JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NUMBER_INT) {
            return parser.getLongValue();
        }
        if (token == JsonToken.VALUE_STRING) {
            try {
                return Long.valueOf(parser.getString().trim());
            } catch (NumberFormatException e) {
                return (Long) context.handleWeirdStringValue(Long.class, parser.getString(),
                        "not a whole number");
            }
        }
        return (Long) context.handleUnexpectedToken(Long.class, parser);
    }
}
