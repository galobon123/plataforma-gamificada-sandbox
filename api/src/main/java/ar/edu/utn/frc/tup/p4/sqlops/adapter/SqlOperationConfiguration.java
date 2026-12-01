package ar.edu.utn.frc.tup.p4.sqlops.adapter;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlExecutionLimits;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.usecase.SqlOperationService;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Wiring only; SQL engine classes are not on the API/worker application classpath. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(SqlOperationProperties.class)
public class SqlOperationConfiguration {
    /** Wire name of the per-statement budget. */
    private static final String STATEMENT_TIMEOUT = "statement_timeout_ms";
    /** Wire name of the per-dataset budget. */
    private static final String DATASET_TIMEOUT = "dataset_timeout_ms";
    /** Wire name of the whole-work budget. */
    private static final String WORK_TIMEOUT = "work_timeout_ms";
    /** Wire name of the attempt/version identity. */
    private static final String CONTEXT_ID = "context_id";
    /** Lowercase SHA-256 snapshot digest. */
    private static final String SHA256_HEX = "^[0-9a-f]{64}$";
    /** Creates the operation use case.
     * @param store durable queue
     * @param properties rollout settings
     * @return SQL operation use case
     */
    @Bean
    public SqlOperationService sqlOperationService(SqlOperationStore store, SqlOperationProperties properties) {
        return new SqlOperationService(store, properties.capacity(), properties.image(), properties.enabled());
    }
    /** Documents raw JSON objects rather than Jackson implementation bean methods.
     * @return SQL raw-object schema adapter
     */
    @Bean
    public org.springdoc.core.customizers.OpenApiCustomizer sqlJsonObjectSchema() {
        return api -> {
            var schemas = api.getComponents().getSchemas();
            if (schemas.containsKey("SqlOperationInput")) {
                schemas.put("JsonNode", new io.swagger.v3.oas.models.media.ObjectSchema()
                        .description("Raw SQL material or purpose-specific evidence; see SQL contract v1")
                        .additionalProperties(true));
            }
        };
    }

    /** Publishes the bounds the SQL contract enforces, from its own constants, so the generated document
     * tells a client what a 400 will be about instead of listing bare integers and strings.
     * @return SQL contract constraint adapter
     */
    @Bean
    public org.springdoc.core.customizers.OpenApiCustomizer sqlContractConstraints() {
        return api -> {
            var schemas = api.getComponents().getSchemas();
            if (schemas.get("SqlExecutionLimits") instanceof Schema<?> limits) {
                limits.setRequired(List.of(STATEMENT_TIMEOUT, DATASET_TIMEOUT, WORK_TIMEOUT, "max_rows", "max_cells",
                        "max_value_chars"));
                bound(limits, STATEMENT_TIMEOUT, SqlExecutionLimits.MAX_WORK_MS);
                bound(limits, DATASET_TIMEOUT, SqlExecutionLimits.MAX_WORK_MS).setDescription(
                        "Reference plus answer time on one dataset; must be at least " + STATEMENT_TIMEOUT);
                bound(limits, WORK_TIMEOUT, SqlExecutionLimits.MAX_WORK_MS);
                for (String count : List.of("max_rows", "max_cells", "max_value_chars")) {
                    bound(limits, count, SqlExecutionLimits.MAX_CELLS);
                }
            }
            if (schemas.get("SqlOperationInput") instanceof Schema<?> input) {
                input.setRequired(List.of("schema_version", "operation_id", "operation", "exercise_snapshot",
                        "response_snapshot", CONTEXT_ID, "engine_version", "material", "limits"));
                for (String snapshot : List.of("exercise_snapshot", "response_snapshot")) {
                    property(input, snapshot).setPattern(SHA256_HEX);
                }
                context(input);
                property(input, "answer").setMaxLength(SqlOperationInput.MAX_ANSWER_CHARS);
                property(input, "schema_version").setMinimum(java.math.BigDecimal.valueOf(SqlOperationInput.VERSION));
                property(input, "schema_version").setMaximum(java.math.BigDecimal.valueOf(SqlOperationInput.VERSION));
                property(input, "engine_version").setPattern("^" + SqlOperationInput.ENGINE_VERSION.replace(".", "\\.") + "$");
            }
            if (schemas.get("SqlCancelVisible") instanceof Schema<?> cancel) {
                cancel.setRequired(List.of(CONTEXT_ID));
                context(cancel);
            }
        };
    }

    private static Schema<?> property(Schema<?> owner, String name) {
        return (Schema<?>) owner.getProperties().get(name);
    }

    private static Schema<?> bound(Schema<?> owner, String name, long maximum) {
        Schema<?> property = property(owner, name);
        property.setMinimum(java.math.BigDecimal.ONE);
        property.setMaximum(java.math.BigDecimal.valueOf(maximum));
        return property;
    }

    private static void context(Schema<?> owner) {
        Schema<?> context = property(owner, CONTEXT_ID);
        context.setMinLength(1);
        context.setMaxLength(SqlJson.MAX_CONTEXT_CHARS);
    }
}
