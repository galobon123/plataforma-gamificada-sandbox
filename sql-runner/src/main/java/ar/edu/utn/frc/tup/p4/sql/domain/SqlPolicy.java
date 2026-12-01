package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Decides, before anything runs, whether a script may reach the engine. It
 * reads tokens (see {@link SqlTokenizer}), so keywords inside literals and
 * comments are not code and code can not hide in them.
 *
 * <p>Four things are checked: the statements are on the white list of the
 * exercise kind; no dangerous statement, function or schema of the engine
 * appears anywhere; the script is small (length, statements, literals,
 * nesting); and the few functions that can allocate unbounded memory take
 * bounded literal arguments. The engine runs the script with a user without
 * admin rights as well, so this policy is the first of two walls, not the only one.
 */
@SuppressWarnings({"PMD.GodClass", "PMD.CognitiveComplexity", "PMD.AvoidInstantiatingObjectsInLoops",
        "PMD.CommentSize", "PMD.AvoidLiteralsInIfCondition", "PMD.AvoidDuplicateLiterals",
        "PMD.PreserveStackTrace"})
public final class SqlPolicy {

    /**
     * Characters of a token shown in a message.
     */
    private static final int PREVIEW_CHARS = 20;

    /**
     * Largest exponent of a number written in the script.
     */
    private static final int MAX_EXPONENT = 100;

    /**
     * Digits of the largest exponent, so that an exponent is parsed only when it is short.
     */
    private static final int MAX_EXPONENT_DIGITS = 3;

    /**
     * Statements a query exercise may run.
     */
    private static final Set<String> QUERY_VERBS = Set.of("SELECT", "WITH");

    /**
     * Statements a data exercise may run.
     */
    private static final Set<String> DML_VERBS = Set.of("SELECT", "WITH", "INSERT", "UPDATE", "DELETE");

    /**
     * Statements a definition exercise may run.
     */
    private static final Set<String> DDL_VERBS = Set.of("SELECT", "WITH", "INSERT", "UPDATE", "DELETE",
            "CREATE", "ALTER", "DROP");

    /**
     * Statements the professor's schema and seed may run.
     */
    private static final Set<String> SETUP_VERBS = Set.of("CREATE", "ALTER", "INSERT");

    /**
     * Statements that may follow a WITH list.
     */
    private static final Set<String> WITH_TARGETS = Set.of("SELECT", "INSERT", "UPDATE", "DELETE");

    /**
     * Words that name a dangerous statement, function, clause or type of the engine, wherever they appear.
     */
    private static final Set<String> FORBIDDEN_WORDS = Set.of(
            "CALL", "EXEC", "EXECUTE", "DECLARE", "WAITFOR", "RUNSCRIPT", "SHUTDOWN", "RECURSIVE", "JAVA_OBJECT",
            "CSVREAD", "CSVWRITE", "FILE_READ", "FILE_WRITE", "LINK_SCHEMA", "DATABASE_PATH", "H2VERSION",
            "DISK_SPACE_USED", "SESSION_ID", "MEMORY_USED", "MEMORY_FREE", "LOCK_MODE", "LOCK_TIMEOUT",
            "REGEXP_LIKE", "REGEXP_REPLACE", "REGEXP_SUBSTR", "REGEXP", "RLIKE");

    /**
     * Prefixes of whole families of dangerous functions.
     */
    private static final List<String> FORBIDDEN_PREFIXES = List.of("FT_", "FTL_", "H2_", "XP_", "SP_");

    /**
     * Schemas that expose the internals of the engine.
     */
    private static final Set<String> CATALOG_SCHEMAS = Set.of("INFORMATION_SCHEMA", "SYS", "PG_CATALOG");

    /**
     * Functions whose count argument must be a small literal, with the position of that argument.
     */
    private static final List<String> REPEAT_FUNCTIONS = List.of("SPACE", "REPEAT", "REPLICATE", "LPAD", "RPAD");

