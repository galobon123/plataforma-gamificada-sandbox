package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Token-level rewrites that bring the few T-SQL forms the engine writes
 * differently to the form it accepts. It works on tokens, so text inside
 * literals and comments is never touched.
 *
 * <p>Today it rewrites {@code SELECT DISTINCT TOP n} into
 * {@code SELECT TOP n DISTINCT}, the only order the engine parses, and writes the schema qualifiers
 * {@code dbo.} and {@code INFORMATION_SCHEMA.} as the engine names them.
 */
@SuppressWarnings("PMD.CommentSize")
public final class SqlDialectRewriter {

    /**
     * Schemas the engine looks up respecting case.
     */
    private static final Set<String> SCHEMAS = Set.of("DBO", "INFORMATION_SCHEMA");

    private SqlDialectRewriter() {
    }

    /**
     * Rewrites the statement tokens.
     * @param tokens the tokens of one statement, blanks included
     * @return the same tokens with the known T-SQL forms replaced
     */
    public static List<SqlToken> rewrite(List<SqlToken> tokens) {
        List<SqlToken> result = new ArrayList<>(tokens.size());
        int index = 0;
        while (index < tokens.size()) {
            int topIndex = distinctTopAt(tokens, index);
            if (topIndex < 0) {
                result.add(qualifierAt(tokens, index));
                index++;
                continue;
            }
            int argumentEnd = topArgumentEnd(tokens, topIndex);
            if (argumentEnd < 0) {
                result.add(tokens.get(index));
                index++;
                continue;
            }
            result.add(new SqlToken(SqlToken.Type.WORD, "TOP"));
            result.add(new SqlToken(SqlToken.Type.WHITESPACE, " "));
            tokens.subList(topIndex + 1, argumentEnd + 1).stream().filter(t -> t.type() == SqlToken.Type.NUMBER)
                    .forEach(result::add);
            result.add(new SqlToken(SqlToken.Type.WHITESPACE, " "));
            result.add(new SqlToken(SqlToken.Type.WORD, "DISTINCT"));
            index = argumentEnd + 1;
        }
        return result;
    }

    // The engine looks schema names up respecting case, unlike the other identifiers: the exercise
    // lives in DBO, so dbo., [dbo]. and the catalog schema are written the way the engine names them.
    private static SqlToken qualifierAt(List<SqlToken> tokens, int index) {
        SqlToken token = tokens.get(index);
        String name = token.name();
        if (name == null || !SCHEMAS.contains(name)) {
            return token;
        }
        int next = nextSignificant(tokens, index + 1);
        return next >= 0 && tokens.get(next).isSymbol(".") ? new SqlToken(SqlToken.Type.WORD, name) : token;
    }

    // Index of the TOP that directly follows the DISTINCT at the given index.
    private static int distinctTopAt(List<SqlToken> tokens, int index) {
        if (!tokens.get(index).isWord("DISTINCT")) {
            return -1;
        }
        int next = nextSignificant(tokens, index + 1);
        return next >= 0 && tokens.get(next).isWord("TOP") ? next : -1;
    }

    // Index of the last token of the argument of a TOP: a number or a number in parentheses.
    private static int topArgumentEnd(List<SqlToken> tokens, int topIndex) {
        int first = nextSignificant(tokens, topIndex + 1);
        if (first < 0) {
            return -1;
        }
        if (tokens.get(first).type() == SqlToken.Type.NUMBER) {
            return first;
        }
        if (!tokens.get(first).isSymbol("(")) {
            return -1;
        }
        int number = nextSignificant(tokens, first + 1);
        int close = number < 0 ? -1 : nextSignificant(tokens, number + 1);
        boolean wellFormed = number >= 0 && close >= 0 && tokens.get(number).type() == SqlToken.Type.NUMBER
                && tokens.get(close).isSymbol(")");
        return wellFormed ? close : -1;
    }

    private static int nextSignificant(List<SqlToken> tokens, int from) {
        for (int index = from; index < tokens.size(); index++) {
            if (tokens.get(index).isSignificant()) {
                return index;
            }
        }
        return -1;
    }
}
