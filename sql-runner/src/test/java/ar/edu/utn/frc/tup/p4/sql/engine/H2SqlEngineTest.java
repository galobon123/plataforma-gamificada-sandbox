package ar.edu.utn.frc.tup.p4.sql.engine;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.sql.domain.RawScripts;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKind;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.micrometer.core.instrument.MeterRegistry;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

class H2SqlEngineTest {

    static final SqlScript SCHEMA = RawScripts.setup(
            "CREATE TABLE dept (id INT IDENTITY(1,1) PRIMARY KEY, name NVARCHAR(50) NOT NULL);"
                    + "CREATE TABLE emp (id INT IDENTITY(1,1) PRIMARY KEY, [name] VARCHAR(50) NOT NULL,"
                    + " salary DECIMAL(10,2), hired DATE, dept_id INT, FOREIGN KEY (dept_id) REFERENCES dept(id))");

    static final SqlScript SEED = RawScripts.setup(
            "INSERT INTO dept (name) VALUES ('IT'), ('HR');"
                    + "INSERT INTO emp ([name], salary, hired, dept_id) VALUES ('Ana', 1000, '2020-01-15', 1),"
                    + " ('Bob', 2000.50, '2021-06-01', 1), ('Cleo', 1500, '2019-03-10', 2), ('Dan', NULL, NULL, NULL)");

    private SqlExecutionGuard guard;

    private H2SqlEngine engine;

    @BeforeEach
    void setUp() {
        SqlProperties properties = SqlTestProperties.enabled();
        guard = new SqlExecutionGuard(properties, noRegistry());
        engine = new H2SqlEngine(guard, properties);
    }

    @AfterEach
    void tearDown() {
        guard.shutdown();
    }

    static MeterRegistry noRegistry() {
        return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    }

    private SqlRunResult runQuery(String sql) {
        return engine.run(new SqlRunRequest(List.of(SCHEMA, SEED), RawScripts.student(sql, SqlKind.QUERY), null, 200));
    }

