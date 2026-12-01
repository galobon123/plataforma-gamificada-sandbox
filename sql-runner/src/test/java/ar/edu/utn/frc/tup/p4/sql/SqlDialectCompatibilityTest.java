package ar.edu.utn.frc.tup.p4.sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Permanent regression matrix of the T-SQL subset that SQL_QUERY challenges rely on, executed against H2 in
 * {@code MODE=MSSQLServer} exactly as the engine configures it: the schema and the seed are applied by an admin
 * user inside the {@code DBO} schema and the script under test runs as a user without admin rights. A failure
 * here after an H2 upgrade means the supported-dialect contract (docs/app_doc/sql-challenges.md) changed.
 */
class SqlDialectCompatibilityTest {

    /** Outcome expected for a case: it runs, it is rejected by H2, or it runs but SqlPolicy has to reject it. */
    private enum Outcome { OK, REJECTED_BY_H2, ALLOWED_BY_H2 }

    private record Case(String id, String tier, Outcome outcome, String script, String expectedRows) { }

    private static final String ADMIN_SETUP = String.join("\n",
            "CREATE TABLE dept (id INT IDENTITY(1,1) PRIMARY KEY, name NVARCHAR(50) NOT NULL UNIQUE);",
            "CREATE TABLE emp (id INT IDENTITY(1,1) PRIMARY KEY, [name] VARCHAR(50) NOT NULL, "
                    + "salary DECIMAL(10,2) DEFAULT 100.50 CHECK (salary >= 0), active BIT DEFAULT 1, "
                    + "hired DATE, created DATETIME DEFAULT GETDATE(), dept_id INT, bonus INT NULL, "
                    + "FOREIGN KEY (dept_id) REFERENCES dept(id));",
            "INSERT INTO dept (name) VALUES ('IT'), ('HR'), ('Ops');",
            "INSERT INTO emp ([name], salary, hired, dept_id, bonus) VALUES "
                    + "('Ana', 1000, '2020-01-15', 1, NULL), ('Bob', 2000, '2021-06-01', 1, 5), "
                    + "('Cleo', 1500, '2019-03-10', 2, 7), ('Dan', 900, '2022-11-30', NULL, NULL);");

    private static Case ok(String id, String tier, String script, String expectedRows) {
        return new Case(id, tier, Outcome.OK, script, expectedRows);
    }

    private static Case unsupported(String id, String tier, String script) {
        return new Case(id, tier, Outcome.REJECTED_BY_H2, script, null);
    }

    private static Case policyBlocked(String id, String script) {
        return new Case(id, "REJECTED", Outcome.ALLOWED_BY_H2, script, null);
    }

    private static Case h2Blocked(String id, String script) {
        return new Case(id, "REJECTED", Outcome.REJECTED_BY_H2, script, null);
    }

