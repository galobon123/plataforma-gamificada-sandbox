package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The optional publication identity of an execution request uses Practical's wire names ({@code publication_id},
 * {@code publication_revision}) and Practical's formats: a lowercase UUID and the SHA-256 revision of the freeze.
 * Both travel together or not at all, so a legacy or v1 request is unchanged.
 */
class PublicationIdentityRequestTest {

    private static final String SHA = "a".repeat(40);
    private static final String ID = "3b1f6c2e-9d4a-3e5b-8c7d-1a2b3c4d5e6f";
    private static final String REVISION = "0123456789abcdef".repeat(4);

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private static String body(final String publication) {
        return "{\"profile_id\":\"java21-junit\",\"student_id\":\"s1\",\"course_id\":\"c1\",\"attempt_id\":\"a1\","
                + "\"source\":{\"repo\":\"org/src\",\"sha\":\"" + SHA + "\"},"
                + "\"tests\":{\"repo\":\"org/tests\",\"sha\":\"" + SHA + "\",\"path\":\"tests\"}" + publication + "}";
    }

    private static CreateExecutionRequest read(final String publication) throws Exception {
        return new ObjectMapper().readValue(body(publication), CreateExecutionRequest.class);
    }

    private static Set<ConstraintViolation<CreateExecutionRequest>> violations(final String publication)
            throws Exception {
        return validator.validate(read(publication));
    }

    @Test
    @DisplayName("a request without publication fields is valid and carries no publication identity")
    void legacyRequestHasNoIdentity() throws Exception {
        final CreateExecutionRequest request = read("");

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.publication()).isEmpty();
    }

    @Test
    @DisplayName("publication_id and publication_revision in snake_case are read together")
    void snakeCasePairIsRead() throws Exception {
        final CreateExecutionRequest request =
                read(",\"publication_id\":\"" + ID + "\",\"publication_revision\":\"" + REVISION + "\"");

        assertThat(validator.validate(request)).isEmpty();
        assertThat(request.publication()).contains(new PublicationIdentity(ID, REVISION));
    }

    @Test
    @DisplayName("a publication_id that is not a lowercase UUID is refused on its field")
    void badIdIsRefused() throws Exception {
        assertThat(violations(",\"publication_id\":\"" + ID.toUpperCase(java.util.Locale.ROOT)
                + "\",\"publication_revision\":\"" + REVISION + "\""))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("publicationId");
        assertThat(violations(",\"publication_id\":\"not-a-uuid\",\"publication_revision\":\"" + REVISION + "\""))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("publicationId");
    }

    @Test
    @DisplayName("a publication_revision that is not 64 lowercase hex characters is refused on its field")
    void badRevisionIsRefused() throws Exception {
        assertThat(violations(",\"publication_id\":\"" + ID + "\",\"publication_revision\":\"abc\""))
                .extracting(v -> v.getPropertyPath().toString()).containsExactly("publicationRevision");
    }

    @Test
    @DisplayName("only one of the two fields is refused: an identity is the publication and its revision")
    void halfAnIdentityIsRefused() throws Exception {
        assertThat(violations(",\"publication_id\":\"" + ID + "\"")).isNotEmpty();
        assertThat(violations(",\"publication_revision\":\"" + REVISION + "\"")).isNotEmpty();
    }
}
