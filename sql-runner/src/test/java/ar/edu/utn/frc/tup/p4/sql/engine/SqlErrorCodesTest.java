package ar.edu.utn.frc.tup.p4.sql.engine;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.sql.domain.RawScripts;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlError;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlErrorCode;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKind;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlLimits;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPolicyViolationException;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPosition;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Every code of an error of a script, with the script that produces it, through the real policy and engine.
 */
class SqlErrorCodesTest {

    private static final SqlScript SCHEMA = RawScripts.setup(
            "CREATE TABLE dept (id INT PRIMARY KEY, name NVARCHAR(50) NOT NULL);"
                    + "CREATE TABLE emp (id INT PRIMARY KEY, [name] VARCHAR(50) NOT NULL, salary DECIMAL(10,2),"
                    + " dept_id INT, FOREIGN KEY (dept_id) REFERENCES dept(id))");

    private static final SqlScript SEED = RawScripts.setup(
            "INSERT INTO dept VALUES (1, 'IT'), (2, 'HR');"
                    + "INSERT INTO emp VALUES (1, 'Ana', 1000, 1), (2, 'Bob', 2000, 2)");

    private SqlExecutionGuard guard;

    private H2SqlEngine engine;

    @BeforeEach
    void setUp() {
        SqlProperties properties = SqlTestProperties.enabled();
        guard = new SqlExecutionGuard(properties, SqlTestProperties.noRegistry());
        engine = new H2SqlEngine(guard, properties);
    }

    @AfterEach
    void tearDown() {
        guard.shutdown();
    }

