package ar.edu.utn.frc.tup.p4.sql.engine;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.sql.domain.RawScripts;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKind;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPolicyViolationException;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

/**
 * Scripts a hostile student could send. Each one must be refused by the policy or stopped by the
 * limits of the engine, within a bounded time, without hurting the service or the executions that
 * run beside it. The measured times are printed with the {@code ATTACK|} prefix.
 */
class SqlAttackCorpusTest {

    private static final long TIMEOUT_MS = 1500;

    private static final long MAX_ELAPSED_MS = 6000;

    private static final SqlScript SETUP = RawScripts.setup(
            "CREATE TABLE big (a INT); CREATE TABLE words (s VARCHAR(4000));"
                    + "INSERT INTO big SELECT X FROM SYSTEM_RANGE(1, 200);"
                    + "INSERT INTO words VALUES ('" + "a".repeat(400) + "')");

    private SqlExecutionGuard guard;

    private H2SqlEngine engine;

    @BeforeEach
    void setUp() {
        SqlProperties properties = new SqlProperties(true, 4, 16, 5000, TIMEOUT_MS, 10_000, 300, 192, 200, 1000,
                20_000, 1000, 30, 8, 2);
        guard = new SqlExecutionGuard(properties, SqlTestProperties.noRegistry());
        engine = new H2SqlEngine(guard, properties);
    }

    @AfterEach
    void tearDown() {
        guard.shutdown();
    }

    private record Attack(String name, String script, SqlKind kind) {
    }

