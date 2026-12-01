package ar.edu.utn.frc.tup.p4.sql.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SqlPolicyTest {

    private static final SqlLimits LIMITS = SqlLimits.student();

    private static SqlScript student(String script, SqlKind kind) {
        return SqlPolicy.checkStudent(script, kind, LIMITS);
    }

    @Test
    void tokenizerKeepsKeywordsInsideLiteralsAndCommentsApart() {
        List<SqlToken> tokens = SqlTokenizer.tokenize("SELECT 'it''s; CALL x' /* DROP */ -- CALL\n, [a]]b], \"q\"");

        assertThat(tokens).filteredOn(SqlToken::isSignificant).extracting(SqlToken::type)
                .containsExactly(SqlToken.Type.WORD, SqlToken.Type.STRING, SqlToken.Type.SYMBOL,
                        SqlToken.Type.QUOTED_IDENTIFIER, SqlToken.Type.SYMBOL, SqlToken.Type.QUOTED_IDENTIFIER);
        assertThat(tokens.stream().map(SqlToken::text).collect(Collectors.joining()))
                .isEqualTo("SELECT 'it''s; CALL x' /* DROP */ -- CALL\n, [a]]b], \"q\"");
    }

    @Test
    void acceptsTheBasicStatementsOfEachKind() {
        assertThat(student("SELECT TOP 2 [name] FROM emp ORDER BY id;", SqlKind.QUERY).statements())
                .containsExactly("SELECT TOP 2 [name] FROM emp ORDER BY id");
        assertThat(student("WITH x AS (SELECT 1 AS a) SELECT a FROM x", SqlKind.QUERY).statements()).hasSize(1);
        assertThat(student("UPDATE emp SET salary = 1 WHERE id = 2; DELETE FROM emp WHERE id = 3",
                SqlKind.DML).statements()).hasSize(2);
        assertThat(student("CREATE TABLE t (id INT IDENTITY(1,1) PRIMARY KEY, n NVARCHAR(10) DEFAULT 'x');"
                + " CREATE UNIQUE INDEX ix ON t(n); ALTER TABLE t ADD c INT; DROP TABLE t; INSERT INTO t VALUES (1)",
                SqlKind.DDL).statements()).hasSize(5);
    }

    @Test
    void ignoresEmptyStatementsAndCommentsWhenCounting() {
        assertThat(student(";; SELECT 1;; -- only a comment\n;", SqlKind.QUERY).statements())
                .containsExactly("SELECT 1");
    }

    @Test
    void rewritesDistinctTopOutsideLiteralsOnly() {
        assertThat(student("SELECT DISTINCT TOP (2) dept FROM emp", SqlKind.QUERY).statements())
                .containsExactly("SELECT TOP 2 DISTINCT dept FROM emp");
        assertThat(student("SELECT 'DISTINCT TOP 3' AS t", SqlKind.QUERY).statements())
                .containsExactly("SELECT 'DISTINCT TOP 3' AS t");
    }

    @Test
    void writesTheSchemaQualifiersTheWayTheEngineNamesThem() {
        assertThat(student("SELECT * FROM dbo.emp e JOIN [Dbo].[dept] d ON 1 = 1 WHERE e.dbo = 'dbo.x'",
                SqlKind.QUERY).statements())
                .containsExactly("SELECT * FROM DBO.emp e JOIN DBO.[dept] d ON 1 = 1 WHERE e.dbo = 'dbo.x'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "INSERT INTO t VALUES (1)",
            "UPDATE t SET a = 1",
            "DELETE FROM t",
            "CREATE TABLE t (a INT)",
            "DROP TABLE t",
            "SELECT 1; INSERT INTO t VALUES (1)",
            "WITH x AS (SELECT 1 a) DELETE FROM t",
            "SET MODE Regular",
            "CALL 1 + 1",
            "EXEC sp_help",
            "DECLARE @x INT",
            "GO"})
    void aQueryExerciseOnlyRunsReadStatements(String script) {
        assertThatThrownBy(() -> student(script, SqlKind.QUERY)).isInstanceOf(SqlPolicyViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CREATE ALIAS EVIL AS 'int f() { return 1; }'",
            "CREATE TRIGGER t BEFORE INSERT ON emp CALL 'x'",
            "CREATE USER x PASSWORD 'a'",
            "CREATE SCHEMA s",
            "CREATE VIEW v AS SELECT 1",
            "CREATE LINKED TABLE t ('a','b','c','d','e')",
            "CREATE TABLE t (a INT) ENGINE \"org.Evil\"",
            "ALTER USER sa SET PASSWORD 'x'",
            "ALTER SCHEMA s RENAME TO t",
            "DROP ALL OBJECTS",
            "DROP SCHEMA public",
            "TRUNCATE TABLE t",
            "GRANT ALL TO sa",
            "RUNSCRIPT FROM 'x.sql'",
            "SCRIPT",
            "SHUTDOWN",
            "SELECT * FROM CSVREAD('x.csv')",
            "SELECT FILE_READ('pom.xml')",
            "SELECT * FROM LINK_SCHEMA('a','b','c','d','e','f')",
            "SELECT [CSVREAD]('x')",
            "SELECT \"FILE_READ\"('x')",
            "SELECT H2VERSION()",
            "SELECT DATABASE_PATH()",
            "SELECT * FROM INFORMATION_SCHEMA.USERS",
            "SELECT * FROM sys.tables",
            "SELECT REGEXP_REPLACE('a', '(a+)+', 'b')",
            "SELECT * FROM FT_SEARCH('a', 0, 0)"})
    void rejectsTheDangerousStatementsAndFunctionsOfTheEngine(String script) {
        assertThatThrownBy(() -> student(script, SqlKind.DDL)).isInstanceOf(SqlPolicyViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT 1 /* hidden ",
            "SELECT 'open",
            "SELECT [open",
            "SELECT $$ CALL $$",
            "SELECT @x",
            "SELECT ?",
            "SELECT {fn NOW()}",
            "SELECT 1 \\ 2",
            "SELECT 1",
            "SELECT 1\u0000"})
    void rejectsCharactersAndLiteralsItCanNotClassify(String script) {
        assertThatThrownBy(() -> student(script, SqlKind.QUERY)).isInstanceOf(SqlPolicyViolationException.class);
    }

    @Test
    void doesNotBlockForbiddenWordsThatAreOnlyTextOrComments() {
        assertThat(student("SELECT 'CALL CSVREAD FILE_READ' AS t /* DROP ALL OBJECTS */ -- SHUTDOWN\n", SqlKind.QUERY)
                .statements()).hasSize(1);
    }

    @Test
    void limitsTheSizeOfTheScript() {
        assertThatThrownBy(() -> student("SELECT '" + "a".repeat(1001) + "'", SqlKind.QUERY))
                .hasMessageContaining("text literal is longer");
        assertThatThrownBy(() -> student("SELECT 1;".repeat(21), SqlKind.QUERY)).hasMessageContaining("statements");
        assertThatThrownBy(() -> student("SELECT 1 -- " + "x".repeat(10_000), SqlKind.QUERY))
                .hasMessageContaining("longer than");
        assertThatThrownBy(() -> student("SELECT " + "(".repeat(9) + "1" + ")".repeat(9), SqlKind.QUERY))
                .hasMessageContaining("nests parentheses");
        assertThatThrownBy(() -> student("SELECT 1 WHERE a LIKE '%a%a%a%a%a%b'", SqlKind.QUERY))
                .hasMessageContaining("wildcards");
        assertThatThrownBy(() -> student("  ", SqlKind.QUERY)).hasMessageContaining("empty");
    }

    @Test
    void boundsTheFunctionsThatBuildBigValues() {
        assertThat(student("SELECT REPEAT('ab', 500), 1", SqlKind.QUERY).statements()).hasSize(1);
        assertThatThrownBy(() -> student("SELECT REPEAT('a', 1000000000)", SqlKind.QUERY))
                .hasMessageContaining("REPEAT");
        assertThatThrownBy(() -> student("SELECT SPACE(2000000000)", SqlKind.QUERY)).hasMessageContaining("SPACE");
        assertThatThrownBy(() -> student("SELECT REPEAT('a', n) FROM t", SqlKind.QUERY))
                .hasMessageContaining("must be a number");
        assertThatThrownBy(() -> student("SELECT REPEAT(REPEAT('a', 1000), 1000)", SqlKind.QUERY))
                .hasMessageContaining("only one");
        assertThatThrownBy(() -> student("SELECT * FROM SYSTEM_RANGE(1, 100000000)", SqlKind.QUERY))
                .hasMessageContaining("SYSTEM_RANGE");
        assertThat(student("SELECT * FROM SYSTEM_RANGE(1, 100)", SqlKind.QUERY).statements()).hasSize(1);
    }

    @Test
    void ilikeFollowsTheLiteralPatternRuleOfLike() {
        assertThat(student("SELECT name FROM emp WHERE name ILIKE 'a%' OR name NOT ILIKE N'%b'", SqlKind.QUERY)
                .statements()).hasSize(1);
        assertThatThrownBy(() -> student("SELECT name FROM emp WHERE name ILIKE name", SqlKind.QUERY))
                .hasMessage("The pattern of ILIKE must be a text literal");
        assertThatThrownBy(() -> student("SELECT name FROM emp WHERE name ILIKE '%a' || name", SqlKind.QUERY))
                .hasMessage("The pattern of ILIKE must be a text literal");
    }

    @Test
    void quotedNamesOfTheBoundedFunctionsAreBoundedLikeTheBareWords() {
        assertThat(student("SELECT [REPEAT]('ab', 500) FROM emp", SqlKind.QUERY).statements()).hasSize(1);
        assertThatThrownBy(() -> student("SELECT [REPEAT]('a', 1001) FROM emp", SqlKind.QUERY))
                .hasMessageContaining("can not be greater than 1000");
        assertThatThrownBy(() -> student("SELECT \"SPACE\"(10), [LPAD](name, 10, '*') FROM emp", SqlKind.QUERY))
                .hasMessageContaining("only one");
        assertThatThrownBy(() -> student("SELECT * FROM [SYSTEM_RANGE](1, n)", SqlKind.QUERY))
                .hasMessageContaining("must be a number written in the script");
    }

    @Test
    void replaceCanNotMultiplyATextBeyondTheRepeatCount() {
        assertThat(student("SELECT REPLACE(REPLACE(phone, '-', ''), ' ', ''), REPLACE(name, 'a'),"
                + " REPLACE(name, 'a', N'bc') FROM emp", SqlKind.QUERY).statements()).hasSize(1);
        assertThat(student("SELECT REPLACE(REPLACE(REPLACE(name, 'a', '" + "x".repeat(10) + "'), 'b', '"
                + "x".repeat(10) + "'), 'c', '" + "x".repeat(10) + "') FROM emp", SqlKind.QUERY).statements())
                .hasSize(1);
        assertThatThrownBy(() -> student("SELECT REPLACE(name, 'a', name) FROM emp", SqlKind.QUERY))
                .hasMessage("The replacement of REPLACE must be a text literal");
        assertThatThrownBy(() -> student("SELECT [REPLACE](name, 'a', UPPER(name)) FROM emp", SqlKind.QUERY))
                .hasMessage("The replacement of REPLACE must be a text literal");
        assertThatThrownBy(() -> student("SELECT REPLACE(REPLACE(REPLACE(name, 'a', '" + "x".repeat(11) + "'), 'a', '"
                + "x".repeat(11) + "'), 'a', '" + "x".repeat(11) + "') FROM emp", SqlKind.QUERY))
                .hasMessageContaining("1000 times longer");
        assertThatThrownBy(() -> student("SELECT REPLACE(REPEAT('ab', 500), 'a', 'xyz') FROM emp", SqlKind.QUERY))
                .hasMessageContaining("1000 times longer");
    }

    @Test
    void rejectsRecursiveCommonTableExpressions() {
        assertThatThrownBy(() -> student(
                "WITH t(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t) SELECT n FROM t", SqlKind.QUERY))
                .hasMessageContaining("Recursive");
        assertThatThrownBy(() -> student(
                "WITH RECURSIVE t(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM t) SELECT n FROM t", SqlKind.QUERY))
                .isInstanceOf(SqlPolicyViolationException.class);
        assertThat(student("WITH a AS (SELECT 1 x), b AS (SELECT x FROM a) SELECT x FROM b", SqlKind.QUERY)
                .statements()).hasSize(1);
    }

    @Test
    void theReferenceAndTheVerificationQueryMayReadTheCatalogButTheStudentMayNot() {
        assertThat(SqlPolicy.checkVerifyQuery("SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS", LIMITS)
                .statements()).hasSize(1);
        assertThatThrownBy(() -> SqlPolicy.checkVerifyQuery("SELECT 1; SELECT 2", LIMITS))
                .hasMessageContaining("Exactly one");
        assertThatThrownBy(() -> SqlPolicy.checkVerifyQuery("DELETE FROM t", LIMITS))
                .isInstanceOf(SqlPolicyViolationException.class);
        assertThat(SqlPolicy.checkReference("SELECT * FROM INFORMATION_SCHEMA.TABLES", SqlKind.QUERY, LIMITS)
                .statements()).hasSize(1);
    }

    @Test
    void setupScriptsOnlyDefineAndFillTables() {
        assertThat(SqlPolicy.checkSetup("CREATE TABLE t (a INT); INSERT INTO t VALUES (1), (2)", SqlLimits.setup())
                .statements()).hasSize(2);
        assertThatThrownBy(() -> SqlPolicy.checkSetup("SELECT 1", SqlLimits.setup()))
                .isInstanceOf(SqlPolicyViolationException.class);
        assertThatThrownBy(() -> SqlPolicy.checkSetup("CREATE ALIAS X AS 'int f(){return 1;}'", SqlLimits.setup()))
                .isInstanceOf(SqlPolicyViolationException.class);
    }

    @Test
    void fingerprintHidesTheScriptButIsStable() {
        SqlScript first = student("SELECT 1", SqlKind.QUERY);

        assertThat(first.fingerprint()).hasSize(12).isEqualTo(student("SELECT 1", SqlKind.QUERY).fingerprint())
                .isNotEqualTo(student("SELECT 2", SqlKind.QUERY).fingerprint());
        assertThat(first.lastStatement()).isEqualTo("SELECT 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT COUNT(*), SUM(salary), AVG(salary), MIN(salary), MAX(salary) FROM emp",
        "SELECT UPPER(name), LOWER(name), LEN(name), LENGTH(name), SUBSTRING(name, 1, 2), TRIM(name) FROM emp",
        "SELECT CONCAT(name, '-', id), REPLACE(name, 'a', 'b'), LPAD(name, 10, '*') FROM emp",
        "SELECT ROUND(salary * 1.1, 1), ABS(-1), MOD(5, 2), CEILING(1.2), FLOOR(1.8) FROM emp",
        "SELECT GETDATE(), NOW(), DATEADD(day, 5, hired), DATEDIFF(day, hired, '2024-01-01') FROM emp",
        "SELECT COALESCE(bonus, 0), NULLIF(bonus, 0), ISNULL(bonus, 0), CAST(id AS VARCHAR(10)) FROM emp",
        "SELECT CONVERT(VARCHAR(10), id), CONVERT(DECIMAL(10, 2), salary) FROM emp",
        "SELECT CAST(id AS DECIMAL(10, 2)), CAST(name AS CHARACTER(10)), CAST(id AS NUMERIC(5, 0)) FROM emp",
        "SELECT name AS n, salary AS s FROM emp e WHERE e.id IN (SELECT id AS i FROM emp)",
        "SELECT name, ROW_NUMBER() OVER (PARTITION BY dept ORDER BY salary DESC) FROM emp",
        "SELECT e.name FROM emp e WHERE e.id IN (SELECT id FROM emp) AND EXISTS (SELECT 1 FROM emp)",
        "WITH t (a, b) AS (SELECT 1, 2), u AS (SELECT 3) SELECT a FROM t, u",
        "SELECT * FROM dbo.emp e JOIN dept d ON (d.id = e.dept_id) WHERE (e.id > 1 OR e.id < 0)",
        "SELECT x FROM SYSTEM_RANGE(1, 10)"})
    void acceptsEveryFunctionOfTheListAndThePlacesWhereANameIsFollowedByAParenthesis(String script) {
        assertThat(student(script, SqlKind.QUERY).statements()).hasSize(1);
    }

    @Test
    void acceptsTheObjectNamesOfDefinitionsAndInserts() {
        assertThat(student("CREATE TABLE dbo.project (id INT IDENTITY(1,1) PRIMARY KEY, name NVARCHAR(100) NOT NULL,"
                + " budget DECIMAL(12,2) DEFAULT 0, created DATETIME DEFAULT GETDATE(), dept_id INT,"
                + " FOREIGN KEY (dept_id) REFERENCES department(id), CHECK (budget >= 0))", SqlKind.DDL)
                .statements()).hasSize(1);
        assertThat(student("INSERT INTO dbo.project (name, budget) VALUES ('a', 1); INSERT project (name) VALUES ('b');"
                + " CREATE INDEX ix ON project (name); ALTER TABLE project ADD CONSTRAINT ck CHECK (budget > 0)",
                SqlKind.DDL).statements()).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "CREATE TABLE t (a INT, c INT AS ROUND(a * 2))",
        "CREATE TABLE t (a VARCHAR(10), c VARCHAR(10) AS UPPER(a))",
        "CREATE TABLE t (a INT, c VARCHAR(20) AS CONCAT('id-', a))"})
    void acceptsAComputedColumnThatCallsAListedFunctionAfterAs(String script) {
        assertThat(student(script, SqlKind.DDL).statements()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT CAST(id AS INT(10)), CAST(id AS INTEGER(10)), CAST(id AS BIGINT(19)) FROM emp",
        "SELECT CAST(id AS SMALLINT(5)), CAST(id AS TINYINT(3)), CAST(id AS BIT(1)) FROM emp",
        "SELECT CAST(name AS CLOB(100)), CAST(name AS BLOB(100)) FROM emp"})
    void acceptsTheIntegerAndLargeObjectTypesWithALengthAfterAs(String script) {
        assertThat(student(script, SqlKind.QUERY).statements()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT HASH('SHA-256', 'a', 2147483647)",
        "SELECT hAsH('SHA-256', 'a', 2147483647)",
        "SELECT \"HASH\"('SHA-256', 'a', 2147483647)",
        "SELECT [HASH]('SHA-256', 'a', 2147483647)",
        "SELECT ENCRYPT('AES', '0123456789abcdef0123456789abcdef', '00112233445566778899aabbccddeeff')",
        "SELECT DECRYPT('AES', '0123456789abcdef0123456789abcdef', '00112233445566778899aabbccddeeff')",
        "SELECT SECURE_RAND(1000000000)",
        "SELECT RANDOM_UUID()",
        "SELECT * FROM TABLE(a INT = (1, 2))",
        "SELECT a FROM emp e JOIN dept d ON HASH('SHA-256', 'a', 2147483647) = d.id",
        "SELECT 1 WHERE EXISTS (SELECT HASH('SHA-256', 'a', 2147483647))",
        "SELECT HASH ('SHA-256', 'a', 2147483647)",
        "SELECT dbo.HASH('SHA-256', 'a', 2147483647)"})
    void refusesAnyFunctionOutsideTheList(String script) {
        assertThatThrownBy(() -> student(script, SqlKind.QUERY)).isInstanceOf(SqlPolicyViolationException.class)
                .satisfies(refused -> assertThat(((SqlPolicyViolationException) refused).error().code())
                        .isEqualTo(SqlErrorCode.STATEMENT_NOT_ALLOWED));
    }

    @Test
    void anInsertOrADefinitionCanNotHideACallInTheNameOfTheirObject() {
        assertThatThrownBy(() -> student("INSERT INTO t (a) VALUES (HASH('SHA-256', 'a', 2147483647))", SqlKind.DML))
                .isInstanceOf(SqlPolicyViolationException.class);
        assertThatThrownBy(() -> student("CREATE TABLE t (a INT DEFAULT HASH('SHA-256', 'a', 2147483647))",
                SqlKind.DDL)).isInstanceOf(SqlPolicyViolationException.class);
        assertThatThrownBy(() -> student("WITH c AS (SELECT HASH('SHA-256', 'a', 2147483647)) SELECT * FROM c",
                SqlKind.QUERY)).isInstanceOf(SqlPolicyViolationException.class);
    }

    @Test
    void theSetupAndTheReferenceAreHeldToTheSameList() {
        assertThatThrownBy(() -> SqlPolicy.checkSetup("CREATE TABLE t (a INT DEFAULT HASH('SHA-256', 'a', 1))",
                SqlLimits.setup())).isInstanceOf(SqlPolicyViolationException.class);
        assertThatThrownBy(() -> SqlPolicy.checkReference("SELECT HASH('SHA-256', 'a', 1)", SqlKind.QUERY, LIMITS))
                .isInstanceOf(SqlPolicyViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT U&\"CSV\0052EAD\"('x')",
        "SELECT u&'\0041'",
        "SELECT U&\"a\" FROM emp",
        "SELECT 'a' UESCAPE '!'",
        "SELECT * FROM U&\"INFORMATION\005FSCHEMA\".USERS"})
    void refusesUnicodeEscapesInNamesAndText(String script) {
        assertThatThrownBy(() -> student(script, SqlKind.QUERY)).isInstanceOf(SqlPolicyViolationException.class);
    }

    @Test
    void aColumnCalledUIsNotAUnicodeEscape() {
        assertThat(student("SELECT u & 1, u&2 FROM emp", SqlKind.QUERY).statements()).hasSize(1);
    }

    @Test
    void refusesNumbersWithAHugeExponent() {
        assertThat(student("SELECT 1e100, 1.5E+10, 0xBEEF", SqlKind.QUERY).statements()).hasSize(1);
        assertThatThrownBy(() -> student("SELECT CAST(1e9999999 AS NUMERIC(100000, 0))", SqlKind.QUERY))
                .isInstanceOf(SqlPolicyViolationException.class);
        assertThatThrownBy(() -> student("SELECT 1e101", SqlKind.QUERY))
                .isInstanceOf(SqlPolicyViolationException.class);
    }
}