    // The error a script ends in, from the policy or from the engine; fails the test when it runs.
    private SqlError errorOf(SqlKind kind, String sql) {
        SqlScript script;
        try {
            script = RawScripts.student(sql, kind);
        } catch (SqlPolicyViolationException rejected) {
            return rejected.error();
        }
        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED), script, null, 200));
        assertThat(result.isSuccess()).as("the script should fail: " + sql).isFalse();
        return result.failure().error();
    }

    private void assertError(SqlKind kind, String sql, SqlErrorCode code, Map<String, Object> params) {
        SqlError error = errorOf(kind, sql);
        assertThat(error.code()).as(sql).isEqualTo(code);
        assertThat(error.params()).as(sql).isEqualTo(params);
    }

    @Test
    void syntaxErrorsNameTheWordAndTheirPlace() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT * FRM emp");

        assertThat(error.code()).isEqualTo(SqlErrorCode.SYNTAX_ERROR);
        assertThat(error.params()).containsEntry("near", "FRM");
        assertThat(error.position()).isEqualTo(new SqlPosition(1, 10));
    }

    @Test
    void aSyntaxErrorAtTheEndHasNothingNear() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT * FROM emp WHERE");

        assertThat(error.code()).isEqualTo(SqlErrorCode.SYNTAX_ERROR);
        assertThat(error.params()).containsEntry("near", "");
    }

    @Test
    void thePositionCountsLinesAndTheStatementsBeforeIt() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT 1;\nSELECT id\nFROM emp\nWHERE id ==");

        assertThat(error.code()).isEqualTo(SqlErrorCode.SYNTAX_ERROR);
        assertThat(error.position()).isEqualTo(new SqlPosition(4, 11));
    }

    @Test
    void noPositionWhenACommentMovedTheTextBeforeTheError() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT /* why */ * FRM emp");

        assertThat(error.code()).isEqualTo(SqlErrorCode.SYNTAX_ERROR);
        assertThat(error.position()).isNull();
    }

    @Test
    void noPositionWhenTheDialectRewriteMovedTheText() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT DISTINCT TOP 1 id FRM emp");

        assertThat(error.code()).isEqualTo(SqlErrorCode.SYNTAX_ERROR);
        assertThat(error.position()).isNull();
    }

    @Test
    void anUnterminatedLiteralIsASyntaxErrorAtItsStart() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT 'abc FROM emp");

        assertThat(error.code()).isEqualTo(SqlErrorCode.SYNTAX_ERROR);
        assertThat(error.params()).containsEntry("near", "'");
        assertThat(error.position()).isEqualTo(new SqlPosition(1, 8));
    }

    @Test
    void aMissingTableSuggestsTheClosestName() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT * FROM empp");

        assertThat(error.code()).isEqualTo(SqlErrorCode.TABLE_NOT_FOUND);
        assertThat(error.params()).containsEntry("name", "empp").containsEntry("suggestion", "emp");
        assertThat(error.position()).isEqualTo(new SqlPosition(1, 15));
    }

    @Test
    void aMissingTableFarFromEveryNameSuggestsNothing() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT * FROM inventory");

        assertThat(error.code()).isEqualTo(SqlErrorCode.TABLE_NOT_FOUND);
        assertThat(error.params()).containsOnlyKeys("name");
    }

    @Test
    void aMissingColumnSuggestsTheNameAsTheTeacherWroteIt() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT SALRY FROM emp");

        assertThat(error.code()).isEqualTo(SqlErrorCode.COLUMN_NOT_FOUND);
        assertThat(error.params()).containsEntry("name", "SALRY").containsEntry("suggestion", "salary");
        assertThat(error.position()).isEqualTo(new SqlPosition(1, 8));
    }

    @Test
    void aQualifiedColumnIsReportedWithoutItsQualifier() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT e.salry FROM emp e");

        assertThat(error.params()).containsEntry("name", "salry").containsEntry("suggestion", "salary");
    }

    @Test
    void aNameWrittenTwiceHasNoPosition() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT salry FROM emp ORDER BY salry");

        assertThat(error.code()).isEqualTo(SqlErrorCode.COLUMN_NOT_FOUND);
        assertThat(error.position()).isNull();
    }

    @Test
    void theSuggestionIsAtMostTwoEditsAway() {
        assertThat(SqlErrorMapper.suggest("depratment", List.of("department", "employee"))).contains("department");
        assertThat(SqlErrorMapper.suggest("dpartmt", List.of("department"))).isEmpty();
        assertThat(SqlErrorMapper.suggest("SALARY", List.of("salary"))).isEmpty();
        assertThat(SqlErrorMapper.suggest("nam", List.of("name", "nap"))).contains("name");
        assertThat(SqlErrorMapper.suggest("x", List.of())).isEqualTo(Optional.empty());
    }

    @Test
    void anAmbiguousColumnNamesTheColumn() {
        assertError(SqlKind.QUERY, "SELECT id FROM emp e JOIN dept d ON e.dept_id = d.id",
                SqlErrorCode.AMBIGUOUS_COLUMN, Map.of("name", "id"));
    }

    @Test
    void everyUnsupportedFormIsNamedBeforeItReachesTheEngine() {
        assertError(SqlKind.QUERY, "SELECT d.name FROM emp e FULL JOIN dept d ON e.dept_id = d.id",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "FULL_JOIN"));
        assertError(SqlKind.QUERY, "SELECT d.name FROM emp e FULL OUTER JOIN dept d ON e.dept_id = d.id",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "FULL_JOIN"));
        assertError(SqlKind.DML, "UPDATE e SET e.salary = 1 FROM emp e JOIN dept d ON e.dept_id = d.id",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "UPDATE_FROM_JOIN"));
        assertError(SqlKind.DML, "DELETE e FROM emp e JOIN dept d ON e.dept_id = d.id",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "DELETE_FROM_JOIN"));
        assertError(SqlKind.DML, "DELETE FROM emp JOIN dept ON emp.dept_id = dept.id",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "DELETE_FROM_JOIN"));
        assertError(SqlKind.QUERY, "SELECT CONVERT(VARCHAR(10), salary, 120) FROM emp",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "CONVERT_STYLE"));
        assertError(SqlKind.DDL, "CREATE TABLE q (v INT CONSTRAINT df_v DEFAULT 5)",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "CONSTRAINT_DEFAULT"));
        assertError(SqlKind.QUERY, "SELECT * FROM INFORMATION_SCHEMA.TABLES",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "SYS_CATALOG"));
        assertError(SqlKind.QUERY, "SELECT * INTO copy FROM emp",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "SELECT_INTO"));
        assertError(SqlKind.QUERY, "DECLARE @x INT",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "VARIABLES"));
        assertError(SqlKind.QUERY, "DECLARE x INT",
                SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "VARIABLES"));
        assertError(SqlKind.QUERY, "EXEC sp_who", SqlErrorCode.UNSUPPORTED_SYNTAX, Map.of("construct", "EXEC"));
    }

    @Test
    void theFormsThatLookLikeAnUnsupportedOneButAreNotAreLeftAlone() {
        for (String sql : List.of("SELECT (SELECT COUNT(*) FROM emp) FROM dept",
                "UPDATE emp SET salary = (SELECT MAX(salary) FROM emp) WHERE id = 1",
                "DELETE FROM emp WHERE dept_id IN (SELECT id FROM dept)",
                "SELECT CONVERT(VARCHAR(10), salary) FROM emp", "SELECT CONVERT(DECIMAL(10,2), salary) FROM emp")) {
            SqlKind kind = sql.startsWith("SELECT") ? SqlKind.QUERY : SqlKind.DML;
            SqlScript script = RawScripts.student(sql, kind);
            assertThat(script.statements()).hasSize(1);
        }
    }

    @Test
    void unsupportedFormsHaveTheirPosition() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT 1;\nSELECT * FROM emp a FULL JOIN dept b ON 1 = 1");

        assertThat(error.position()).isEqualTo(new SqlPosition(2, 21));
    }

    @Test
    void aStatementTheExerciseDoesNotAllowSaysWhichAndForWhatKind() {
        assertError(SqlKind.QUERY, "DELETE FROM emp", SqlErrorCode.STATEMENT_NOT_ALLOWED,
                Map.of("statement", "DELETE", "kind", "QUERY"));
        assertError(SqlKind.DML, "DROP TABLE emp", SqlErrorCode.STATEMENT_NOT_ALLOWED,
                Map.of("statement", "DROP TABLE", "kind", "DML"));
        assertError(SqlKind.DDL, "CREATE VIEW v AS SELECT 1", SqlErrorCode.STATEMENT_NOT_ALLOWED,
                Map.of("statement", "CREATE VIEW", "kind", "DDL"));
        assertError(SqlKind.QUERY, "SELECT CSVREAD('x')", SqlErrorCode.STATEMENT_NOT_ALLOWED,
                Map.of("statement", "CSVREAD", "kind", "QUERY"));
    }

    @Test
    void everyKindOfConstraintViolationIsTold() {
        assertError(SqlKind.DML, "INSERT INTO emp VALUES (1, 'Dup', 1, 1)", SqlErrorCode.CONSTRAINT_VIOLATION,
                Map.of("constraint", "PRIMARY_KEY"));
        assertError(SqlKind.DML, "INSERT INTO emp VALUES (9, 'Orphan', 1, 99)", SqlErrorCode.CONSTRAINT_VIOLATION,
                Map.of("constraint", "FOREIGN_KEY"));
        assertError(SqlKind.DML, "DELETE FROM dept WHERE id = 1", SqlErrorCode.CONSTRAINT_VIOLATION,
                Map.of("constraint", "FOREIGN_KEY"));
        assertError(SqlKind.DML, "INSERT INTO emp (id, salary) VALUES (9, 1)", SqlErrorCode.CONSTRAINT_VIOLATION,
                Map.of("constraint", "NOT_NULL"));
        assertError(SqlKind.DDL, "CREATE TABLE u (v INT UNIQUE); INSERT INTO u VALUES (1); INSERT INTO u VALUES (1)",
                SqlErrorCode.CONSTRAINT_VIOLATION, Map.of("constraint", "UNIQUE"));
        assertError(SqlKind.DDL, "CREATE TABLE c (v INT CHECK (v > 0)); INSERT INTO c VALUES (-1)",
                SqlErrorCode.CONSTRAINT_VIOLATION, Map.of("constraint", "CHECK"));
    }

    @Test
    void conversionAndDivisionErrorsHaveTheirOwnCode() {
        assertError(SqlKind.QUERY, "SELECT CAST('abc' AS INT)", SqlErrorCode.DATA_CONVERSION, Map.of());
        assertError(SqlKind.QUERY, "SELECT * FROM emp WHERE id = 'x'", SqlErrorCode.DATA_CONVERSION, Map.of());
        assertError(SqlKind.QUERY, "SELECT 1 / 0", SqlErrorCode.DIVISION_BY_ZERO, Map.of());
    }

    @Test
    void anEmptyScriptHasItsCode() {
        assertError(SqlKind.QUERY, "   ", SqlErrorCode.EMPTY_SCRIPT, Map.of());
        assertError(SqlKind.QUERY, "-- nothing here\n/* nor here */;;", SqlErrorCode.EMPTY_SCRIPT, Map.of());
    }

    @Test
    void aScriptThatIsTooLongOrHasTooManyStatementsSaysTheLimit() {
        int maxChars = SqlLimits.student().maxScriptChars();
        int maxStatements = SqlLimits.student().maxStatements();

        assertError(SqlKind.QUERY, "SELECT 1" + " ".repeat(maxChars), SqlErrorCode.SCRIPT_TOO_LONG,
                Map.of("max", maxChars));
        assertError(SqlKind.QUERY, "SELECT 1;".repeat(maxStatements + 1), SqlErrorCode.TOO_MANY_STATEMENTS,
                Map.of("max", maxStatements));
    }

    @Test
    void aScriptThatLeavesNoResultToCompareHasItsCode() {
        SqlScript script = RawScripts.student("UPDATE emp SET salary = 1", SqlKind.DML);

        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED), script, null, 200));

        assertThat(result.failure().kind()).isEqualTo(SqlFailure.Kind.SCRIPT_ERROR);
        assertThat(result.failure().error().code()).isEqualTo(SqlErrorCode.NO_RESULT);
    }

    @Test
    void aScriptThatRunsTooLongHasItsCode() {
        SqlScript script = RawScripts.student("SELECT COUNT(*) FROM SYSTEM_RANGE(1, 10000) a, "
                + "SYSTEM_RANGE(1, 10000) b, SYSTEM_RANGE(1, 10000) c", SqlKind.QUERY);

        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED), script, null, 200));

        // Either limit may stop it first: the memory quota usually does, and the code follows the kind.
        assertThat(result.failure().kind()).isIn(SqlFailure.Kind.TIMEOUT, SqlFailure.Kind.MEMORY);
        assertThat(result.failure().error().code().name()).isEqualTo(result.failure().kind().name());
    }

    @Test
    void theKindOfAStoppedExecutionFollowsIntoTheCode() {
        assertThat(new SqlFailure(SqlFailure.Kind.MEMORY, "x").error().code()).isEqualTo(SqlErrorCode.MEMORY);
        assertThat(new SqlFailure(SqlFailure.Kind.TIMEOUT, "x").error().code()).isEqualTo(SqlErrorCode.TIMEOUT);
        assertThat(new SqlFailure(SqlFailure.Kind.SCRIPT_ERROR, "x").error().code()).isEqualTo(SqlErrorCode.UNKNOWN);
    }

    @Test
    void anythingElseIsUnknownWithItsMessage() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT id FROM emp WHERE id = (SELECT id FROM emp)");

        assertThat(error.code()).isEqualTo(SqlErrorCode.UNKNOWN);
        assertThat(error.params()).isEmpty();
        assertThat(error.position()).isNull();
    }

    @Test
    void aFunctionOutsideTheListIsRefusedByThePolicyNamingIt() {
        SqlError error = errorOf(SqlKind.QUERY, "SELECT FOO(1)");

        assertThat(error.code()).isEqualTo(SqlErrorCode.STATEMENT_NOT_ALLOWED);
        assertThat(error.params()).containsEntry("statement", "FOO");
    }

    @Test
    void theMessageStaysTheTechnicalOneInEnglish() {
        SqlScript script = RawScripts.student("SELECT salry FROM emp", SqlKind.QUERY);

        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED), script, null, 200));

        assertThat(result.failure().message()).contains("Column \"salry\" not found").doesNotContain("SELECT", "42122");
    }
}
