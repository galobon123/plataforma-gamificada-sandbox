package ar.edu.utn.frc.tup.p4.shared.validation;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DraftConfigSizeValidatorTest {

    @Test
    @DisplayName("null or empty config passes without error")
    void nullOrEmptyPasses() {
        assertThatCode(() -> DraftConfigSizeValidator.validate(null)).doesNotThrowAnyException();
        assertThatCode(() -> DraftConfigSizeValidator.validate("")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("config of exactly 256 KiB (262144 bytes) passes")
    void exactBoundaryPasses() {
        final String exact = "x".repeat(DraftConfigSizeValidator.MAX_BYTES);
        assertThat(exact.getBytes(StandardCharsets.UTF_8)).hasSize(DraftConfigSizeValidator.MAX_BYTES);
        assertThatCode(() -> DraftConfigSizeValidator.validate(exact)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("config of 256 KiB + 1 byte (262145 bytes) throws ApiException")
    void oneByteOverBoundaryThrows() {
        final String over = "x".repeat(DraftConfigSizeValidator.MAX_BYTES + 1);
        assertThat(over.getBytes(StandardCharsets.UTF_8)).hasSize(DraftConfigSizeValidator.MAX_BYTES + 1);

        assertThatThrownBy(() -> DraftConfigSizeValidator.validate(over))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(ex.getParams()).containsEntry("field", "grading_config")
                            .containsEntry("max_bytes", 262144);
                    assertThat(ex.getFieldErrors()).hasSize(1);
                    assertThat(ex.getFieldErrors().get(0).field()).isEqualTo("grading_config");
                    assertThat(ex.getFieldErrors().get(0).code()).isEqualTo(FieldErrorCode.VALIDATION_TOO_LONG);
                });
    }

    @Test
    @DisplayName("multibyte config under 262144 characters but over 262144 bytes throws ApiException")
    void multibyteOverByteCapThrows() {
        // 3-byte character '€' repeated 100,000 times: 100,000 chars, 300,000 bytes.
        final String multibyte = "€".repeat(100_000);
        assertThat(multibyte.length()).isLessThan(DraftConfigSizeValidator.MAX_BYTES);
        assertThat(multibyte.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(DraftConfigSizeValidator.MAX_BYTES);

        assertThatThrownBy(() -> DraftConfigSizeValidator.validate(multibyte))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(ex.getParams()).containsEntry("field", "grading_config")
                            .containsEntry("max_bytes", 262144);
                });
    }
}
