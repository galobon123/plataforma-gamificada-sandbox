package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlError;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlErrorCode;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlTable;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlGuardException.Reason;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Runs SQL on H2 in {@code MODE=MSSQLServer}. Each run gets its own in-memory
 * database: an admin user creates a user without privileges, a schema owned by
 * it (named {@code DBO}, as in SQL Server) and applies the setup; the script
 * under test then runs as the unprivileged user, so even a statement the policy
 * missed can not create aliases, read files or change settings.
 *
 * <p>Identifiers are case insensitive (also when written between brackets) and
 * keep the case the script wrote them in, as SQL Server does with its default
 * collation.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.CloseResource", "PMD.AvoidInstantiatingObjectsInLoops"})
public class H2SqlEngine implements SqlEngine {

    /**
     * Logger.
     */
    private static final Logger LOG = LoggerFactory.getLogger(H2SqlEngine.class);

    /**
     * Settings applied when the database is created.
     */
    private static final String DATABASE_SETTINGS =
            ";MODE=MSSQLServer;DATABASE_TO_UPPER=FALSE;CASE_INSENSITIVE_IDENTIFIERS=TRUE";

    /**
     * Name of the user that runs the script under test.
     */
    private static final String STUDENT = "STUDENT";

    /**
     * Name of the schema where the exercise lives.
     */
    private static final String SCHEMA = "DBO";

    /**
     * Bytes of each generated password.
     */
    private static final int SECRET_BYTES = 16;

    /**
     * Milliseconds in a second.
     */
    private static final long MILLIS = 1000L;

    /**
     * Nanoseconds in a millisecond.
     */
    private static final long NANOS_PER_MILLI = 1_000_000L;
    /** Column metadata is bounded independently of rows and cells. */
    private static final int MAX_COLUMNS = 512;

    /**
     * Source of the passwords.
     */
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Guard that bounds every run.
     */
    private final SqlExecutionGuard guard;

    /**
     * Settings.
     */
    private final SqlProperties properties;

