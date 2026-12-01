package ar.edu.utn.frc.tup.p4.sql.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SqlDialectRewriterTest {

    private static String rewrite(String sql) {
        StringBuilder out = new StringBuilder();
        SqlDialectRewriter.rewrite(SqlTokenizer.tokenize(sql)).forEach(t -> out.append(t.text()));
        return out.toString();
    }

    @Test
    void swapsDistinctTopIntoTheOrderTheEngineParses() {
        assertThat(rewrite("SELECT DISTINCT TOP 5 name FROM t")).isEqualTo("SELECT TOP 5 DISTINCT name FROM t");
    }

    @Test
    void acceptsTheTopArgumentBetweenParentheses() {
        assertThat(rewrite("SELECT DISTINCT TOP (3) name FROM t")).isEqualTo("SELECT TOP 3 DISTINCT name FROM t");
    }

    @Test
    void isCaseInsensitiveOnTheKeywords() {
        assertThat(rewrite("select distinct top 2 a from t")).containsIgnoringCase("TOP 2 DISTINCT");
    }

    @Test
    void leavesDistinctWithoutTopUntouched() {
        assertThat(rewrite("SELECT DISTINCT name FROM t")).isEqualTo("SELECT DISTINCT name FROM t");
    }

    @Test
    void leavesATopWhoseArgumentIsNotANumberUntouched() {
        assertThat(rewrite("SELECT DISTINCT TOP x name FROM t")).isEqualTo("SELECT DISTINCT TOP x name FROM t");
    }

    @Test
    void leavesAnUnclosedTopParenthesisUntouched() {
        assertThat(rewrite("SELECT DISTINCT TOP (3 name FROM t")).isEqualTo("SELECT DISTINCT TOP (3 name FROM t");
    }

    @Test
    void neverTouchesTextInsideLiteralsOrComments() {
        String sql = "SELECT 'DISTINCT TOP 5 x' /* DISTINCT TOP 1 */ FROM t";

        assertThat(rewrite(sql)).isEqualTo(sql);
    }

    @Test
    void rewritesSchemaQualifiersToTheNameTheEngineUses() {
        assertThat(rewrite("SELECT * FROM dbo.t")).isEqualTo("SELECT * FROM DBO.t");
        assertThat(rewrite("SELECT * FROM information_schema.tables")).contains("INFORMATION_SCHEMA.");
    }

    @Test
    void aSchemaNameThatIsNotAQualifierIsLeftAlone() {
        assertThat(rewrite("SELECT dbo FROM t")).isEqualTo("SELECT dbo FROM t");
    }

    @Test
    void keepsEveryTokenOfAnEmptyOrUnaffectedStatement() {
        assertThat(SqlDialectRewriter.rewrite(List.of())).isEmpty();
        assertThat(rewrite("SELECT 1")).isEqualTo("SELECT 1");
    }
}
