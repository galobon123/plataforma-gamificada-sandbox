package ar.edu.utn.frc.tup.p4.shared.errors;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.validation.DirectFieldBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.validation.method.MethodValidationResult;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the client reads in {@code errors[]}: one entry per field, named as it wrote it, with the
 * right code and bounds, and never the rejected value.
 */
class FieldViolationsTest {

    private static LocalValidatorFactoryBean validator;

    @BeforeAll
    static void startValidator() {
        validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
    }

    @Test
    @DisplayName("A blank field is 'required' even though it also breaks its pattern")
    void requiredWinsOverTheOtherConstraintsOfTheSameField() {
        final Body body = new Body();
        body.displayName = "";

        assertThat(violationsOf(body)).contains(
                new FieldViolation("display_name", FieldErrorCode.VALIDATION_REQUIRED, Map.of()));
    }

    @Test
    @DisplayName("Too long carries only the max, never the value; exactly at the max is valid")
    void tooLongCarriesOnlyTheMax() {
        final Body body = new Body();
        body.displayName = "abcdef";

        assertThat(violationsOf(body)).contains(
                new FieldViolation("display_name", FieldErrorCode.VALIDATION_TOO_LONG, Map.of("max", 5)));

        body.displayName = "abcde";
        assertThat(violationsOf(body)).extracting(FieldViolation::field).doesNotContain("display_name");
    }

    @Test
    @DisplayName("Too short on a bounded collection reports min and max; unbounded reports only the min")
    void tooShortReportsTheBoundsThatExist() {
        final Body body = new Body();
        body.tags = List.of("one");
        body.inner = new Inner();
        body.inner.code = "ab";

        final List<FieldViolation> found = violationsOf(body);

        assertThat(found).contains(
                new FieldViolation("tags", FieldErrorCode.VALIDATION_TOO_SHORT, Map.of("min", 2, "max", 4)),
                new FieldViolation("inner.code", FieldErrorCode.VALIDATION_TOO_SHORT, Map.of("min", 3)));
    }

    @Test
    @DisplayName("A collection over its max is too long, not too short")
    void collectionOverItsMaxIsTooLong() {
        final Body body = new Body();
        body.tags = List.of("a", "b", "c", "d", "e");

        assertThat(violationsOf(body)).contains(
                new FieldViolation("tags", FieldErrorCode.VALIDATION_TOO_LONG, Map.of("max", 4)));
    }

    @Test
    @DisplayName("An indexed collection keeps its index and takes the JSON name of the collection")
    void indexedCollectionKeepsItsIndexAndJsonName() {
        final Body body = new Body();
        body.items = List.of(new Item("ok"), new Item(null));

        assertThat(violationsOf(body)).contains(
                new FieldViolation("line_items[1].itemId", FieldErrorCode.VALIDATION_REQUIRED, Map.of()));
    }

    @Test
    @DisplayName("Format and value constraints map to their own codes")
    void formatAndValueConstraintsMapToTheirCodes() {
        final Body body = new Body();
        body.mail = "not-an-email";
        body.count = 0;

        assertThat(violationsOf(body)).contains(
                new FieldViolation("mail", FieldErrorCode.VALIDATION_INVALID_FORMAT, Map.of()),
                new FieldViolation("count", FieldErrorCode.VALIDATION_INVALID_VALUE, Map.of()));
    }

    @Test
    @DisplayName("The entries come sorted by field, one per field")
    void entriesAreSortedByFieldAndUnique() {
        final Body body = new Body();
        body.displayName = "";
        body.mail = "x";
        body.count = 0;

        final List<String> fields = violationsOf(body).stream().map(FieldViolation::field).toList();

        assertThat(fields).isSorted().doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("A field error that is not Bean Validation keeps an unknown tail as written, after the known JSON names")
    void unknownPathAndNonConstraintErrorFallBackToInvalidValue() throws NoSuchMethodException {
        final DirectFieldBindingResult result = new DirectFieldBindingResult(new Body(), "body");
        result.addError(new FieldError("body", "items[0].ghost", "x"));

        final List<FieldViolation> found = FieldViolations.of(
                new MethodArgumentNotValidException(bodyParameter(), result));

        assertThat(found).containsExactly(
                new FieldViolation("line_items[0].ghost", FieldErrorCode.VALIDATION_INVALID_VALUE, Map.of()));
    }

    @Test
    @DisplayName("A rejected header, query parameter or path variable is named as the client sends it")
    void parameterViolationsUseTheWireName() throws NoSuchMethodException {
        final Method handler = FieldViolationsTest.class.getDeclaredMethod("handler", String.class, String.class,
                String.class);
        final MethodParameter[] parameters = new HandlerMethod(this, handler).getMethodParameters();
        final List<ParameterValidationResult> results = new java.util.ArrayList<>();
        for (final MethodParameter parameter : parameters) {
            results.add(new ParameterValidationResult(parameter, "x",
                    List.of(new DefaultMessageSourceResolvable("Size")), null, null, null,
                    (error, type) -> {
                        throw new IllegalArgumentException("not Bean Validation");
                    }));
        }

        final List<FieldViolation> found = FieldViolations.of(new HandlerMethodValidationException(
                MethodValidationResult.create(this, handler, results)));

        assertThat(found).extracting(FieldViolation::field).containsExactly("X-Trace", "id", "page");
        assertThat(found).extracting(FieldViolation::code)
                .containsOnly(FieldErrorCode.VALIDATION_INVALID_VALUE);
    }

    private List<FieldViolation> violationsOf(final Body body) {
        final DirectFieldBindingResult result = new DirectFieldBindingResult(body, "body");
        validator.validate(body, result);
        try {
            return FieldViolations.of(new MethodArgumentNotValidException(bodyParameter(), result));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private MethodParameter bodyParameter() throws NoSuchMethodException {
        return new MethodParameter(FieldViolationsTest.class.getDeclaredMethod("bodyHandler", Body.class), 0);
    }

    @SuppressWarnings("unused")
    void bodyHandler(final Body body) {
    }

    @SuppressWarnings("unused")
    void handler(@RequestHeader("X-Trace") final String trace, @PathVariable("id") final String id,
                 @RequestParam(name = "page") final String page) {
    }

    static class Body {
        @JsonProperty("display_name")
        @NotBlank
        @Size(max = 5)
        @Pattern(regexp = "[a-z]+")
        String displayName = "ok";

        @Size(min = 2, max = 4)
        List<String> tags = List.of("a", "b");

        @JsonProperty("line_items")
        @Valid
        List<Item> items = List.of();

        @Valid
        Inner inner = new Inner();

        @Email
        String mail;

        @Min(1)
        Integer count = 1;
    }

    static class Item {
        @NotNull
        String itemId;

        Item(final String itemId) {
            this.itemId = itemId;
        }
    }

    static class Inner {
        @Size(min = 3)
        String code = "abc";
    }
}