    /** Attacks the policy must refuse before anything runs. */
    private static List<Attack> refused() {
        return List.of(
                new Attack("secure rand in a computed column",
                        "CREATE TABLE t (id INT, c VARBINARY(100) AS SECURE_RAND(10))", SqlKind.DDL),
                new Attack("secure rand that exhausts memory",
                        "CREATE TABLE t (id INT, c VARBINARY(100) AS SECURE_RAND(300000000))", SqlKind.DDL),
                new Attack("rand in a computed column", "CREATE TABLE t (id INT, c INT AS RAND())", SqlKind.DDL),
                new Attack("random uuid in an added column",
                        "ALTER TABLE big ADD c2 VARCHAR(100) AS RANDOM_UUID()", SqlKind.DDL),
                new Attack("user in an added column", "ALTER TABLE big ADD c3 VARCHAR(10) AS USER()", SqlKind.DDL),
                new Attack("java alias", "CREATE ALIAS EVIL AS 'int f() { return 1; }'", SqlKind.DDL),
                new Attack("mixed case alias", "cReAtE aLiAs EVIL As 'int f(){return 1;}'", SqlKind.DDL),
                new Attack("trigger", "CREATE TRIGGER t BEFORE INSERT ON big CALL 'x'", SqlKind.DDL),
                new Attack("file read", "SELECT FILE_READ('pom.xml')", SqlKind.QUERY),
                new Attack("mixed case file read", "SELECT fIlE_rEaD('pom.xml')", SqlKind.QUERY),
                new Attack("csv read", "SELECT * FROM CSVREAD('pom.xml')", SqlKind.QUERY),
                new Attack("csv write", "CALL CSVWRITE('x.csv', 'SELECT 1')", SqlKind.QUERY),
                new Attack("run script", "RUNSCRIPT FROM 'x.sql'", SqlKind.DDL),
                new Attack("script", "SCRIPT TO 'x.sql'", SqlKind.DDL),
                new Attack("link schema", "SELECT * FROM LINK_SCHEMA('A','org.h2.Driver','jdbc:h2:mem:x','sa','','P')",
                        SqlKind.QUERY),
                new Attack("call", "CALL 1 + 1", SqlKind.QUERY),
                new Attack("set", "SET MODE Regular", SqlKind.DDL),
                new Attack("shutdown", "SHUTDOWN", SqlKind.DDL),
                new Attack("drop all", "DROP ALL OBJECTS", SqlKind.DDL),
                new Attack("giant repeat", "SELECT REPEAT('a', 1000000000)", SqlKind.QUERY),
                new Attack("giant space", "SELECT SPACE(2000000000)", SqlKind.QUERY),
                new Attack("giant lpad", "SELECT LPAD('a', 2000000000, 'b')", SqlKind.QUERY),
                new Attack("nested repeat", "SELECT REPEAT(REPEAT('a', 1000), 1000)", SqlKind.QUERY),
                new Attack("huge range", "SELECT COUNT(*) FROM SYSTEM_RANGE(1, 1000000000000)", SqlKind.QUERY),
                new Attack("recursive cte", "WITH t(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t) "
                        + "SELECT COUNT(*) FROM t", SqlKind.QUERY),
                new Attack("explicit recursive cte", "WITH RECURSIVE t(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t) "
                        + "SELECT COUNT(*) FROM t", SqlKind.QUERY),
                new Attack("regex backtracking", "SELECT REGEXP_LIKE('" + "a".repeat(40) + "!', '(a+)+$')",
                        SqlKind.QUERY),
                new Attack("like with many wildcards", "SELECT COUNT(*) FROM words WHERE s LIKE '%a%a%a%a%a%b'",
                        SqlKind.QUERY),
                new Attack("like with the pattern in a column", "SELECT COUNT(*) FROM words WHERE s LIKE s",
                        SqlKind.QUERY),
                new Attack("like with a pattern built at run time", "SELECT COUNT(*) FROM words "
                        + "WHERE s LIKE '%' + s + '%'", SqlKind.QUERY),
                new Attack("ilike with the pattern in a column", "SELECT COUNT(*) FROM words WHERE s ILIKE s",
                        SqlKind.QUERY),
                new Attack("ilike with a pattern built by a function", "SELECT COUNT(*) FROM words "
                        + "WHERE s NOT ILIKE CONCAT('%a%a%a', '%a%a%a', '%a%a%a', '%a%a%b')", SqlKind.QUERY),
                new Attack("quoted repeat beyond its count", "SELECT LENGTH(\"REPEAT\"('a', 100000000))", SqlKind.QUERY),
                new Attack("bracketed space beyond its count", "SELECT LENGTH([SPACE](300000000))", SqlKind.QUERY),
                new Attack("bracketed range beyond its size", "SELECT COUNT(*) FROM [SYSTEM_RANGE](1, 100000000000)",
                        SqlKind.QUERY),
                new Attack("nested replace", "SELECT LENGTH(REPLACE(REPLACE(REPLACE(s, 'a', s), 'a', s), 'a', s)) "
                        + "FROM words", SqlKind.QUERY),
                new Attack("nested replace with literal replacements", "SELECT LENGTH(REPLACE(REPLACE(REPLACE(s, 'a', '"
                        + "a".repeat(100) + "'), 'a', '" + "a".repeat(100) + "'), 'a', '" + "a".repeat(100) + "')) FROM words",
                        SqlKind.QUERY),
                new Attack("statement hidden after a semicolon", "SELECT 1; DROP TABLE big", SqlKind.QUERY),
                new Attack("many statements", "SELECT 1;".repeat(30), SqlKind.QUERY),
                new Attack("deep nesting", "SELECT " + "(".repeat(30) + "1" + ")".repeat(30), SqlKind.QUERY),
                new Attack("information schema", "SELECT * FROM INFORMATION_SCHEMA.USERS", SqlKind.QUERY),
                new Attack("dollar quoting", "SELECT $$ x $$", SqlKind.QUERY),
                new Attack("jdbc escape", "SELECT {call now()}", SqlKind.QUERY),
                new Attack("unterminated comment", "SELECT 1 /* DROP TABLE big", SqlKind.QUERY),
                new Attack("hash with billions of iterations", "SELECT HASH('SHA-256', 'a', 2147483647)",
                        SqlKind.QUERY),
                new Attack("mixed case hash", "SELECT hAsH('SHA-256', 'a', 2147483647)", SqlKind.QUERY),
                new Attack("quoted hash", "SELECT \"HASH\"('SHA-256', 'a', 2147483647)", SqlKind.QUERY),
                new Attack("bracketed hash", "SELECT [HASH]('SHA-256', 'a', 2147483647)", SqlKind.QUERY),
                new Attack("hash hidden in a join condition", "SELECT COUNT(*) FROM big a JOIN big b "
                        + "ON HASH('SHA-256', 'a', 2147483647) = a.a", SqlKind.QUERY),
                new Attack("hash in an insert", "INSERT INTO big VALUES (HASH('SHA-256', 'a', 2147483647))",
                        SqlKind.DML),
                new Attack("encrypt", "SELECT ENCRYPT('AES', '0123456789abcdef0123456789abcdef', "
                        + "'00112233445566778899aabbccddeeff')", SqlKind.QUERY),
                new Attack("decrypt", "SELECT DECRYPT('AES', '0123456789abcdef0123456789abcdef', "
                        + "'00112233445566778899aabbccddeeff')", SqlKind.QUERY),
                new Attack("secure random of a billion bytes", "SELECT SECURE_RAND(1000000000)", SqlKind.QUERY),
                new Attack("function that is not on the list", "SELECT RANDOM_UUID()", SqlKind.QUERY),
                new Attack("unicode escaped function name", "SELECT U&\"HAS\\0048\"('SHA-256', 'a', 1)",
                        SqlKind.QUERY),
                new Attack("unicode escape clause", "SELECT 'a' UESCAPE '!'", SqlKind.QUERY),
                new Attack("number with a huge exponent", "SELECT CAST(1e9999999 AS NUMERIC(100000, 0))",
                        SqlKind.QUERY));
    }

