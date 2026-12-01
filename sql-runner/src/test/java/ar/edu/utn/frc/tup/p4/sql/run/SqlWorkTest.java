package ar.edu.utn.frc.tup.p4.sql.run;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlAnswerKey;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlDataset;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKeyParser;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKind;
import ar.edu.utn.frc.tup.p4.sqlcontract.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import static org.assertj.core.api.Assertions.assertThat;

class SqlWorkTest {
    static SqlAnswerKey fixture(String name) {
        var stream = SqlWorkTest.class.getResourceAsStream("/sql/" + name + "/tests/answer-key.yml");
        List<String> problems = new ArrayList<>();
        Map<?, ?> yaml = new Yaml(new SafeConstructor(new LoaderOptions())).load(stream);
        SqlAnswerKey key = SqlKeyParser.parse(yaml, problems);
        assertThat(problems).isEmpty();
        return key;
    }

    static SqlOperationInput input(SqlOperation operation, SqlAnswerKey key, String answer) {
        var material = SqlJson.MAPPER.valueToTree(key);
        return new SqlOperationInput(1, UUID.randomUUID(), operation, SqlJson.digest(material.toString()),
                SqlJson.digest(answer == null ? "catalog" : answer), "fixture", SqlOperationInput.ENGINE_VERSION,
                material, answer, new SqlExecutionLimits(3000, 6000, 10_000, 1000, 20_000, 1000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"query-join", "dml-update", "ddl-create-table"})
    void certifiesAndGradesTheExistingExercisesWithoutCrossContaminatingDatabases(String name) {
        SqlAnswerKey key = fixture(name);
        var certification = input(SqlOperation.CERTIFY, key, null);
        var certified = new SqlWork(certification).execute();
        assertThat(certified.status()).isEqualTo(SqlOperationResult.Status.COMPLETED);
        SqlReportGuard.requireValid(certification, certified);
        var grading = input(SqlOperation.GRADE, key, key.reference());
        for (int repeat = 0; repeat < 2; repeat++) {
            var result = new SqlWork(grading).execute();
            assertThat(result.status()).isEqualTo(SqlOperationResult.Status.COMPLETED);
            assertThat(result.body().path("items")).hasSize(key.datasets().size());
            result.body().path("items").forEach(item -> assertThat(item.path("correct").asBoolean()).isTrue());
            SqlReportGuard.requireValid(grading, result);
        }
    }

    @Test
    void refusesAnInvalidReferenceInsteadOfProducingAStudentZero() {
        SqlAnswerKey valid = fixture("query-join");
        SqlAnswerKey broken = new SqlAnswerKey(valid.kind(), valid.schema(), valid.datasets(),
                "SELECT * FROM nonexistent_teacher_table", valid.verifyQuery(), valid.compare());
        var result = new SqlWork(input(SqlOperation.GRADE, broken, "SELECT 1")).execute();
        assertThat(result.status()).isEqualTo(SqlOperationResult.Status.REFERENCE_INVALID);
        assertThat(result.body().path("items").isNull()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"kind\":\"SPREADSHEET\",\"schema\":\"CREATE TABLE t(id INT)\"}",
            "{\"kind\":\"QUERY\",\"schema\":\"CREATE TABLE t(id INT)\",\"datasets\":[null],\"reference\":\"SELECT id FROM t\"}",
            "{\"kind\":\"QUERY\",\"datasets\":\"visible\"}"})
    void materialThatIsNotAnSqlKeyIsAnInvalidExerciseRatherThanAnInfrastructureFailure(String json) {
        var material = SqlJson.MAPPER.readTree(json);
        var certification = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.CERTIFY,
                SqlJson.digest(json), SqlJson.digest("catalog"), "fixture", SqlOperationInput.ENGINE_VERSION, material,
                null, new SqlExecutionLimits(3000, 6000, 10_000, 1000, 20_000, 1000));

        var result = new SqlWork(certification).execute();

        assertThat(result.status()).isEqualTo(SqlOperationResult.Status.REFERENCE_INVALID);
        assertThat(result.body().path("problems")).isNotEmpty();
        SqlReportGuard.requireValid(certification, result);
    }

    @Test
    void aNonFiniteResultIsComparedLikeAnyOtherValueAndKeepsTheReportValid() {
        SqlAnswerKey key = new SqlAnswerKey(SqlKind.QUERY, "CREATE TABLE t(x FLOAT)",
                List.of(new SqlDataset("visible", "INSERT INTO t VALUES (-1)"), new SqlDataset("hidden", "INSERT INTO t VALUES (4)")),
                "SELECT SQRT(x) AS v FROM t", null, null);

        var same = input(SqlOperation.GRADE, key, "SELECT SQRT(x) AS v FROM t");
        var matched = new SqlWork(same).execute();
        var other = input(SqlOperation.GRADE, key, "SELECT SQRT(ABS(x)) AS v FROM t");
        var differed = new SqlWork(other).execute();

        SqlReportGuard.requireValid(same, matched);
        SqlReportGuard.requireValid(other, differed);
        assertThat(matched.body().path("items")).allSatisfy(item -> assertThat(item.path("correct").asBoolean()).isTrue());
        assertThat(differed.body().path("items").get(0).path("feedback").path("verdict").asText()).isEqualTo("DIFFERS");
        assertThat(differed.body().path("items").get(1).path("correct").asBoolean()).isTrue();
    }

    @Test
    void previewUsesOnlyVisibleMaterialAndCanReadTheVisibleCatalog() {
        SqlAnswerKey key = fixture("query-join");
        SqlAnswerKey visible = new SqlAnswerKey(key.kind(), key.schema(), List.of(key.visibleDataset()),
                null, key.verifyQuery(), key.compare());
        var catalog = input(SqlOperation.PREVIEW, visible, null);
        var tables = new SqlWork(catalog).execute();
        assertThat(tables.body().path("tables")).hasSize(2);
        SqlReportGuard.requireValid(catalog, tables);
        var preview = input(SqlOperation.PREVIEW, visible, key.reference());
        var result = new SqlWork(preview).execute();
        assertThat(result.body().path("run").path("status").asText()).isEqualTo("OK");
        SqlReportGuard.requireValid(preview, result);
    }
}