    private static List<Case> matrix() {
        return List.of(
                // IMPRESCINDIBLES
                ok("top-no-order", "MUST", "SELECT TOP 2 id FROM emp", "2 rows"),
                ok("top-order", "MUST", "SELECT TOP 2 [name] FROM emp ORDER BY salary DESC", "[[Bob], [Cleo]]"),
                ok("top-paren", "MUST", "SELECT TOP (2) [name] FROM emp ORDER BY salary DESC", "[[Bob], [Cleo]]"),
                ok("brackets", "MUST", "SELECT [name], [salary] FROM [emp] WHERE [emp].[id] = 1", "[[Ana, 1000.00]]"),
                ok("brackets-alias", "MUST", "SELECT 1 AS [my col]", "[[1]]"),
                ok("isnull", "MUST", "SELECT ISNULL(bonus, 0) FROM emp ORDER BY id", "[[0], [5], [7], [0]]"),
                ok("len", "MUST", "SELECT LEN([name]) FROM emp ORDER BY id", "[[3], [3], [4], [3]]"),
                ok("len-trailing-blanks", "MUST", "SELECT LEN('ab  ')", "[[4]]"),
                ok("getdate", "MUST", "SELECT GETDATE()", "1 row"),
                ok("concat-plus", "MUST", "SELECT [name] + ' - ' + CAST(id AS VARCHAR(10)) FROM emp ORDER BY id",
                        "[[Ana - 1], [Bob - 2], [Cleo - 3], [Dan - 4]]"),
                ok("inner-join", "MUST", "SELECT e.[name], d.name FROM emp e INNER JOIN dept d ON e.dept_id = d.id "
                        + "ORDER BY e.id", "[[Ana, IT], [Bob, IT], [Cleo, HR]]"),
                ok("left-join", "MUST", "SELECT e.[name], d.name FROM emp e LEFT JOIN dept d ON e.dept_id = d.id "
                        + "ORDER BY e.id", "[[Ana, IT], [Bob, IT], [Cleo, HR], [Dan, null]]"),
                ok("group-having-aggregates", "MUST", "SELECT dept_id, COUNT(*), SUM(salary), MIN(salary), "
                        + "MAX(salary) FROM emp GROUP BY dept_id HAVING COUNT(*) >= 1 ORDER BY dept_id",
                        "[[null, 1, 900.00, 900.00, 900.00], [1, 2, 3000.00, 1000.00, 2000.00], "
                                + "[2, 1, 1500.00, 1500.00, 1500.00]]"),
                ok("subquery-where", "MUST", "SELECT [name] FROM emp WHERE salary > (SELECT AVG(salary) FROM emp) "
                        + "ORDER BY id", "[[Bob], [Cleo]]"),
                ok("subquery-in", "MUST", "SELECT [name] FROM emp WHERE dept_id IN "
                        + "(SELECT id FROM dept WHERE name = 'IT') ORDER BY id", "[[Ana], [Bob]]"),
                ok("case", "MUST", "SELECT CASE WHEN salary > 1200 THEN 'high' ELSE 'low' END FROM emp ORDER BY id",
                        "[[low], [high], [high], [low]]"),
                ok("coalesce", "MUST", "SELECT COALESCE(bonus, 0) FROM emp ORDER BY id", "[[0], [5], [7], [0]]"),
                ok("like", "MUST", "SELECT [name] FROM emp WHERE [name] LIKE 'A%' OR [name] LIKE '_o_' ORDER BY id",
                        "[[Ana], [Bob]]"),
                ok("column-types", "MUST", "CREATE TABLE t (a NVARCHAR(10), b VARCHAR(10), c DECIMAL(5,2), d BIT, "
                        + "e DATE, f DATETIME, g INT, h BIGINT, i FLOAT, j NVARCHAR(MAX), k VARCHAR(MAX), "
                        + "l DATETIME2, m SMALLINT, n TINYINT, o NCHAR(3), p CHAR(3), t NUMERIC(6,2)); "
                        + "INSERT INTO t (a, c, d, e, f) VALUES (N'x', 1.5, 1, '2020-01-01', '2020-01-01 10:00:00'); "
                        + "SELECT a, c, d, e FROM t", "[[x, 1.50, TRUE, 2020-01-01]]"),
                ok("identity-primary-key", "MUST", "INSERT INTO dept (name) VALUES ('Z'); "
                        + "SELECT MAX(id) FROM dept", "[[4]]"),
                ok("default-value", "MUST", "INSERT INTO emp ([name]) VALUES ('Eve'); "
                        + "SELECT salary, active FROM emp WHERE [name] = 'Eve'", "[[100.50, TRUE]]"),
                ok("insert-multi-values", "MUST", "INSERT INTO dept (name) VALUES ('A'), ('B'), ('C'); "
                        + "SELECT COUNT(*) FROM dept", "[[6]]"),
                ok("update-where", "MUST", "UPDATE emp SET salary = salary * 2 WHERE id = 1; "
                        + "SELECT salary FROM emp WHERE id = 1", "[[2000.00]]"),
                ok("delete-where", "MUST", "DELETE FROM emp WHERE id = 4; SELECT COUNT(*) FROM emp", "[[3]]"),
                unsupported("check-violation-raises", "MUST", "INSERT INTO emp ([name], salary) VALUES ('X', -1)"),
                unsupported("unique-violation-raises", "MUST", "INSERT INTO dept (name) VALUES ('IT')"),
                unsupported("foreign-key-violation-raises", "MUST", "INSERT INTO emp ([name], dept_id) VALUES ('X', 99)"),
                ok("create-table-all-constraints", "MUST", "CREATE TABLE p (id INT IDENTITY(1,1) PRIMARY KEY, "
                        + "code VARCHAR(5) NOT NULL UNIQUE, qty INT DEFAULT 1 CHECK (qty > 0), "
                        + "dept_id INT, FOREIGN KEY (dept_id) REFERENCES dept(id)); "
                        + "INSERT INTO p (code, dept_id) VALUES ('a', 1); SELECT qty FROM p", "[[1]]"),
                ok("dbo-prefix", "MUST", "SELECT COUNT(*) FROM dbo.emp", "[[4]]"),
                ok("case-insensitive-names", "MUST", "SELECT NAME FROM EMP WHERE ID = 1", "[[Ana]]"),
                // DESEABLES
                ok("offset-fetch", "NICE", "SELECT [name] FROM emp ORDER BY id OFFSET 1 ROWS FETCH NEXT 2 ROWS ONLY",
                        "[[Bob], [Cleo]]"),
                ok("right-join", "NICE", "SELECT d.name, e.[name] FROM emp e RIGHT JOIN dept d ON e.dept_id = d.id "
                        + "ORDER BY d.id, e.id", "[[IT, Ana], [IT, Bob], [HR, Cleo], [Ops, null]]"),
                unsupported("full-join", "NICE", "SELECT d.name FROM emp e FULL JOIN dept d ON e.dept_id = d.id"),
                ok("cte", "NICE", "WITH x AS (SELECT dept_id, COUNT(*) c FROM emp GROUP BY dept_id) "
                        + "SELECT dept_id, c FROM x ORDER BY dept_id", "[[null, 1], [1, 2], [2, 1]]"),
                ok("cast", "NICE", "SELECT CAST(salary AS INT), CAST('12' AS INT) FROM emp WHERE id = 1",
                        "[[1000, 12]]"),
                ok("convert-no-style", "NICE", "SELECT CONVERT(VARCHAR(10), id) FROM emp WHERE id = 1", "[[1]]"),
                unsupported("convert-with-style", "NICE", "SELECT CONVERT(VARCHAR(10), hired, 120) FROM emp"),
                ok("dateadd", "NICE", "SELECT DATEADD(day, 5, hired) FROM emp WHERE id = 1", "[[2020-01-20]]"),
                ok("datediff", "NICE", "SELECT DATEDIFF(day, hired, '2024-01-01') FROM emp WHERE id = 1", "[[1447]]"),
                ok("concat-function", "NICE", "SELECT CONCAT([name], '-', id) FROM emp WHERE id = 1", "[[Ana-1]]"),
                unsupported("update-from-join", "NICE", "UPDATE e SET e.salary = 1 FROM emp e "
                        + "INNER JOIN dept d ON e.dept_id = d.id WHERE d.name = 'IT'"),
                unsupported("delete-from-join", "NICE", "DELETE e FROM emp e INNER JOIN dept d "
                        + "ON e.dept_id = d.id WHERE d.name = 'IT'"),
                ok("alter-table-add", "NICE", "ALTER TABLE emp ADD phone VARCHAR(20); "
                        + "SELECT phone FROM emp WHERE id = 1", "[[null]]"),
                ok("create-index", "NICE", "CREATE INDEX ix_emp_name ON emp([name]); SELECT 1", "[[1]]"),
                ok("create-unique-index", "NICE", "CREATE UNIQUE INDEX ix_emp_name2 ON emp([name]); SELECT 1", "[[1]]"),
                ok("drop-table", "NICE", "DROP TABLE emp; SELECT COUNT(*) FROM dept", "[[3]]"),
                // known edges, documented as unsupported
                unsupported("distinct-top-raw", "NICE", "SELECT DISTINCT TOP 2 dept_id FROM emp"),
                ok("top-distinct-form", "NICE", "SELECT TOP 2 DISTINCT dept_id FROM emp ORDER BY dept_id",
                        "[[null], [1]]"),
                unsupported("named-default-constraint", "NICE", "CREATE TABLE q (v INT CONSTRAINT df_v DEFAULT 5)"),
                unsupported("system-catalog-sys", "NICE", "SELECT name FROM sys.tables"),
                // RECHAZADAS: H2 itself refuses them for a user without admin rights or without the T-SQL feature
                h2Blocked("declare-variables", "DECLARE @x INT = 1; SELECT @x"),
                h2Blocked("exec", "EXEC sp_help"),
                h2Blocked("create-procedure", "CREATE PROCEDURE p AS SELECT 1"),
                h2Blocked("create-trigger-tsql", "CREATE TRIGGER t ON emp AFTER INSERT AS SELECT 1"),
                h2Blocked("create-trigger-h2", "CREATE TRIGGER t BEFORE INSERT ON emp CALL 'x'"),
                h2Blocked("go", "GO"),
                h2Blocked("select-into", "SELECT * INTO newt FROM emp"),
                h2Blocked("create-alias", "CREATE ALIAS EVIL AS 'int f() { return 1; }'"),
                h2Blocked("file-read", "SELECT FILE_READ('pom.xml')"),
                h2Blocked("csvread", "SELECT * FROM CSVREAD('pom.xml')"),
                h2Blocked("csvwrite", "CALL CSVWRITE('x.csv', 'SELECT 1')"),
                h2Blocked("runscript", "RUNSCRIPT FROM 'x.sql'"),
                h2Blocked("script", "SCRIPT"),
                h2Blocked("set", "SET MODE Regular"),
                h2Blocked("shutdown", "SHUTDOWN"),
                h2Blocked("drop-all-objects", "DROP ALL OBJECTS"),
                h2Blocked("create-user", "CREATE USER X PASSWORD 'a'"),
                h2Blocked("link-schema", "SELECT * FROM LINK_SCHEMA('A','B','C','D','E','F')"),
                // RECHAZADAS: H2 lets the non-admin user run them, so SqlPolicy has to stop them before execution
                policyBlocked("call-statement", "CALL 1 + 1"),
                policyBlocked("h2version", "SELECT H2VERSION()"),
                policyBlocked("database-path", "SELECT DATABASE_PATH()"),
                policyBlocked("system-range", "SELECT * FROM SYSTEM_RANGE(1, 3)"));
    }

