package ar.edu.utn.frc.tup.p4.sql.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class SqlFunctionsTest {

    private static List<SqlToken> significant(String sql) {
        return SqlTokenizer.tokenize(sql).stream().filter(SqlToken::isSignificant).toList();
    }

    private static int firstUnlisted(String sql) {
        return SqlFunctions.firstUnlisted(significant(sql));
    }

    @Test
    void listedFunctionsAreAccepted() {
        assertThat(firstUnlisted("SELECT COUNT(*), UPPER(name), ROUND(x, 2) FROM t")).isEqualTo(-1);
    }

    @Test
    void anUnlistedFunctionIsReportedAtItsNameToken() {
        List<SqlToken> tokens = significant("SELECT HASH(x) FROM t");

        assertThat(tokens.get(SqlFunctions.firstUnlisted(tokens)).text()).isEqualTo("HASH");
    }

    @Test
    void aNameWithoutAParenthesisIsNotACall() {
        assertThat(firstUnlisted("SELECT hash FROM t")).isEqualTo(-1);
    }

    @Test
    void theNameIsMatchedIgnoringCase() {
        assertThat(firstUnlisted("select count(*) from t")).isEqualTo(-1);
    }

    @Test
    void keywordsAndTypesFollowedByAParenthesisAreNotCalls() {
        assertThat(firstUnlisted("SELECT * FROM t WHERE id IN (1, 2) AND EXISTS (SELECT 1)")).isEqualTo(-1);
        assertThat(firstUnlisted("CREATE TABLE t (a VARCHAR(10), b DECIMAL(10, 2))")).isEqualTo(-1);
    }

    @Test
    void theTableOfAnInsertIsNotACallEvenWhenQualified() {
        assertThat(firstUnlisted("INSERT INTO dbo.items (a, b) VALUES (1, 2)")).isEqualTo(-1);
        assertThat(firstUnlisted("INSERT items (a) VALUES (1)")).isEqualTo(-1);
    }

    @Test
    void theTableOfACreateIndexIsNotACall() {
        assertThat(firstUnlisted("CREATE UNIQUE INDEX ix ON items (a)")).isEqualTo(-1);
    }

    @Test
    void theTargetOfAReferencesIsNotACall() {
        assertThat(firstUnlisted("CREATE TABLE c (p INT REFERENCES parent(id))")).isEqualTo(-1);
    }

    @Test
    void commonTableExpressionNamesAreNotCalls() {
        assertThat(firstUnlisted("WITH a (x) AS (SELECT 1), b AS (SELECT 2) SELECT * FROM a, b")).isEqualTo(-1);
    }

    @Test
    void anUnlistedCallInsideACteBodyIsStillCaught() {
        assertThat(firstUnlisted("WITH a AS (SELECT HASH(x) FROM t) SELECT * FROM a")).isNotEqualTo(-1);
    }

    @Test
    void aFunctionHiddenInTheValuesOfAnInsertIsCaught() {
        assertThat(firstUnlisted("INSERT INTO t (a) VALUES (HASH(1))")).isNotEqualTo(-1);
    }

    @Test
    void theAllowedSetIsUpperCaseAndCoversTheBoundedRowGenerators() {
        assertThat(SqlFunctions.allowed()).contains("SYSTEM_RANGE", "GENERATE_SERIES", "COUNT")
                .allMatch(name -> name.equals(name.toUpperCase(Locale.ROOT)));
    }
}
