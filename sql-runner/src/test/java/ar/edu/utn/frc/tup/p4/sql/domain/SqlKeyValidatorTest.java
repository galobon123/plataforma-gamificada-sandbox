package ar.edu.utn.frc.tup.p4.sql.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SqlKeyValidatorTest {

    private static final String SCHEMA = "CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(20))";
    private static final SqlDataset DATASET = new SqlDataset("d1", "INSERT INTO t (id, name) VALUES (1, 'a')");

    private static SqlAnswerKey key(SqlKind kind, String schema, List<SqlDataset> datasets, String reference,
            String verify, SqlCompareSpec compare) {
        return new SqlAnswerKey(kind, schema, datasets, reference, verify, compare);
    }

    private static SqlAnswerKey validQuery() {
        return key(SqlKind.QUERY, SCHEMA, List.of(DATASET), "SELECT name FROM t", null, null);
    }

    @Test
    void aWellFormedQueryKeyHasNoProblems() {
        assertThat(SqlKeyValidator.validate(validQuery())).isEmpty();
    }

    @Test
    void aMissingKeyIsReportedAsASingleProblem() {
        assertThat(SqlKeyValidator.validate(null)).hasSize(1);
    }

    @Test
    void aBlankSchemaIsRequired() {
        SqlAnswerKey k = key(SqlKind.QUERY, "  ", List.of(DATASET), "SELECT 1", null, null);

        assertThat(SqlKeyValidator.validate(k)).contains("schema is required");
    }

    @Test
    void aSchemaOverTheLimitIsRejected() {
        String huge = "-- " + "x".repeat(SqlKeyValidator.MAX_SCHEMA_CHARS);
        SqlAnswerKey k = key(SqlKind.QUERY, huge, List.of(DATASET), "SELECT 1", null, null);

        assertThat(SqlKeyValidator.validate(k)).anyMatch(p -> p.startsWith("schema is longer than"));
    }

    @Test
    void datasetsMustBeBetweenOneAndTheMaximum() {
        SqlAnswerKey none = key(SqlKind.QUERY, SCHEMA, List.of(), "SELECT 1", null, null);
        List<SqlDataset> many = IntStream.rangeClosed(1, SqlKeyValidator.MAX_DATASETS + 1)
                .mapToObj(i -> new SqlDataset("d" + i, "")).toList();
        SqlAnswerKey tooMany = key(SqlKind.QUERY, SCHEMA, many, "SELECT 1", null, null);

        assertThat(SqlKeyValidator.validate(none)).anyMatch(p -> p.startsWith("datasets needs between"));
        assertThat(SqlKeyValidator.validate(tooMany)).anyMatch(p -> p.startsWith("datasets needs between"));
    }

    @Test
    void datasetIdsMustBeUniqueAndWellShaped() {
        SqlAnswerKey dup = key(SqlKind.QUERY, SCHEMA, List.of(new SqlDataset("a", ""), new SqlDataset("a", "")),
                "SELECT 1", null, null);
        SqlAnswerKey bad = key(SqlKind.QUERY, SCHEMA, List.of(new SqlDataset("bad id!", "")), "SELECT 1", null,
                null);

        assertThat(SqlKeyValidator.validate(dup)).anyMatch(p -> p.contains("unique id"));
        assertThat(SqlKeyValidator.validate(bad)).anyMatch(p -> p.contains("unique id"));
    }

    @Test
    void aReferenceIsRequiredWhenTheKindIsKnown() {
        SqlAnswerKey k = key(SqlKind.QUERY, SCHEMA, List.of(DATASET), " ", null, null);

        assertThat(SqlKeyValidator.validate(k)).contains("reference is required");
    }

    @Test
    void aReferenceRejectedByThePolicyIsReportedWithItsPrefix() {
        SqlAnswerKey k = key(SqlKind.QUERY, SCHEMA, List.of(DATASET), "DROP TABLE t", null, null);

        assertThat(SqlKeyValidator.validate(k)).anyMatch(p -> p.startsWith("reference: "));
    }

    @Test
    void dataAndDefinitionKeysNeedAVerifyQuery() {
        SqlAnswerKey dml = key(SqlKind.DML, SCHEMA, List.of(DATASET), "UPDATE t SET name = 'z'", null, null);

        assertThat(SqlKeyValidator.validate(dml)).contains("verify_query is required for DML exercises");
    }

    @Test
    void aQueryKeyDoesNotNeedAVerifyQuery() {
        assertThat(SqlKeyValidator.validate(validQuery())).noneMatch(p -> p.contains("verify_query"));
    }

    @Test
    void aNegativeToleranceIsRejected() {
        SqlCompareSpec negative = new SqlCompareSpec(false, SqlCompareSpec.ColumnNames.MATCH, new BigDecimal("-1"));
        SqlAnswerKey k = key(SqlKind.QUERY, SCHEMA, List.of(DATASET), "SELECT 1", null, negative);

        assertThat(SqlKeyValidator.validate(k)).contains("compare.numeric_tolerance can not be negative");
    }
}
