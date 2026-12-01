package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * @param profileId chosen profile
 * @param studentId student id
 * @param courseId course id
 * @param attemptId intento del alumno al que pertenece la entrega (HU-1.1-T1);
 *                  en el wire va {@code attempt_id} (regla D29); obligatorio
 *                  (HU-1.1-T2)
 * @param source repo + sha del código del alumno (HU-1.1-T1); obligatorio
 * @param tests repo + sha + path de los tests privados (HU-1.1-T1); obligatorio
 *              (HU-1.1-T2)
 * @param evaluationRef referencia opaca de la corrida (HU-12.2-T2, D34); opcional:
 *                      una misma entrega admite un job por referencia
 * @param publicationId publication of Practical that is graded ({@code publication_id}, lowercase UUID); optional,
 *                      only together with {@code publicationRevision}
 * @param publicationRevision SHA-256 revision of that publication ({@code publication_revision}); optional, only
 *                            together with {@code publicationId}
 * @param componentStacks stack of each component of Practical's frozen composition ({@code component_stacks}), the
 *                        authority on the stack of a component; optional, omitted when there is none
 */
@SuppressWarnings("PMD.UnusedPrivateField") // constants are used by the record header annotations (PMD false positive)
public record CreateExecutionRequest(
        @NotBlank @Size(max = ID_MAX_LENGTH) @JsonProperty("profile_id") String profileId,
        @NotBlank @Size(max = ID_MAX_LENGTH) @JsonProperty("student_id") String studentId,
        @NotBlank @Size(max = ID_MAX_LENGTH) @JsonProperty("course_id") String courseId,
        @NotBlank @Size(max = ATTEMPT_ID_MAX_LENGTH) @JsonProperty("attempt_id") String attemptId,
        @NotNull @Valid SourceRequest source,
        @NotNull @Valid TestsRequest tests,
        @Size(max = EVALUATION_REF_MAX_LENGTH) @Pattern(regexp = EVALUATION_REF_PATTERN)
        @JsonProperty("evaluation_ref") String evaluationRef,
        @Pattern(regexp = PublicationIdentity.ID_PATTERN)
        @JsonProperty("publication_id") String publicationId,
        @Pattern(regexp = PublicationIdentity.REVISION_PATTERN)
        @JsonProperty("publication_revision") String publicationRevision,
        @Valid @Size(max = COMPONENT_STACKS_MAX) @JsonProperty("component_stacks")
        List<ComponentStackRequest> componentStacks) {

    /** Most components a composition can freeze. */
    private static final int COMPONENT_STACKS_MAX = 32;

    /** Same format as {@code ComponentIdFormat}, which the grading module owns and this module must not import. */
    private static final String COMPONENT_ID_PATTERN = "^[a-z][a-z0-9-]{1,30}[a-z0-9]$";

    /** Tope del esquema V43 para evaluation_ref (varchar(100)). */
    private static final int EVALUATION_REF_MAX_LENGTH = 100;

    /** Charset de evaluation_ref (D34): letras, dígitos y {@code . _ : -}. */
    private static final String EVALUATION_REF_PATTERN = "^[A-Za-z0-9._:-]+$";

    /** Repos de GitHub como {@code owner/nombre}, sin esquema ni espacios (HU-1.1-T2). */
    private static final String REPO_PATTERN = TestsScope.REPO_PATTERN;

    /** SHA de 40 caracteres hexadecimales en minúscula (HU-1.1-T2). */
    private static final String SHA_PATTERN = "^[0-9a-f]{40}$";

    /** Ruta relativa de tests: whitelist alfanumérica con separadores, sin
     * {@code ..}, sin segmentos {@code .} (los rechaza el agente, issue #240)
     * ni metacaracteres de shell (HU-1.1-T2; revisión del PR #175). */
    private static final String TESTS_PATH_PATTERN = TestsScope.TESTS_PATH_PATTERN;

    /** Tope del esquema V1/V13 para profile_id, student_id y course_id (varchar(50)). */
    private static final int ID_MAX_LENGTH = 50;

    /** Tope del esquema V13 para attempt_id (varchar(100)). */
    private static final int ATTEMPT_ID_MAX_LENGTH = 100;

    /** Tope del esquema V13 para repo en source/tests (varchar(200)). */
    private static final int REPO_MAX_LENGTH = TestsScope.REPO_MAX_LENGTH;

    /** Tope del agente y del runner para tests_path, por debajo del varchar(500)
     * del esquema V13 (issue #240). */
    private static final int TESTS_PATH_MAX_LENGTH = TestsScope.TESTS_PATH_MAX_LENGTH;

    /**
     * Request without publication identity (legacy and v1 callers).
     *
     * @param profile chosen profile
     * @param student student id
     * @param course course id
     * @param attempt student attempt
     * @param sourceCode student code
     * @param privateTests private tests
     * @param ref opaque run reference, optional
     */
    public CreateExecutionRequest(final String profile, final String student, final String course,
                                  final String attempt, final SourceRequest sourceCode,
                                  final TestsRequest privateTests, final String ref) {
        this(profile, student, course, attempt, sourceCode, privateTests, ref, null, null, null);
    }

    /**
     * @return whether no component is declared twice in {@code component_stacks}
     */
    @JsonIgnore
    @AssertTrue(message = "component_stacks must not repeat a component_id")
    public boolean isComponentStacksDistinct() {
        return componentStacks == null || componentStacks.stream().filter(java.util.Objects::nonNull)
                .map(ComponentStackRequest::componentId).distinct().count()
                == componentStacks.stream().filter(java.util.Objects::nonNull).count();
    }

    /**
     * @return stack id by component id, in request order; empty when the request declares none
     */
    @JsonIgnore
    public Map<String, String> componentStackMap() {
        final Map<String, String> stacks = new LinkedHashMap<>();
        if (componentStacks != null) {
            componentStacks.forEach(entry -> stacks.put(entry.componentId(), entry.stackId()));
        }
        return stacks;
    }

    /**
     * @return whether the publication fields travel together or not at all
     */
    @JsonIgnore
    @AssertTrue(message = "publication_id and publication_revision must be sent together")
    public boolean isPublicationPaired() {
        return (publicationId == null) == (publicationRevision == null);
    }

    /**
     * The publication identity of a request that passed bean validation; the record re-checks the format.
     *
     * @return the publication identity, empty when the request carries none or only half of it
     */
    @JsonIgnore
    public Optional<PublicationIdentity> publication() {
        return publicationId == null || publicationRevision == null
                ? Optional.empty()
                : Optional.of(new PublicationIdentity(publicationId, publicationRevision));
    }

    /**
     * One component of the frozen composition and the stack it is built with.
     *
     * @param componentId id of a component of the composition
     * @param stackId one of the stack ids of the web stack contract
     */
    public record ComponentStackRequest(
            @NotBlank @Pattern(regexp = COMPONENT_ID_PATTERN) @JsonProperty("component_id") String componentId,
            @NotBlank @Size(max = ID_MAX_LENGTH) @JsonProperty("stack_id") String stackId) {
    }

    /**
     * El código del alumno como {@code repo + sha} (HU-1.1-T1); el formato se
     * valida en HU-1.1-T2: repo {@code owner/nombre} y sha de 40 hexadecimales
     * en minúscula.
     * @param repo repository en formato {@code owner/nombre}
     * @param sha commit a corregir (40 hexadecimales en minúscula)
     */
    public record SourceRequest(
            @NotBlank @Size(max = REPO_MAX_LENGTH) @Pattern(regexp = REPO_PATTERN) String repo,
            @NotBlank @Pattern(regexp = SHA_PATTERN) String sha) {
    }

    /**
     * Los tests privados como {@code repo + sha + path} (HU-1.1-T1); el
     * formato se valida en HU-1.1-T2: repo {@code owner/nombre}, sha de 40
     * hexadecimales en minúscula y path relativo sin {@code ..}.
     * @param repo repository en formato {@code owner/nombre}
     * @param sha commit de los tests
     * @param path ruta relativa del ejercicio dentro del repo de tests
     */
    public record TestsRequest(
            @NotBlank @Size(max = REPO_MAX_LENGTH) @Pattern(regexp = REPO_PATTERN) String repo,
            @NotBlank @Pattern(regexp = SHA_PATTERN) String sha,
            @NotBlank @Size(max = TESTS_PATH_MAX_LENGTH) @Pattern(regexp = TESTS_PATH_PATTERN) String path) {
    }
}
