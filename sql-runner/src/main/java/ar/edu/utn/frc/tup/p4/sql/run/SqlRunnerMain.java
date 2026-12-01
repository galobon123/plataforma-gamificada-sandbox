package ar.edu.utn.frc.tup.p4.sql.run;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Image-only entry point: no server, network connection or caller-supplied JDBC URL. */
public final class SqlRunnerMain {
    private SqlRunnerMain() {
    }

    /** Runs one immutable bundle and writes one bounded report.
     * @param args unused; paths are supplied by the trusted supervisor
     * @throws IOException when the supervisor's work directory is unavailable
     */
    public static void main(String[] args) throws IOException {
        run(Path.of(System.getenv("SANDBOX_IN")), Path.of(System.getenv("SANDBOX_REPORTS")));
    }

    /** Reads the request from one folder and writes its single report to another. Only a correlated report
     * leaves: a teacher setup that fails is REFERENCE_INVALID, an output over the limits is LIMIT_EXCEEDED and any
     * other failure is INFRA_ERROR, never a grade. Input that can not be read leaves no report at all.
     * @param in folder holding sql-request.json
     * @param reports folder that receives sql-result.json
     * @throws IOException when the input is unreadable or over the protocol limit, or the report can not be written
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    static void run(Path in, Path reports) throws IOException {
        Path file = in.resolve("sql-request.json");
        if (Files.size(file) > SqlJson.MAX_INPUT_BYTES) {
            throw new IOException("SQL input exceeds the protocol limit");
        }
        SqlOperationInput input = SqlJson.MAPPER.readValue(Files.readAllBytes(file), SqlOperationInput.class);
        SqlOperationResult result;
        try {
            result = new SqlWork(input).execute();
        } catch (ar.edu.utn.frc.tup.p4.sql.engine.SqlSetupException invalid) {
            result = new SqlOperationResult(SqlOperationInput.VERSION, input.operationId(), input.engineVersion(),
                    input.exerciseSnapshot(), input.responseSnapshot(), SqlOperationResult.Status.REFERENCE_INVALID,
                    SqlJson.MAPPER.valueToTree(Map.of("problems", java.util.List.of(invalid.getMessage()))));
        } catch (ar.edu.utn.frc.tup.p4.sql.engine.SqlOutputLimitException excessive) {
            result = failure(input, SqlOperationResult.Status.LIMIT_EXCEEDED, excessive.getMessage());
        } catch (RuntimeException failed) {
            result = failure(input, SqlOperationResult.Status.INFRA_ERROR, "SQL execution did not produce complete evidence");
        }
        byte[] bytes = SqlJson.MAPPER.writeValueAsBytes(result);
        if (bytes.length > SqlJson.MAX_REPORT_BYTES) {
            bytes = SqlJson.MAPPER.writeValueAsBytes(failure(input, SqlOperationResult.Status.LIMIT_EXCEEDED,
                    "SQL report exceeds the byte limit"));
        }
        Files.write(reports.resolve("sql-result.json"), bytes);
    }

    private static SqlOperationResult failure(SqlOperationInput input, SqlOperationResult.Status status, String message) {
        return new SqlOperationResult(SqlOperationInput.VERSION, input.operationId(), input.engineVersion(),
                input.exerciseSnapshot(), input.responseSnapshot(), status, SqlJson.MAPPER.valueToTree(Map.of("message", message)));
    }
}
