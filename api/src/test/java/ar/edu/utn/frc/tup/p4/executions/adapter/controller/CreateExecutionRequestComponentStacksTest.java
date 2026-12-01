package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The optional {@code component_stacks} member of the execution request: Practical's frozen composition, as
 * {@code [{"component_id", "stack_id"}]}, snake_case, omitted when none.
 */
class CreateExecutionRequestComponentStacksTest {

    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static final String BASE = "\"profile_id\": \"dotnet10-mstest\", \"student_id\": \"s1\", "
            + "\"course_id\": \"c1\", \"attempt_id\": \"a1\", "
            + "\"source\": {\"repo\": \"org/src\", \"sha\": \"" + SHA + "\"}, "
            + "\"tests\": {\"repo\": \"org/tests\", \"sha\": \"" + SHA + "\", \"path\": \"ex/one\"}";

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private static ValidatorFactory factory;

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static CreateExecutionRequest parse(final String stacks) throws JsonProcessingException {
        final String extra = stacks == null ? "" : ", \"component_stacks\": " + stacks;
        return JSON.readValue("{" + BASE + extra + "}", CreateExecutionRequest.class);
    }

    private static boolean valid(final CreateExecutionRequest request) {
        return validator.validate(request).isEmpty();
    }

    @Test
    @DisplayName("a request without component_stacks is valid and carries none")
    void absentMemberMeansNoStacks() throws JsonProcessingException {
        final CreateExecutionRequest request = parse(null);

        assertThat(valid(request)).isTrue();
        assertThat(request.componentStackMap()).isEmpty();
    }

    @Test
    @DisplayName("the snake_case member is read as component id to stack id, in order")
    void wireMemberIsRead() throws JsonProcessingException {
        final CreateExecutionRequest request = parse("[{\"component_id\": \"api\", \"stack_id\": \"aspnet-core\"},"
                + " {\"component_id\": \"web-ui\", \"stack_id\": \"java-console\"}]");

        assertThat(valid(request)).isTrue();
        assertThat(request.componentStackMap()).containsExactly(
                Map.entry("api", "aspnet-core"), Map.entry("web-ui", "java-console"));
    }

    @Test
    @DisplayName("an empty list means no stacks")
    void emptyListMeansNoStacks() throws JsonProcessingException {
        final CreateExecutionRequest request = parse("[]");

        assertThat(valid(request)).isTrue();
        assertThat(request.componentStackMap()).isEmpty();
    }

    @Test
    @DisplayName("camelCase or unknown members of an entry are rejected by the strict reader")
    void unknownEntryMembersAreRejected() {
        assertThatThrownBy(() -> parse("[{\"componentId\": \"api\", \"stackId\": \"aspnet-core\"}]"))
                .isInstanceOf(JsonProcessingException.class);
        assertThatThrownBy(() -> parse("[{\"component_id\": \"api\", \"stack_id\": \"aspnet-core\", \"x\": 1}]"))
                .isInstanceOf(JsonProcessingException.class);
    }

    @Test
    @DisplayName("an entry needs a well-formed component_id and a stack_id")
    void malformedEntriesAreInvalid() throws JsonProcessingException {
        for (final String bad : List.of(
                "[{\"component_id\": \"API\", \"stack_id\": \"aspnet-core\"}]",
                "[{\"component_id\": \"a\", \"stack_id\": \"aspnet-core\"}]",
                "[{\"component_id\": \"api\", \"stack_id\": \"\"}]",
                "[{\"component_id\": \"api\"}]",
                "[{\"stack_id\": \"aspnet-core\"}]")) {
            assertThat(valid(parse(bad))).as(bad).isFalse();
        }
    }

    @Test
    @DisplayName("a component declared twice is invalid, even with the same stack")
    void duplicateComponentIsInvalid() throws JsonProcessingException {
        assertThat(valid(parse("[{\"component_id\": \"api\", \"stack_id\": \"aspnet-core\"},"
                + " {\"component_id\": \"api\", \"stack_id\": \"aspnet-core\"}]"))).isFalse();
    }

    @Test
    @DisplayName("a list longer than the composition limit is invalid")
    void tooManyEntriesAreInvalid() throws JsonProcessingException {
        final StringBuilder list = new StringBuilder("[");
        for (int i = 0; i < 33; i++) {
            list.append(i == 0 ? "" : ",").append("{\"component_id\": \"comp-").append(i / 10).append(i % 10)
                    .append("\", \"stack_id\": \"aspnet-core\"}");
        }
        assertThat(valid(parse(list.append(']').toString()))).isFalse();
    }
}
