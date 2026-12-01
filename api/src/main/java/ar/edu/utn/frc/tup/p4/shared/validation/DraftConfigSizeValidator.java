package ar.edu.utn.frc.tup.p4.shared.validation;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldViolation;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Validates the draft grading.yml size limit across validate and dry-run endpoints (#407).
 */
public final class DraftConfigSizeValidator {

    /** Maximum allowed grading config size in bytes (256 KiB). */
    public static final int MAX_BYTES = 256 * 1024;

    /** Field name in problem responses and parameters. */
    public static final String FIELD = "grading_config";

    private DraftConfigSizeValidator() {
    }

    /**
     * Checks if the draft exceeds the maximum size in UTF-8 bytes and throws
     * the unified 400 VALIDATION_ERROR ApiException if it does.
     *
     * @param config the draft configuration content
     * @throws ApiException if the draft exceeds 256 KiB
     */
    public static void validate(final String config) {
        if (config == null) {
            return;
        }
        final byte[] bytes = config.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            final Map<String, Object> params = Map.of("field", FIELD, "max_bytes", MAX_BYTES);
            final List<FieldViolation> violations = List.of(
                    new FieldViolation(FIELD, FieldErrorCode.VALIDATION_TOO_LONG,
                            Map.of("max", MAX_BYTES, "max_bytes", MAX_BYTES)));
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    FIELD + " takes " + bytes.length + " bytes in UTF-8 and the maximum is " + MAX_BYTES,
                    params, violations);
        }
    }
}