    /**
     * Function that multiplies a text by the length of its replacement.
     */
    private static final String REPLACE = "REPLACE";

    /**
     * Position of the replacement among the arguments of REPLACE.
     */
    private static final int REPLACEMENT_POSITION = 2;

    /**
     * Functions that generate rows from a range.
     */
    private static final Set<String> RANGE_FUNCTIONS = Set.of("SYSTEM_RANGE", "GENERATE_SERIES");

    // Rules of a kind of script; the kind is null for the scripts of the professor that no exercise kind frames.
    private record Rules(Set<String> verbs, boolean catalogAllowed, boolean singleStatement, SqlKind kind) {
    }

    private SqlPolicy() {
    }

    /**
     * Checks the script a student wrote.
     * @param script the script text
     * @param kind the kind of the exercise
     * @param limits the size limits
     * @return the script, ready to run
     * @throws SqlPolicyViolationException when the script breaks a rule
     */
    public static SqlScript checkStudent(String script, SqlKind kind, SqlLimits limits) {
        return check(script, new Rules(verbsOf(kind), false, false, kind), limits);
    }

    /**
     * Checks the reference script of an exercise, written by the professor: the
     * same statements as the student, but it may read the catalog.
     * @param script the script text
     * @param kind the kind of the exercise
     * @param limits the size limits
     * @return the script, ready to run
     * @throws SqlPolicyViolationException when the script breaks a rule
     */
    public static SqlScript checkReference(String script, SqlKind kind, SqlLimits limits) {
        return check(script, new Rules(verbsOf(kind), true, false, kind), limits);
    }

    /**
     * Checks the verification query that reads the final state of an exercise.
     * @param query the query text
     * @param limits the size limits
     * @return the query, ready to run
     * @throws SqlPolicyViolationException when the query breaks a rule
     */
    public static SqlScript checkVerifyQuery(String query, SqlLimits limits) {
        return check(query, new Rules(QUERY_VERBS, true, true, null), limits);
    }

    /**
     * Checks the schema or the seed of a dataset.
     * @param script the script text
     * @param limits the size limits
     * @return the script, ready to run
     * @throws SqlPolicyViolationException when the script breaks a rule
     */
    public static SqlScript checkSetup(String script, SqlLimits limits) {
        return check(script, new Rules(SETUP_VERBS, false, false, null), limits);
    }

    private static Set<String> verbsOf(SqlKind kind) {
        return switch (kind) {
            case QUERY -> QUERY_VERBS;
            case DML -> DML_VERBS;
            case DDL -> DDL_VERBS;
        };
    }

    private static SqlScript check(String script, Rules rules, SqlLimits limits) {
        if (script == null || script.isBlank()) {
            throw new SqlPolicyViolationException("The script is empty", SqlError.of(SqlErrorCode.EMPTY_SCRIPT), null);
        }
        if (script.length() > limits.maxScriptChars()) {
            throw new SqlPolicyViolationException("The script is longer than " + limits.maxScriptChars()
                    + " characters", new SqlError(SqlErrorCode.SCRIPT_TOO_LONG,
                            Map.of("max", limits.maxScriptChars()), null), null);
        }
        List<SqlToken> all = SqlTokenizer.tokenize(script);
        List<List<SqlToken>> statements = split(all);
        if (statements.isEmpty()) {
            throw new SqlPolicyViolationException("The script has no statements",
                    SqlError.of(SqlErrorCode.EMPTY_SCRIPT), null);
        }
        int maxStatements = rules.singleStatement() ? 1 : limits.maxStatements();
        if (statements.size() > maxStatements) {
            throw new SqlPolicyViolationException(rules.singleStatement() ? "Exactly one statement is expected"
                    : "The script has more than " + limits.maxStatements() + " statements",
                    new SqlError(SqlErrorCode.TOO_MANY_STATEMENTS, Map.of("max", maxStatements), null), null);
        }
        Map<SqlToken, Integer> offsets = offsetsOf(all);
        List<String> texts = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        List<Boolean> verbatim = new ArrayList<>();
        for (List<SqlToken> statement : statements) {
            try {
                checkStatement(statement.stream().filter(SqlToken::isSignificant).toList(), rules, limits);
            } catch (SqlPolicyViolationException violation) {
                Integer at = violation.offending() == null ? null : offsets.get(violation.offending());
                throw at == null ? violation : violation.withPosition(SqlPosition.of(script, at));
            }
            List<SqlToken> rewritten = SqlDialectRewriter.rewrite(statement);
            texts.add(render(rewritten));
            starts.add(offsets.get(statement.stream().filter(SqlToken::isSignificant).findFirst().orElseThrow()));
            verbatim.add(rewritten.equals(statement) && !hasInnerComment(statement));
        }
        return new SqlScript(texts, script, starts, verbatim);
    }

