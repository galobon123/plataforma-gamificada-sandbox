package ar.edu.utn.frc.tup.p4.shared.errors;

import jakarta.validation.ConstraintViolation;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Turns Bean Validation failures into the {@code errors[]} of a validation
 * problem (issue #287, rule 7), one entry per invalid field, named as the
 * client wrote it. Before it, every field error was dropped.
 */
final class FieldViolations {

    /** Largest value a {@code @Size} bound can take, meaning "no bound". */
    private static final int UNBOUNDED = Integer.MAX_VALUE;

    private FieldViolations() {
    }

    /**
     * @param ex a {@code @Valid @RequestBody} that failed
     * @return one entry per invalid field, sorted by field
     */
    static List<FieldViolation> of(final MethodArgumentNotValidException ex) {
        final List<FieldViolation> found = new ArrayList<>();
        addFieldErrors(found, ex.getBindingResult().getFieldErrors(), ex.getParameter().getParameterType());
        return onePerField(found);
    }

    /**
     * Method validation also covers the {@code @Valid} body once any parameter
     * has a constraint (the {@code Idempotency-Key} {@code @Size}), so this
     * exception can carry body fields and parameters at once.
     *
     * @param ex the failed method validation of a handler
     * @return one entry per invalid field or parameter, sorted by field
     */
    static List<FieldViolation> of(final HandlerMethodValidationException ex) {
        final List<FieldViolation> found = new ArrayList<>();
        for (final ParameterValidationResult result : ex.getParameterValidationResults()) {
            if (result instanceof ParameterErrors errors) {
                addFieldErrors(found, errors.getFieldErrors(), result.getMethodParameter().getParameterType());
            } else {
                final String name = parameterName(result.getMethodParameter());
                for (final MessageSourceResolvable error : result.getResolvableErrors()) {
                    found.add(violation(name, unwrap(result, error)));
                }
            }
        }
        return onePerField(found);
    }

    private static void addFieldErrors(final List<FieldViolation> found, final List<FieldError> errors,
            final Class<?> root) {
        for (final FieldError error : errors) {
            found.add(violation(JsonPropertyPath.of(root, error.getField()), unwrap(error)));
        }
    }

    private static ConstraintViolation<?> unwrap(final FieldError error) {
        try {
            return error.unwrap(ConstraintViolation.class);
        } catch (IllegalArgumentException notBeanValidation) {
            return null;
        }
    }

    private static ConstraintViolation<?> unwrap(final ParameterValidationResult result,
            final MessageSourceResolvable error) {
        try {
            return result.unwrap(error, ConstraintViolation.class);
        } catch (IllegalArgumentException notBeanValidation) {
            return null;
        }
    }

    // The order of FieldErrorCode is the priority: a blank field also fails
    // its @Pattern, and "required" is the only one worth telling.
    private static List<FieldViolation> onePerField(final List<FieldViolation> found) {
        final Map<String, FieldViolation> byField = new TreeMap<>();
        for (final FieldViolation violation : found) {
            byField.merge(violation.field(), violation, (kept, other) ->
                    other.code().ordinal() < kept.code().ordinal() ? other : kept);
        }
        return List.copyOf(byField.values());
    }

    private static FieldViolation violation(final String field, final ConstraintViolation<?> constraint) {
        if (constraint == null) {
            return new FieldViolation(field, FieldErrorCode.VALIDATION_INVALID_VALUE, Map.of());
        }
        final Annotation annotation = constraint.getConstraintDescriptor().getAnnotation();
        final Map<String, Object> attributes = constraint.getConstraintDescriptor().getAttributes();
        return switch (annotation.annotationType().getSimpleName()) {
            case "NotNull", "NotBlank", "NotEmpty" ->
                    new FieldViolation(field, FieldErrorCode.VALIDATION_REQUIRED, Map.of());
            case "Size" -> sizeViolation(field, constraint.getInvalidValue(), attributes);
            case "Pattern", "Email" ->
                    new FieldViolation(field, FieldErrorCode.VALIDATION_INVALID_FORMAT, Map.of());
            default -> new FieldViolation(field, FieldErrorCode.VALIDATION_INVALID_VALUE, Map.of());
        };
    }

    // The value is read to tell too long from too short, and never returned.
    private static FieldViolation sizeViolation(final String field, final Object value,
            final Map<String, Object> attributes) {
        final int min = (Integer) attributes.get("min");
        final int max = (Integer) attributes.get("max");
        final int size = sizeOf(value);
        if (size > max) {
            return new FieldViolation(field, FieldErrorCode.VALIDATION_TOO_LONG, Map.of("max", max));
        }
        if (size >= 0 && size < min) {
            final Map<String, Object> bounds = new LinkedHashMap<>();
            bounds.put("min", min);
            if (max != UNBOUNDED) {
                bounds.put("max", max);
            }
            return new FieldViolation(field, FieldErrorCode.VALIDATION_TOO_SHORT, bounds);
        }
        return new FieldViolation(field, FieldErrorCode.VALIDATION_INVALID_VALUE, Map.of());
    }

    private static int sizeOf(final Object value) {
        if (value instanceof CharSequence text) {
            return text.length();
        }
        if (value instanceof Collection<?> collection) {
            return collection.size();
        }
        if (value instanceof Map<?, ?> map) {
            return map.size();
        }
        if (value != null && value.getClass().isArray()) {
            return Array.getLength(value);
        }
        return -1;
    }

    private static String parameterName(final MethodParameter parameter) {
        final RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null && !header.name().isEmpty()) {
            return header.name();
        }
        final RequestParam param = parameter.getParameterAnnotation(RequestParam.class);
        if (param != null && !param.name().isEmpty()) {
            return param.name();
        }
        final PathVariable path = parameter.getParameterAnnotation(PathVariable.class);
        if (path != null && !path.name().isEmpty()) {
            return path.name();
        }
        final String name = parameter.getParameterName();
        return name != null ? name : "arg" + parameter.getParameterIndex();
    }
}