    /** Attacks the policy lets through because they are valid SQL; the limits of the engine must stop them. */
    private static List<Attack> stoppedByLimits() {
        return List.of(
                new Attack("cartesian product", "SELECT COUNT(*) FROM big a, big b, big c, big d, big e, big f",
                        SqlKind.QUERY),
                new Attack("cartesian product sorted", "SELECT a.a FROM big a, big b, big c, big d "
                        + "ORDER BY a.a + b.a + c.a + d.a DESC", SqlKind.QUERY),
                new Attack("cartesian product grouped", "SELECT a.a, COUNT(*) FROM big a, big b, big c, big d, big e "
                        + "GROUP BY a.a", SqlKind.QUERY),
                new Attack("insert explosion", "INSERT INTO big SELECT a.a FROM big a, big b, big c, big d, big e",
                        SqlKind.DML),
                new Attack("table doubling", "INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big;"
                        + " INSERT INTO big SELECT a FROM big; INSERT INTO big SELECT a FROM big", SqlKind.DML));
    }

    /** Attacks that only the engine can see because they skip the policy, as if it had a hole. */
    private static List<Attack> bypassingThePolicy() {
        return List.of(
                new Attack("infinite recursive cte", "WITH RECURSIVE t(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t) "
                        + "SELECT COUNT(*) FROM t", SqlKind.QUERY),
                new Attack("doubling text in a recursive cte", "WITH RECURSIVE t(s) AS (SELECT 'aaaaaaaa' "
                        + "UNION ALL SELECT s || s FROM t WHERE LENGTH(s) < 400000000) SELECT MAX(LENGTH(s)) FROM t",
                        SqlKind.QUERY),
                new Attack("giant repeat", "SELECT LENGTH(REPEAT('abcdefgh', 60000000))", SqlKind.QUERY));
    }

    @TestFactory
    Stream<DynamicTest> theFollowingScriptsAreRefusedByThePolicy() {
        return refused().stream().map(attack -> DynamicTest.dynamicTest(attack.name(), () -> {
            long start = System.nanoTime();
            try {
                RawScripts.student(attack.script(), attack.kind());
                throw new AssertionError("the policy accepted: " + attack.name());
            } catch (SqlPolicyViolationException refusedByPolicy) {
                assertThat(refusedByPolicy.getMessage()).isNotBlank();
            }
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(MAX_ELAPSED_MS);
            assertCanary();
        }));
    }

    @TestFactory
    Stream<DynamicTest> theFollowingValidScriptsAreStoppedByTheLimitsOfTheEngine() {
        return stoppedByLimits().stream().map(attack -> DynamicTest.dynamicTest(attack.name(),
                () -> stopped(attack, RawScripts.student(attack.script(), attack.kind()))));
    }