    // Offset of every token in the script, by identity: equal tokens at different places stay apart.
    private static Map<SqlToken, Integer> offsetsOf(List<SqlToken> tokens) {
        Map<SqlToken, Integer> offsets = new IdentityHashMap<>();
        int offset = 0;
        for (SqlToken token : tokens) {
            offsets.put(token, offset);
            offset += token.text().length();
        }
        return offsets;
    }

    // A comment between the first and the last token of a statement is rendered as one blank, which
    // moves everything after it.
    private static boolean hasInnerComment(List<SqlToken> statement) {
        int first = 0;
        while (!statement.get(first).isSignificant()) {
            first++;
        }
        int last = statement.size() - 1;
        while (!statement.get(last).isSignificant()) {
            last--;
        }
        return statement.subList(first, last + 1).stream().anyMatch(token -> token.type() == SqlToken.Type.COMMENT);
    }

    // Splits the tokens at the semicolons, dropping the statements that have only blanks and comments.
    private static List<List<SqlToken>> split(List<SqlToken> tokens) {
        List<List<SqlToken>> statements = new ArrayList<>();
        List<SqlToken> current = new ArrayList<>();
        for (SqlToken token : tokens) {
            if (token.type() == SqlToken.Type.SEMICOLON) {
                addIfSignificant(statements, current);
                current = new ArrayList<>();
            } else {
                current.add(token);
            }
        }
        addIfSignificant(statements, current);
        return statements;
    }

    private static void addIfSignificant(List<List<SqlToken>> statements, List<SqlToken> tokens) {
        if (tokens.stream().anyMatch(SqlToken::isSignificant)) {
            statements.add(tokens);
        }
    }

    private static String render(List<SqlToken> tokens) {
        StringBuilder text = new StringBuilder();
        for (SqlToken token : tokens) {
            text.append(token.type() == SqlToken.Type.COMMENT ? " " : token.text());
        }
        return text.toString().strip();
    }

    private static void checkStatement(List<SqlToken> tokens, Rules rules, SqlLimits limits) {
        SqlToken first = tokens.get(0);
        String verb = first.type() == SqlToken.Type.WORD ? first.name() : null;
        checkUnsupported(tokens, verb);
        if (verb == null || !rules.verbs().contains(verb)) {
            throw notAllowed("This statement is not allowed here: " + preview(first) + ". Allowed: "
                    + String.join(", ", sorted(rules.verbs())), statementName(first, tokens), rules, first);
        }
        checkStructure(verb, tokens, rules);
        int unlisted = SqlFunctions.firstUnlisted(tokens);
        int selects = 0;
        int depth = 0;
        for (int index = 0; index < tokens.size(); index++) {
            SqlToken token = tokens.get(index);
            if (token.isSymbol("(")) {
                depth++;
                if (depth > limits.maxNesting()) {
                    throw new SqlPolicyViolationException("The statement nests parentheses deeper than "
                            + limits.maxNesting() + " levels");
                }
            } else if (token.isSymbol(")")) {
                depth--;
            } else if (token.isWord("LIKE") || token.isWord("ILIKE")) {
                requireLiteralPattern(tokens, index);
            } else if (token.isWord("SELECT")) {
                selects++;
            } else if (token.type() == SqlToken.Type.STRING) {
                checkLiteral(token, limits);
            } else if (token.type() == SqlToken.Type.NUMBER) {
                checkNumber(token);
            } else if (token.name() != null) {
                checkName(token, tokenAt(tokens, index + 1), rules);
                checkFunction(tokens, index, limits);
                if (index == unlisted) {
                    throw notAllowed("The function " + token.name() + " is not allowed", token.name(), rules,
                            token);
                }
            }
        }
        if (selects > limits.maxSelects()) {
            throw new SqlPolicyViolationException("The statement has more than " + limits.maxSelects()
                    + " SELECT keywords");
        }
        checkRepeatCalls(tokens, limits);
    }