    /**
     * Creates the engine.
     * @param executionGuard the guard that bounds every run
     * @param settings the limits
     */
    public H2SqlEngine(SqlExecutionGuard executionGuard, SqlProperties settings) {
        this.guard = executionGuard;
        this.properties = settings;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SqlRunResult run(SqlRunRequest request) {
        long started = System.nanoTime();
        try {
            SqlTable table = guard.call(handle -> execute(request, handle));
            return SqlRunResult.success(table, elapsedMs(started));
        } catch (SqlGuardException stopped) {
            return SqlRunResult.failure(kindOf(stopped.reason()), stopped.getMessage(), elapsedMs(started));
        } catch (ScriptFailure failed) {
            SqlFailure failure = new SqlFailure(SqlFailure.Kind.SCRIPT_ERROR, failed.getMessage(), failed.error());
            return SqlRunResult.failure(failure, elapsedMs(started));
        }
    }

    /**
     * Work that reads a database the engine built from a setup.
     * @param <T> what the work returns
     */
    @FunctionalInterface
    interface DatabaseWork<T> {

        /**
         * Reads the database.
         * @param admin a connection with admin rights to the database, with the exercise schema selected
         * @return what was read
         * @throws SQLException when the database fails
         */
        T read(Connection admin) throws SQLException;
    }

    /**
     * Builds a fresh database from a setup, under the same limits as a run, and lets some work read it.
     * @param setup the schema and the data
     * @param work what to read
     * @param <T> what the work returns
     * @return what the work returned
     * @throws SqlGuardException when the guard refused or stopped the work
     * @throws IllegalStateException when the setup or the work failed
     */
    final <T> T inDatabase(List<SqlScript> setup, DatabaseWork<T> work) {
        try {
            return guard.call(handle -> {
                String base = "jdbc:h2:mem:sqlread_" + UUID.randomUUID().toString().replace("-", "");
                String adminSecret = secret();
                handle.onKill(() -> shutdown(base, adminSecret));
                try (Connection admin = DriverManager.getConnection(base + DATABASE_SETTINGS, "SA", adminSecret)) {
                    prepare(admin, setup, secret(), handle);
                    return work.read(admin);
                } catch (SQLException failure) {
                    throw asScriptFailure(failure, "");
                }
            });
        } catch (ScriptFailure failed) {
            throw new IllegalStateException(failed.getMessage(), failed);
        }
    }

    private static SqlFailure.Kind kindOf(Reason reason) {
        return switch (reason) {
            case TIMEOUT -> SqlFailure.Kind.TIMEOUT;
            case MEMORY -> SqlFailure.Kind.MEMORY;
            case BUSY -> SqlFailure.Kind.BUSY;
        };
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / NANOS_PER_MILLI;
    }

    private SqlTable execute(SqlRunRequest request, SqlExecutionGuard.Handle handle) {
        String base = "jdbc:h2:mem:sqlrun_" + UUID.randomUUID().toString().replace("-", "");
        String adminSecret = secret();
        String studentSecret = secret();
        handle.onKill(() -> shutdown(base, adminSecret));
        try (Connection admin = DriverManager.getConnection(base + DATABASE_SETTINGS, "SA", adminSecret)) {
            prepare(admin, request.setup(), studentSecret, handle);
            SqlTable captured;
            try (Connection student = DriverManager.getConnection(base, STUDENT, studentSecret)) {
                student.setSchema(SCHEMA);
                captured = runScript(student, admin, request, handle);
            }
            if (request.capture() != null) {
                captured = query(admin, request.capture().lastStatement(), request.maxRows(), handle);
            }
            return captured;
        } catch (SQLException failure) {
            throw asScriptFailure(failure, "");
        }
    }

    private void prepare(Connection admin, List<SqlScript> setupScripts, String studentSecret,
            SqlExecutionGuard.Handle handle) throws SQLException {
        try {
            update(admin, "CREATE USER " + STUDENT + " PASSWORD '" + studentSecret + "'", handle);
            update(admin, "CREATE SCHEMA " + SCHEMA + " AUTHORIZATION " + STUDENT, handle);
            admin.setSchema(SCHEMA);
            for (SqlScript setup : setupScripts) {
                for (String statement : setup.statements()) {
                    update(admin, statement, handle);
                }
            }
        } catch (SQLException failure) {
            throw new SqlSetupException(failure);
        }
    }

    // Runs the script as the student. For a script that is captured by its own last statement the
    // result of that statement is returned; otherwise nothing is captured here.
    private SqlTable runScript(Connection student, Connection admin, SqlRunRequest request,
            SqlExecutionGuard.Handle handle) throws SQLException {
        List<String> statements = request.script().statements();
        boolean capturesLast = request.capture() == null;
        int last = statements.size() - (capturesLast ? 1 : 0);
        int index = 0;
        try {
            for (; index < last; index++) {
                update(student, statements.get(index), handle);
            }
            return capturesLast ? query(student, statements.get(last), request.maxRows(), handle) : null;
        } catch (SQLException failure) {
            throw describe(failure, request.script(), index, admin);
        }
    }

    // The error of one statement of the script, with its code, parameters and position.
    private RuntimeException describe(SQLException failure, SqlScript script, int statementIndex, Connection admin) {
        if (failure.getErrorCode() == SqlErrors.STATEMENT_CANCELED) {
            return new SqlGuardException(Reason.TIMEOUT);
        }
        return new ScriptFailure(SqlErrors.sanitize(failure),
                SqlErrorMapper.map(failure, script, statementIndex, () -> namesOf(admin)));
    }

    // Tables and columns of the exercise, for the suggestion of a name. Read only when a name was not found.
    private static SqlErrorMapper.Names namesOf(Connection admin) {
        try (Statement statement = admin.createStatement()) {
            return new SqlErrorMapper.Names(
                    column(statement, "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = '"
                            + SCHEMA + "'"),
                    column(statement, "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = '"
                            + SCHEMA + "'"));
        } catch (SQLException unavailable) {
            return new SqlErrorMapper.Names(List.of(), List.of());
        }
    }

    private static List<String> column(Statement statement, String query) throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                names.add(rows.getString(1));
            }
        }
        return names;
    }

    private void update(Connection connection, String sql, SqlExecutionGuard.Handle handle) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            limit(statement, handle);
            statement.execute(sql);
        }
    }

    private SqlTable query(Connection connection, String sql, int maxRows, SqlExecutionGuard.Handle handle)
            throws SQLException {
        try (Statement statement = connection.createStatement()) {
            limit(statement, handle);
            statement.setMaxRows(maxRows + 1);
            if (!statement.execute(sql)) {
                throw new ScriptFailure("The last statement must be a SELECT that returns rows",
                        SqlError.of(SqlErrorCode.NO_RESULT));
            }
            try (ResultSet rows = statement.getResultSet()) {
                return read(rows, maxRows);
            }
        }
    }

    private void limit(Statement statement, SqlExecutionGuard.Handle handle) throws SQLException {
        statement.setQueryTimeout((int) Math.max(1, (properties.timeoutMs() + MILLIS - 1) / MILLIS));
        handle.onCancel(() -> cancel(statement));
    }

    private static void cancel(Statement statement) {
        try {
            statement.cancel();
        } catch (SQLException alreadyOver) {
            LOG.debug("The statement to cancel was already over");
        }
    }

    private SqlTable read(ResultSet rows, int maxRows) throws SQLException {
        ResultSetMetaData metadata = rows.getMetaData();
        int columnCount = metadata.getColumnCount();
        if (columnCount > MAX_COLUMNS || columnCount > properties.maxCells()) {
            throw new ScriptFailure("SQL result exceeds the column or cell limit", SqlError.of(SqlErrorCode.UNKNOWN));
        }
        List<String> columns = new ArrayList<>(columnCount);
        for (int column = 1; column <= columnCount; column++) {
            columns.add(metadata.getColumnLabel(column));
        }
        int rowLimit = Math.min(maxRows, Math.max(1, properties.maxCells() / Math.max(1, columnCount)));
        List<List<Object>> table = new ArrayList<>();
        boolean truncated = false;
        while (rows.next()) {
            if (table.size() >= rowLimit) {
                truncated = true;
                break;
            }
            List<Object> row = new ArrayList<>(columnCount);
            for (int column = 1; column <= columnCount; column++) {
                Object value = SqlValues.normalize(rows.getObject(column), properties.maxValueChars());
                if (value instanceof String text && text.length() > properties.maxValueChars()) {
                    value = text.substring(0, properties.maxValueChars());
                    truncated = true;
                }
                row.add(value);
            }
            table.add(row);
        }
        return new SqlTable(columns, table, truncated);
    }

    private RuntimeException asScriptFailure(SQLException failure, String prefix) {
        if (failure.getErrorCode() == SqlErrors.STATEMENT_CANCELED) {
            return new SqlGuardException(Reason.TIMEOUT);
        }
        // A failure of the setup is not an error of the student's script: it has no code to explain.
        SqlError error = prefix.isEmpty()
                ? SqlErrorMapper.map(failure, null, 0, () -> new SqlErrorMapper.Names(List.of(), List.of()))
                : SqlError.of(SqlErrorCode.UNKNOWN);
        return new ScriptFailure(prefix + SqlErrors.sanitize(failure), error);
    }

    // Closes the database right away, whatever is running in it.
    private static void shutdown(String base, String adminSecret) {
        try (Connection admin = DriverManager.getConnection(base, "SA", adminSecret);
                Statement statement = admin.createStatement()) {
            statement.execute("SHUTDOWN IMMEDIATELY");
        } catch (SQLException closedAlready) {
            LOG.debug("The database to close was already closed");
        }
    }

    private static String secret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * An error of the script or of the exercise setup, with a message safe to show.
     */
    private static final class ScriptFailure extends RuntimeException {

        /**
         * Serial version identifier for the exception serialization.
         */
        private static final long serialVersionUID = 1L;

        /**
         * The error in structured form.
         */
        private final transient SqlError described;

        ScriptFailure(String message, SqlError error) {
            super(message);
            this.described = error;
        }

        SqlError error() {
            return described;
        }
    }
}