    @Test
    void runsAQueryAndNormalizesTheValues() {
        SqlRunResult result = runQuery("SELECT [name], salary, hired, dept_id FROM emp ORDER BY id");

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.table().columns()).containsExactly("name", "salary", "hired", "dept_id");
        assertThat(result.table().rows().get(1)).containsExactly("Bob", new BigDecimal("2000.50"), "2021-06-01",
                new BigDecimal("1"));
        assertThat(result.table().rows().get(3)).containsExactly("Dan", null, null, null);
        assertThat(result.table().truncated()).isFalse();
    }

    @Test
    void aNonFiniteFloatingResultIsAnOrdinaryValueAndNotAFailedRun() {
        SqlRunResult result = runQuery("SELECT SQRT(-1), POWER(10, 400), -POWER(10, 400), SQRT(4) FROM dept WHERE id = 1");

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.table().rows()).containsExactly(List.of("NaN", "Infinity", "-Infinity", new BigDecimal("2.0")));
    }

    @Test
    void identifiersAreCaseInsensitiveAlsoBetweenBrackets() {
        assertThat(runQuery("SELECT NAME FROM [EMP] WHERE [Emp].ID = 1").table().rows())
                .containsExactly(List.of("Ana"));
        assertThat(runQuery("SELECT COUNT(*) FROM [dbo].[emp]").table().rows().get(0)).containsExactly(new BigDecimal("4"));
    }

    @Test
    void aDataExerciseIsCapturedWithItsVerificationQuery() {
        SqlScript script = RawScripts.student("UPDATE emp SET salary = salary * 2 WHERE id = 1;"
                + " DELETE FROM emp WHERE id = 4", SqlKind.DML);
        SqlScript verify = RawScripts.of("SELECT id, salary FROM emp ORDER BY id");

        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED), script, verify, 200));

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.table().rows()).hasSize(3);
        assertThat(result.table().rows().get(0).get(1)).isEqualTo(new BigDecimal("2000.00"));
    }

    @Test
    void aDefinitionExerciseCanBeVerifiedThroughTheCatalog() {
        SqlScript script = RawScripts.student("CREATE TABLE product (id INT IDENTITY(1,1) PRIMARY KEY,"
                + " [name] NVARCHAR(40) NOT NULL, price DECIMAL(8,2) DEFAULT 0)", SqlKind.DDL);
        SqlScript verify = RawScripts.of("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS"
                + " WHERE TABLE_NAME = 'product' ORDER BY ORDINAL_POSITION");

        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA), script, verify, 200));

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.table().rows()).extracting(row -> String.valueOf(row.get(0)).toLowerCase())
                .containsExactly("id", "name", "price");
    }

    @Test
    void anErrorOfTheScriptComesBackSanitized() {
        SqlRunResult missing = runQuery("SELECT * FROM nowhere");
        SqlRunResult syntax = runQuery("SELECT 1 FROM FROM emp");
        SqlRunResult constraint = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED),
                RawScripts.student("INSERT INTO emp ([name], dept_id) VALUES ('X', 99)", SqlKind.DML),
                RawScripts.of("SELECT 1"), 200));

        for (SqlRunResult failed : List.of(missing, syntax, constraint)) {
            assertThat(failed.isSuccess()).isFalse();
            assertThat(failed.failure().kind()).isEqualTo(SqlFailure.Kind.SCRIPT_ERROR);
            assertThat(failed.failure().message()).doesNotContain("\n", "at ar.edu", "jdbc:", "sqlrun_")
                    .doesNotContainPattern("\\[\\d+-\\d+]");
        }
        assertThat(missing.failure().message()).contains("not found");
        assertThat(constraint.failure().message()).containsIgnoringCase("referential");
    }

    @Test
    void aBrokenSetupIsReportedAsSuch() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> engine.run(new SqlRunRequest(
                List.of(RawScripts.setup("CREATE TABLE t (a INT); INSERT INTO t VALUES ('not a number')")),
                RawScripts.student("SELECT * FROM t", SqlKind.QUERY), null, 200)))
                .isInstanceOf(SqlSetupException.class).hasMessage("The exercise setup failed");
    }

    @Test
    void aQueryScriptMustEndWithARowSource() {
        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA),
                RawScripts.of("CREATE TABLE x (a INT)"), null, 200));

        assertThat(result.failure().message()).contains("must be a SELECT");
    }

    @Test
    void cutsTheRowsAndTheValuesItReads() {
        SqlRunResult rows = runQuery("SELECT X FROM SYSTEM_RANGE(1, 500)");
        SqlRunResult value = runQuery("SELECT REPEAT('a', 1000) + 'b'");

        assertThat(rows.table().truncated()).isTrue();
        assertThat(rows.table().rows()).hasSize(200);
        assertThat(value.table().truncated()).isTrue();
        assertThat(((String) value.table().rows().get(0).get(0))).hasSize(1000);
    }

    @Test
    void everyRunHasItsOwnDatabase() {
        SqlScript create = RawScripts.student("CREATE TABLE leftover (a INT); INSERT INTO leftover VALUES (1)",
                SqlKind.DDL);
        SqlScript verify = RawScripts.of("SELECT COUNT(*) FROM leftover");

        SqlRunResult first = engine.run(new SqlRunRequest(List.of(SCHEMA), create, verify, 10));
        SqlRunResult second = engine.run(new SqlRunRequest(List.of(SCHEMA), create, verify, 10));

        assertThat(first.table().rows().get(0)).containsExactly(new BigDecimal("1"));
        assertThat(second.table().rows().get(0)).containsExactly(new BigDecimal("1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CREATE ALIAS EVIL AS 'int f() { return 1; }'",
            "CREATE TRIGGER t BEFORE INSERT ON emp CALL 'x'",
            "CREATE USER hacker PASSWORD 'x' ADMIN",
            "SCRIPT TO 'x.sql'",
            "RUNSCRIPT FROM 'x.sql'",
            "SET MODE Regular",
            "SHUTDOWN",
            "DROP ALL OBJECTS",
            "GRANT ALTER ANY SCHEMA TO STUDENT",
            "CREATE SCHEMA other",
            "CREATE LINKED TABLE l ('org.h2.Driver', 'jdbc:h2:mem:x', 'sa', '', 'T')"})
    void theUserThatRunsTheScriptHasNoPrivilegesEvenIfThePolicyIsBypassed(String statement) {
        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED),
                RawScripts.of(statement, "SELECT 1"), null, 10));

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.failure().kind()).isEqualTo(SqlFailure.Kind.SCRIPT_ERROR);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT FILE_READ('pom.xml')",
            "SELECT * FROM CSVREAD('pom.xml')",
            "CALL CSVWRITE('stolen.csv', 'SELECT 1')",
            "SELECT * FROM LINK_SCHEMA('A', 'org.h2.Driver', 'jdbc:h2:mem:x', 'sa', '', 'PUBLIC')"})
    void theUserThatRunsTheScriptCanNotTouchTheFileSystemEvenIfThePolicyIsBypassed(String statement) {
        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SCHEMA, SEED),
                RawScripts.of(statement), null, 10));

        assertThat(result.isSuccess()).isFalse();
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of("stolen.csv"))).isFalse();
    }

    @Test
    void parallelRunsDoNotSeeEachOther() throws Exception {
        ExecutorService callers = Executors.newFixedThreadPool(8);
        try {
            List<Future<SqlRunResult>> futures = new ArrayList<>();
            for (int index = 0; index < 24; index++) {
                int number = index;
                futures.add(callers.submit(() -> engine.run(new SqlRunRequest(List.of(SCHEMA),
                        RawScripts.student("CREATE TABLE same_name (a INT); INSERT INTO same_name VALUES ("
                                + number + ")", SqlKind.DDL),
                        RawScripts.of("SELECT a FROM same_name"), 10))));
            }
            for (int index = 0; index < futures.size(); index++) {
                SqlRunResult result = futures.get(index).get();
                assertThat(result.isSuccess()).as("run %s: %s", index, result.failure()).isTrue();
                assertThat(result.table().rows().get(0).get(0)).isEqualTo(new BigDecimal(index));
            }
        } finally {
            callers.shutdownNow();
        }
    }
}