    @TestFactory
    Stream<DynamicTest> dialectMatrix() {
        return matrix().stream().map(c -> DynamicTest.dynamicTest(c.tier() + " " + c.id(), () -> check(c)));
    }

    private static void check(Case c) throws SQLException {
        String base = "jdbc:h2:mem:" + UUID.randomUUID();
        try (Connection admin = DriverManager.getConnection(
                base + ";MODE=MSSQLServer;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1", "sa", "")) {
            runAll(admin, "CREATE SCHEMA DBO; CREATE USER STUDENT PASSWORD 'pw'; GRANT ALTER ANY SCHEMA TO STUDENT");
            admin.setSchema("DBO");
            runAll(admin, ADMIN_SETUP);
            try (Connection student = DriverManager.getConnection(base, "STUDENT", "pw")) {
                student.setSchema("DBO");
                assertOutcome(c, student);
            }
        }
    }

    private static void assertOutcome(Case c, Connection student) {
        List<List<String>> rows = null;
        SQLException failure = null;
        try {
            rows = runAll(student, c.script());
        } catch (SQLException e) {
            failure = e;
        }
        if (c.outcome() == Outcome.REJECTED_BY_H2) {
            assertThat(failure != null).as("H2 should reject %s", c.id()).isTrue();
            return;
        }
        assertThat(failure == null).as("%s should execute: %s", c.id(), failure).isTrue();
        if (c.outcome() == Outcome.OK && c.expectedRows() != null) {
            String expected = c.expectedRows();
            String actual = expected.endsWith(" rows") || expected.endsWith(" row")
                    ? rows.size() + (rows.size() == 1 ? " row" : " rows") : rows.toString();
            assertThat(actual).as("rows of %s", c.id()).isEqualTo(expected);
        }
    }

    /** Runs each ';'-separated statement and returns the rows of the last one that produced a result set. */
    private static List<List<String>> runAll(Connection connection, String script) throws SQLException {
        List<List<String>> last = new ArrayList<>();
        for (String sql : script.split(";")) {
            if (sql.isBlank()) {
                continue;
            }
            try (Statement st = connection.createStatement()) {
                if (st.execute(sql)) {
                    last = rows(st.getResultSet());
                }
            }
        }
        return last;
    }

    private static List<List<String>> rows(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        List<List<String>> out = new ArrayList<>();
        while (rs.next()) {
            List<String> row = new ArrayList<>();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                row.add(rs.getString(i));
            }
            out.add(row);
        }
        return out;
    }
}