    // The engine matches LIKE by trying every position for each % wildcard and never checks whether it
    // was cancelled, so a pattern taken from a column or built at run time could keep a thread busy for
    // hours. The pattern must be written in the script, where its wildcards are counted. ILIKE, the case
    // insensitive form the engine also accepts, backtracks the same way and follows the same rule.
    private static void requireLiteralPattern(List<SqlToken> tokens, int likeIndex) {
        SqlToken pattern = tokenAt(tokens, likeIndex + 1);
        boolean national = pattern != null && pattern.isWord("N");
        SqlToken literal = national ? tokenAt(tokens, likeIndex + 2) : pattern;
        int patternIndex = likeIndex + (national ? 2 : 1);
        SqlToken after = tokenAt(tokens, patternIndex + 1);
        boolean joined = after != null && (after.isSymbol("+") || after.isSymbol("|"));
        if (literal == null || literal.type() != SqlToken.Type.STRING || joined) {
            throw new SqlPolicyViolationException("The pattern of " + tokens.get(likeIndex).name()
                    + " must be a text literal",
                    SqlError.of(SqlErrorCode.UNKNOWN), pattern);
        }
    }

    // The name a statement is known by in a message: its verb, and the object it works on for the
    // statements that have many (CREATE VIEW, DROP INDEX).
    private static String statementName(SqlToken first, List<SqlToken> tokens) {
        String verb = first.text().toUpperCase(Locale.ROOT);
        SqlToken second = tokenAt(tokens, 1);
        boolean hasObject = second != null && second.type() == SqlToken.Type.WORD
                && ("CREATE".equals(verb) || "ALTER".equals(verb) || "DROP".equals(verb));
        String name = hasObject ? verb + " " + second.text().toUpperCase(Locale.ROOT) : verb;
        return name.length() > PREVIEW_CHARS ? name.substring(0, PREVIEW_CHARS) : name;
    }

