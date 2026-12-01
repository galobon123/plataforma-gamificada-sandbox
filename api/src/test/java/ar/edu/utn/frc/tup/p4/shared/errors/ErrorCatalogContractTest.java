package ar.edu.utn.frc.tup.p4.shared.errors;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The OpenAPI contract documents exactly the codes the API emits (issue
 * #287, rule 8): the {@code code} enum of {@code Problem} is
 * {@link ErrorCode}, and the one of {@code FieldViolation} is
 * {@link FieldErrorCode}. A code added, removed or renamed on one side only
 * turns this red.
 */
class ErrorCatalogContractTest {

    /** The contract, relative to the api module, where Maven runs the tests. */
    private static final Path OPENAPI = Path.of("..", "doc-sandbox", "arquitectura", "06-api.openapi.yaml");

    @Test
    void problemCodeEnumIsErrorCode() throws IOException {
        assertThat(codeEnum("Problem")).containsExactly(names(ErrorCode.values()));
    }

    @Test
    void fieldViolationCodeEnumIsFieldErrorCode() throws IOException {
        assertThat(codeEnum("FieldViolation")).containsExactly(names(FieldErrorCode.values()));
    }

    @SuppressWarnings("unchecked")
    private static List<String> codeEnum(final String schema) throws IOException {
        try (Reader reader = Files.newBufferedReader(OPENAPI)) {
            final Map<String, Object> root = new Yaml().load(reader);
            final Map<String, Object> components = (Map<String, Object>) root.get("components");
            final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
            final Map<String, Object> properties =
                    (Map<String, Object>) ((Map<String, Object>) schemas.get(schema)).get("properties");
            return (List<String>) ((Map<String, Object>) properties.get("code")).get("enum");
        }
    }

    private static String[] names(final Enum<?>... values) {
        return Stream.of(values).map(Enum::name).toArray(String[]::new);
    }
}
