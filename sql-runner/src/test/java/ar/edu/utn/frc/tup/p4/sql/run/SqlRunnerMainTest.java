package ar.edu.utn.frc.tup.p4.sql.run;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlAnswerKey;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlDataset;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKind;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlExecutionLimits;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperation;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlReportGuard;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The image entry point decides which failures are academic evidence and which are not. */
class SqlRunnerMainTest {
    @TempDir
    Path in;

    @TempDir
    Path reports;

    private SqlOperationResult runAndRead(SqlOperationInput input) throws IOException {
        Files.write(in.resolve("sql-request.json"), SqlJson.MAPPER.writeValueAsBytes(input));
        SqlRunnerMain.run(in, reports);
        byte[] written = Files.readAllBytes(reports.resolve("sql-result.json"));
        assertThat(written.length).isLessThanOrEqualTo(SqlJson.MAX_REPORT_BYTES);
        SqlOperationResult result = SqlJson.MAPPER.readValue(written, SqlOperationResult.class);
        SqlReportGuard.requireValid(input, result);
        return result;
    }

    @Test
    void validWorkLeavesExactlyOneCorrelatedReport() throws IOException {
        var certification = SqlWorkTest.input(SqlOperation.CERTIFY, SqlWorkTest.fixture("query-join"), null);

        assertThat(runAndRead(certification).status()).isEqualTo(SqlOperationResult.Status.COMPLETED);
        try (var written = Files.list(reports)) {
            assertThat(written).extracting(path -> path.getFileName().toString()).containsExactly("sql-result.json");
        }
    }

    @Test
    void aTeacherSetupThatFailsWhileRunningIsAnInvalidExerciseWithoutTheEngineDiagnostic() throws IOException {
        SqlAnswerKey key = new SqlAnswerKey(SqlKind.QUERY, "CREATE TABLE secret_table(id INT); CREATE TABLE secret_table(id INT)",
                List.of(new SqlDataset("visible", null)), "SELECT id FROM secret_table", null, null);

        SqlOperationResult result = runAndRead(SqlWorkTest.input(SqlOperation.GRADE, key, "SELECT 1"));

        assertThat(result.status()).isEqualTo(SqlOperationResult.Status.REFERENCE_INVALID);
        assertThat(result.body().path("problems").get(0).asText()).isEqualTo("The exercise setup failed");
        assertThat(result.body().toString()).doesNotContainIgnoringCase("secret_table");
    }

    @Test
    void aReportOverTheByteLimitBecomesLimitExceededWithoutAnyPartialRow() throws IOException {
        SqlAnswerKey key = new SqlAnswerKey(SqlKind.QUERY, "CREATE TABLE t(id INT)",
                List.of(new SqlDataset("visible", "INSERT INTO t VALUES (1)")), null, null, null);
        var material = SqlJson.MAPPER.valueToTree(key);
        String answer = "SELECT REPEAT('x', 1000) AS v FROM SYSTEM_RANGE(1, 2000)";
        var preview = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.PREVIEW, SqlJson.digest(material.toString()),
                SqlJson.digest(answer), "attempt:version", SqlOperationInput.ENGINE_VERSION, material, answer,
                new SqlExecutionLimits(3000, 6000, 10_000, 2000, 20_000, 1000));

        SqlOperationResult result = runAndRead(preview);

        assertThat(result.status()).isEqualTo(SqlOperationResult.Status.LIMIT_EXCEEDED);
        assertThat(result.body().path("message").asText()).isEqualTo("SQL report exceeds the byte limit");
        assertThat(result.body().has("run")).isFalse();
    }

    @Test
    void workWithNoBudgetLeftForEvidenceIsAnInfrastructureFailureNeverAGrade() throws IOException {
        SqlAnswerKey key = SqlWorkTest.fixture("query-join");
        var material = SqlJson.MAPPER.valueToTree(key);
        var grading = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.GRADE, SqlJson.digest(material.toString()),
                SqlJson.digest(key.reference()), "attempt:version", SqlOperationInput.ENGINE_VERSION, material,
                key.reference(), new SqlExecutionLimits(1, 1, 1, 1000, 20_000, 1000));

        SqlOperationResult result = runAndRead(grading);

        assertThat(result.status()).isEqualTo(SqlOperationResult.Status.INFRA_ERROR);
        assertThat(result.body().path("message").asText()).isEqualTo("SQL execution did not produce complete evidence");
        assertThat(result.body().has("items")).isFalse();
    }

    @Test
    void inputOverTheProtocolLimitIsRefusedBeforeParsingAndLeavesNoReport() throws IOException {
        Files.writeString(in.resolve("sql-request.json"), "x".repeat(SqlJson.MAX_INPUT_BYTES + 1), StandardCharsets.UTF_8);

        assertThatThrownBy(() -> SqlRunnerMain.run(in, reports)).isInstanceOf(IOException.class)
                .hasMessage("SQL input exceeds the protocol limit");
        assertThat(reports.resolve("sql-result.json")).doesNotExist();
    }
}