    // A statement or function the exercise does not allow. The kind says which exercise forbids it.
    private static SqlPolicyViolationException notAllowed(String message, String statement, Rules rules,
            SqlToken at) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("statement", statement);
        if (rules.kind() != null) {
            params.put("kind", rules.kind().name());
        }
        return new SqlPolicyViolationException(message,
                new SqlError(SqlErrorCode.STATEMENT_NOT_ALLOWED, params, null), at);
    }

    // A T-SQL form that the engine does not run.
    private static SqlPolicyViolationException unsupported(String message, SqlConstruct construct, SqlToken at) {
        return new SqlPolicyViolationException(message, new SqlError(SqlErrorCode.UNSUPPORTED_SYNTAX,
                Map.of("construct", construct.name()), null), at);
    }

    // Rejects, by its tokens, each T-SQL form that the engine does not run, so the student is told that
    // the form is not supported instead of getting the syntax error of the engine. Only forms that the
    // tokens identify without doubt are here; any other failure is left to the engine.
    private static void checkUnsupported(List<SqlToken> tokens, String verb) {
        checkStatementForms(tokens, verb);
        for (int index = 0; index < tokens.size(); index++) {
            SqlToken token = tokens.get(index);
            SqlToken next = tokenAt(tokens, index + 1);
            if (token.isWord("FULL") && next != null && (next.isWord("JOIN")
                    || next.isWord("OUTER") && tokenAt(tokens, index + 2) != null
                            && tokenAt(tokens, index + 2).isWord("JOIN"))) {
                throw unsupported("FULL JOIN is not supported; combine a LEFT JOIN and a RIGHT JOIN with UNION",
                        SqlConstruct.FULL_JOIN, token);
            }
            if (token.isWord("CONSTRAINT") && tokenAt(tokens, index + 2) != null
                    && tokenAt(tokens, index + 2).isWord("DEFAULT")) {
                throw unsupported("A named DEFAULT constraint is not supported; write DEFAULT without CONSTRAINT",
                        SqlConstruct.CONSTRAINT_DEFAULT, token);
            }
            if (token.isWord("CONVERT") && isSymbolAt(tokens, index + 1, "(")
                    && argumentsOf(tokens, index + 1).size() > 2) {
                throw unsupported("CONVERT with a style is not supported; use CONVERT(type, value) or CAST",
                        SqlConstruct.CONVERT_STYLE, token);
            }
            if (token.isWord("INTO") && !isInsertTarget(tokens, index)) {
                throw unsupported("SELECT ... INTO is not supported; create the table and use INSERT ... SELECT",
                        SqlConstruct.SELECT_INTO, token);
            }
        }
    }

    // The forms that depend on the verb of the statement.
    private static void checkStatementForms(List<SqlToken> tokens, String verb) {
        SqlToken first = tokens.get(0);
        if ("EXEC".equals(verb) || "EXECUTE".equals(verb)) {
            throw unsupported("EXEC is not supported: there are no stored procedures", SqlConstruct.EXEC, first);
        }
        if ("DECLARE".equals(verb)) {
            throw unsupported("Variables are not supported: there is no DECLARE", SqlConstruct.VARIABLES, first);
        }
        if ("UPDATE".equals(verb)) {
            SqlToken from = topLevelWord(tokens, "FROM");
            if (from != null) {
                throw unsupported("UPDATE ... FROM is not supported; use a subquery in the WHERE or in the SET",
                        SqlConstruct.UPDATE_FROM_JOIN, from);
            }
        }
        if ("DELETE".equals(verb)) {
            SqlToken join = topLevelWord(tokens, "JOIN");
            SqlToken second = tokenAt(tokens, 1);
            SqlToken third = tokenAt(tokens, 2);
            boolean aliasForm = second != null && second.name() != null && !second.isWord("FROM")
                    && third != null && third.isWord("FROM");
            if (join != null || aliasForm) {
                throw unsupported("DELETE with a JOIN is not supported; use a subquery in the WHERE",
                        SqlConstruct.DELETE_FROM_JOIN, join != null ? join : third);
            }
        }
    }

    // The first time a word appears outside every parenthesis, or null.
    private static SqlToken topLevelWord(List<SqlToken> tokens, String word) {
        int depth = 0;
        for (SqlToken token : tokens) {
            if (token.isSymbol("(")) {
                depth++;
            } else if (token.isSymbol(")")) {
                depth--;
            } else if (depth == 0 && token.isWord(word)) {
                return token;
            }
        }
        return null;
    }

    private static boolean isInsertTarget(List<SqlToken> tokens, int intoIndex) {
        return intoIndex > 0 && tokens.get(intoIndex - 1).isWord("INSERT");
    }

    private static void checkStructure(String verb, List<SqlToken> tokens, Rules rules) {
        if ("CREATE".equals(verb)) {
            requireCreateTarget(tokens, rules);
        } else if ("ALTER".equals(verb) || "DROP".equals(verb)) {
            requireTable(tokens, verb, rules);
        } else if ("WITH".equals(verb)) {
            checkWith(tokens, rules);
        }
    }

    private static List<String> sorted(Set<String> verbs) {
        return verbs.stream().sorted().toList();
    }

    private static String preview(SqlToken token) {
        String text = token.text();
        return "'" + (text.length() > PREVIEW_CHARS ? text.substring(0, PREVIEW_CHARS) + "..." : text) + "'";
    }

    private static void requireCreateTarget(List<SqlToken> tokens, Rules rules) {
        SqlToken second = tokenAt(tokens, 1);
        boolean table = second != null && second.isWord("TABLE");
        boolean index = second != null && second.isWord("INDEX");
        boolean uniqueIndex = second != null && second.isWord("UNIQUE")
                && tokenAt(tokens, 2) != null && tokenAt(tokens, 2).isWord("INDEX");
        if (!table && !index && !uniqueIndex) {
            throw notAllowed("Only CREATE TABLE and CREATE INDEX are allowed", statementName(tokens.get(0), tokens),
                    rules, second == null ? tokens.get(0) : second);
        }
    }

    private static void requireTable(List<SqlToken> tokens, String verb, Rules rules) {
        SqlToken second = tokenAt(tokens, 1);
        if (second == null || !second.isWord("TABLE")) {
            throw notAllowed("Only " + verb + " TABLE is allowed", statementName(tokens.get(0), tokens), rules,
                    second == null ? tokens.get(0) : second);
        }
    }

    private static SqlToken tokenAt(List<SqlToken> tokens, int index) {
        return index < tokens.size() ? tokens.get(index) : null;
    }

    // Walks the list of common table expressions: none may use its own name, and the statement
    // they lead to must be allowed for the exercise.
    private static void checkWith(List<SqlToken> tokens, Rules rules) {
        int index = 1;
        while (true) {
            SqlToken name = tokenAt(tokens, index);
            if (name == null || name.name() == null) {
                throw unsupportedWith();
            }
            index++;
            if (isSymbolAt(tokens, index, "(")) {
                index = matchingClose(tokens, index) + 1;
            }
            if (tokenAt(tokens, index) == null || !tokens.get(index).isWord("AS")
                    || !isSymbolAt(tokens, index + 1, "(")) {
                throw unsupportedWith();
            }
            int close = matchingClose(tokens, index + 1);
            for (int inner = index + 2; inner < close; inner++) {
                if (name.name().equals(tokens.get(inner).name())) {
                    throw new SqlPolicyViolationException("Recursive common table expressions are not supported");
                }
            }
            index = close + 1;
            if (!isSymbolAt(tokens, index, ",")) {
                break;
            }
            index++;
        }
        SqlToken target = tokenAt(tokens, index);
        if (target == null || target.type() != SqlToken.Type.WORD || !WITH_TARGETS.contains(target.name())
                || !rules.verbs().contains(target.name())) {
            String name = target == null || target.name() == null ? "WITH" : target.name();
            throw notAllowed("The WITH list must lead to an allowed statement: "
                    + String.join(", ", sorted(rules.verbs())), name, rules, target);
        }
    }

    private static SqlPolicyViolationException unsupportedWith() {
        return new SqlPolicyViolationException("The WITH clause is not well formed: expected name AS (query)");
    }

    private static boolean isSymbolAt(List<SqlToken> tokens, int index, String symbol) {
        return tokenAt(tokens, index) != null && tokens.get(index).isSymbol(symbol);
    }

    // Index of the parenthesis that closes the one at the given index.
    private static int matchingClose(List<SqlToken> tokens, int open) {
        int depth = 0;
        for (int index = open; index < tokens.size(); index++) {
            if (tokens.get(index).isSymbol("(")) {
                depth++;
            } else if (tokens.get(index).isSymbol(")")) {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        throw new SqlPolicyViolationException("A parenthesis is opened and never closed");
    }

    private static void checkLiteral(SqlToken literal, SqlLimits limits) {
        String text = literal.text();
        if (text.length() - 2 > limits.maxStringLiteralChars()) {
            throw new SqlPolicyViolationException("A text literal is longer than " + limits.maxStringLiteralChars()
                    + " characters", SqlError.of(SqlErrorCode.UNKNOWN), literal);
        }
        if (text.chars().filter(c -> c == '%').count() > limits.maxLikeWildcards()) {
            throw new SqlPolicyViolationException("A text literal has more than " + limits.maxLikeWildcards()
                    + " % wildcards", SqlError.of(SqlErrorCode.UNKNOWN), literal);
        }
    }

    // A number with a huge exponent makes the engine build a number of billions of digits in a step
    // that can not be cancelled.
    private static void checkNumber(SqlToken number) {
        String text = number.text().toUpperCase(Locale.ROOT);
        int exponent = text.indexOf('E');
        if (exponent < 0 || text.startsWith("0X")) {
            return;
        }
        String digits = text.substring(exponent + 1).replaceFirst("^[+-]", "");
        boolean tooLarge = digits.length() > MAX_EXPONENT_DIGITS || !digits.chars().allMatch(Character::isDigit)
                || !digits.isEmpty() && Integer.parseInt(digits) > MAX_EXPONENT;
        if (tooLarge) {
            throw new SqlPolicyViolationException("The exponent of a number can not be greater than "
                    + MAX_EXPONENT, SqlError.of(SqlErrorCode.UNKNOWN), number);
        }
    }

    private static void checkName(SqlToken token, SqlToken next, Rules rules) {
        String name = token.name();
        if (token.isWord("ENGINE") && next != null
                && (next.type() == SqlToken.Type.STRING || next.type() == SqlToken.Type.QUOTED_IDENTIFIER)) {
            throw new SqlPolicyViolationException("A table engine class can not be named");
        }
        if ("EXEC".equals(name) || "EXECUTE".equals(name)) {
            throw unsupported("EXEC is not supported: there are no stored procedures", SqlConstruct.EXEC, token);
        }
        if ("DECLARE".equals(name)) {
            throw unsupported("Variables are not supported: there is no DECLARE", SqlConstruct.VARIABLES, token);
        }
        if (FORBIDDEN_WORDS.contains(name) || FORBIDDEN_PREFIXES.stream().anyMatch(name::startsWith)) {
            throw notAllowed("'" + name + "' is not allowed", name, rules, token);
        }
        if (!rules.catalogAllowed() && CATALOG_SCHEMAS.contains(name)) {
            throw unsupported("The catalog of the engine can not be read", SqlConstruct.SYS_CATALOG, token);
        }
    }

    // Checks the arguments of the functions that generate rows from a range. Here and in the repeat
    // bound the name decides, not the token type: [SYSTEM_RANGE] or "SPACE" calls the same function as the
    // bare word, and the list of functions lets quoted names through when the function is on it.
    private static void checkFunction(List<SqlToken> tokens, int index, SqlLimits limits) {
        SqlToken token = tokens.get(index);
        if (token.name() == null || !RANGE_FUNCTIONS.contains(token.name())
                || !isSymbolAt(tokens, index + 1, "(")) {
            return;
        }
        List<List<SqlToken>> arguments = argumentsOf(tokens, index + 1);
        long start = literalNumber(arguments, 0, token.name());
        long end = literalNumber(arguments, 1, token.name());
        if (Math.abs(end - start) > limits.maxRangeSize()) {
            throw new SqlPolicyViolationException(token.name() + " can not generate more than "
                    + limits.maxRangeSize() + " rows");
        }
    }

    // Allows at most one call to the repeat family per statement, with a small literal count, so
    // nested calls can not multiply into a huge text. REPLACE multiplies too: every match of its search
    // text becomes its replacement, so REPLACE(REPLACE(x, 'a', y), 'a', y) grows by the length of y at each
    // level and three levels over a short text exhaust the memory of the runner in a single step, before
    // any watchdog can look. Its replacement must be a text literal, and the growth of every REPLACE and
    // of the repeat call of the statement, multiplied, stays within the repeat count.
    private static void checkRepeatCalls(List<SqlToken> tokens, SqlLimits limits) {
        int calls = 0;
        long growth = 1;
        for (int index = 0; index < tokens.size(); index++) {
            SqlToken token = tokens.get(index);
            if (token.name() == null || !isSymbolAt(tokens, index + 1, "(")) {
                continue;
            }
            if (REPLACE.equals(token.name())) {
                growth = boundedGrowth(growth, replacementLength(argumentsOf(tokens, index + 1)), limits);
                continue;
            }
            if (!REPEAT_FUNCTIONS.contains(token.name())) {
                continue;
            }
            calls++;
            if (calls > 1) {
                throw new SqlPolicyViolationException("A statement may call only one of "
                        + String.join(", ", REPEAT_FUNCTIONS));
            }
            int position = "SPACE".equals(token.name()) ? 0 : 1;
            long count = literalNumber(argumentsOf(tokens, index + 1), position, token.name());
            if (count > limits.maxRepeatCount()) {
                throw new SqlPolicyViolationException("The count of " + token.name() + " can not be greater than "
                        + limits.maxRepeatCount());
            }
            growth = boundedGrowth(growth, count, limits);
        }
    }

    private static long boundedGrowth(long growth, long factor, SqlLimits limits) {
        long next = growth * Math.max(1, factor);
        if (next > limits.maxRepeatCount()) {
            throw new SqlPolicyViolationException("REPLACE and " + String.join(", ", REPEAT_FUNCTIONS)
                    + " together can not make a text more than " + limits.maxRepeatCount() + " times longer");
        }
        return next;
    }

    // Characters of the replacement of a REPLACE call; zero when it has none, which only removes text.
    private static long replacementLength(List<List<SqlToken>> arguments) {
        if (arguments.size() < REPLACEMENT_POSITION + 1) {
            return 0;
        }
        List<SqlToken> replacement = arguments.get(REPLACEMENT_POSITION);
        SqlToken literal = replacement.size() == 2 && replacement.get(0).isWord("N") ? replacement.get(1)
                : replacement.size() == 1 ? replacement.get(0) : null;
        if (literal == null || literal.type() != SqlToken.Type.STRING) {
            throw new SqlPolicyViolationException("The replacement of REPLACE must be a text literal");
        }
        return literal.text().length() - 2L;
    }

    // Splits the arguments of the call whose opening parenthesis is at the given index.
    private static List<List<SqlToken>> argumentsOf(List<SqlToken> tokens, int open) {
        int close = matchingClose(tokens, open);
        List<List<SqlToken>> arguments = new ArrayList<>();
        List<SqlToken> current = new ArrayList<>();
        int depth = 0;
        for (int index = open + 1; index < close; index++) {
            SqlToken token = tokens.get(index);
            if (token.isSymbol("(")) {
                depth++;
            } else if (token.isSymbol(")")) {
                depth--;
            }
            if (depth == 0 && token.isSymbol(",")) {
                arguments.add(current);
                current = new ArrayList<>();
            } else {
                current.add(token);
            }
        }
        arguments.add(current);
        return arguments;
    }

    private static long literalNumber(List<List<SqlToken>> arguments, int position, String function) {
        if (position >= arguments.size() || arguments.get(position).size() != 1
                || arguments.get(position).get(0).type() != SqlToken.Type.NUMBER) {
            throw new SqlPolicyViolationException("Argument " + (position + 1) + " of " + function
                    + " must be a number written in the script");
        }
        try {
            return Long.parseLong(arguments.get(position).get(0).text());
        } catch (NumberFormatException notInteger) {
            throw new SqlPolicyViolationException("Argument " + (position + 1) + " of " + function
                    + " must be a whole number", notInteger);
        }
    }
}