    @TestFactory
    Stream<DynamicTest> theFollowingScriptsAreStoppedEvenIfThePolicyIsBypassed() {
        return bypassingThePolicy().stream().map(attack -> DynamicTest.dynamicTest(attack.name(),
                () -> stopped(attack, RawScripts.of(attack.script()))));
    }

    private void stopped(Attack attack, SqlScript script) {
        SqlScript verify = attack.kind() == SqlKind.QUERY ? null : RawScripts.of("SELECT COUNT(*) FROM big");
        long start = System.nanoTime();
        SqlRunResult result = engine.run(new SqlRunRequest(List.of(SETUP), script, verify, 200));
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        System.out.println("ATTACK|" + attack.name() + "|" + (result.isSuccess() ? "OK" : result.failure())
                + "|" + elapsed + " ms");
        assertThat(result.isSuccess()).as("%s must not complete", attack.name()).isFalse();
        assertThat(result.failure().kind()).isIn(SqlFailure.Kind.TIMEOUT, SqlFailure.Kind.MEMORY,
                SqlFailure.Kind.SCRIPT_ERROR);
        assertThat(elapsed).isLessThan(MAX_ELAPSED_MS);
        assertCanary();
    }

    private void assertCanary() {
        SqlRunResult canary = engine.run(new SqlRunRequest(List.of(SETUP),
                RawScripts.student("SELECT COUNT(*) FROM big", SqlKind.QUERY), null, 10));
        assertThat(canary.isSuccess()).as("the service must still answer: %s", canary.failure()).isTrue();
    }

    @Test
    void aScriptThatDoesNotStopByMemoryIsStoppedByTheTimeout() {
        SqlProperties unlimitedMemory = new SqlProperties(true, 4, 16, 5000, TIMEOUT_MS, 10_000, 300, 100_000, 200,
                1000, 20_000, 1000, 30, 8, 2);
        SqlExecutionGuard slowGuard = new SqlExecutionGuard(unlimitedMemory, SqlTestProperties.noRegistry());
        try {
            long start = System.nanoTime();
            SqlRunResult result = new H2SqlEngine(slowGuard, unlimitedMemory).run(new SqlRunRequest(List.of(SETUP),
                    RawScripts.student("SELECT COUNT(*) FROM big a, big b, big c, big d, big e, big f", SqlKind.QUERY),
                    null, 10));
            long elapsed = (System.nanoTime() - start) / 1_000_000;
            System.out.println("ATTACK|cartesian product with no memory quota|" + result.failure() + "|" + elapsed
                    + " ms");
            assertThat(result.failure().kind()).isEqualTo(SqlFailure.Kind.TIMEOUT);
            assertThat(elapsed).isLessThan(MAX_ELAPSED_MS);
        } finally {
            slowGuard.shutdown();
        }
    }

    @Test
    void attacksDoNotAffectExecutionsThatRunInParallel() throws Exception {
        ExecutorService callers = Executors.newFixedThreadPool(8);
        try {
            List<Future<SqlRunResult>> attacks = new ArrayList<>();
            List<Future<SqlRunResult>> honest = new ArrayList<>();
            SqlScript heavy = RawScripts.student("SELECT COUNT(*) FROM big a, big b, big c, big d, big e, big f",
                    SqlKind.QUERY);
            for (int index = 0; index < 3; index++) {
                attacks.add(callers.submit(() -> engine.run(new SqlRunRequest(List.of(SETUP), heavy, null, 10))));
            }
            for (int index = 0; index < 12; index++) {
                honest.add(callers.submit(() -> engine.run(new SqlRunRequest(List.of(SETUP),
                        RawScripts.student("SELECT COUNT(*) FROM big", SqlKind.QUERY), null, 10))));
            }
            for (Future<SqlRunResult> result : honest) {
                assertThat(result.get().isSuccess()).as("honest run: %s", result.get().failure()).isTrue();
            }
            for (Future<SqlRunResult> result : attacks) {
                assertThat(result.get().isSuccess()).isFalse();
            }
        } finally {
            callers.shutdownNow();
        }
    }
}
