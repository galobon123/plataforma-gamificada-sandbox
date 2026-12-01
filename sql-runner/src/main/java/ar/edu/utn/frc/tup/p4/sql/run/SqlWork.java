package ar.edu.utn.frc.tup.p4.sql.run;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlAnswerKey;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlDataset;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlDatasetFeedback;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlError;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlLimits;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlKeyValidator;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPolicy;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPolicyViolationException;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlResultComparator;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlSchemaTypes;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlTable;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlTableView;
import ar.edu.utn.frc.tup.p4.sql.engine.H2SqlEngine;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlCatalogReader;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlExecutionGuard;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlFailure;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlProperties;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlRunRequest;
import ar.edu.utn.frc.tup.p4.sql.engine.SqlRunResult;
import ar.edu.utn.frc.tup.p4.sql.web.dto.SqlRunResponse;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperation;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SQL execution and the original comparator, exclusively inside the isolated runner. */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidInstantiatingObjectsInLoops"})
public final class SqlWork {
    /** Only phase timings; scripts and data are never logged. */
    private static final Logger LOG = LoggerFactory.getLogger(SqlWork.class);
    /** Maximum time to start the image's single database thread. */
    private static final int THREAD_START_WAIT_MS = 500;
    /** Statement cancellation grace inside the independently bounded container. */
    private static final int KILL_GRACE_MS = 100;
    /** Allocation watchdog budget, below the process/container memory limits. */
    private static final int ALLOCATION_MB = 128;
    /** Frozen input. */
    private final SqlOperationInput input;
    /** Whole-work deadline. */
    private final long deadline;
    /** Validated exercise; null when the material is not an SQL key at all. */
    private final SqlAnswerKey key;
    /** Time already used by each dataset's reference and answer executions. */
    private final Map<String, Long> datasetNanos = new HashMap<>();

    /** Creates one work item, never a shared database or session.
     * @param request authoritative immutable material
     */
    public SqlWork(SqlOperationInput request) {
        input = request;
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(request.limits().workTimeoutMs());
        key = decode(request.material());
    }

    // Material that does not even decode (an unknown kind, a null dataset) is a broken exercise, decided the
    // same way on every attempt: it is reported as invalid instead of as an infrastructure failure that would
    // be retried and then leave the operation FAILED without telling the author why.
    private static SqlAnswerKey decode(JsonNode material) {
        try {
            return SqlJson.MAPPER.treeToValue(material, SqlAnswerKey.class);
        } catch (JacksonException unreadable) {
            return null;
        }
    }

    /** Verdict of one dataset, preserving the public inline feedback shape.
     * @param datasetId dataset identity
     * @param correct whether comparison passed
     * @param feedback already privacy-filtered feedback
     */
    public record Item(@JsonProperty("dataset_id") String datasetId,
                       @JsonProperty("correct") boolean correct,
                       @JsonProperty("feedback") SqlDatasetFeedback feedback) {
    }

    /** Purpose-specific result, with no hidden expected tables.
     * @param problems teacher-only certification problems
     * @param run visible trial result
     * @param tables visible catalog
     * @param items official filtered verdicts
     */
    public record Body(@JsonProperty("problems") List<String> problems,
                       @JsonProperty("run") SqlRunResponse run,
                       @JsonProperty("tables") List<SqlTableView> tables,
                       @JsonProperty("items") List<Item> items) {
    }

    /** Executes the authorized operation.
     * @return a complete, correlated report
     */
    public SqlOperationResult execute() {
        List<String> problems = new ArrayList<>(SqlKeyValidator.validate(key));
        if (input.operation() == SqlOperation.PREVIEW) {
            problems.remove("reference is required");
        }
        if (key == null || key.kind() == null || !problems.isEmpty()) {
            return report(SqlOperationResult.Status.REFERENCE_INVALID, new Body(problems, null, null, null));
        }
        if (input.operation() == SqlOperation.PREVIEW) {
            return preview();
        }
        List<SqlTable> expected = references(problems);
        if (problems.isEmpty() && expected.stream().allMatch(SqlTable::isEmpty)) {
            problems.add("the reference returns no rows on any dataset, so it can not tell right from wrong");
        }
        if (!problems.isEmpty()) {
            return report(SqlOperationResult.Status.REFERENCE_INVALID, new Body(problems, null, null, null));
        }
        if (input.operation() == SqlOperation.CERTIFY) {
            return report(SqlOperationResult.Status.COMPLETED, new Body(List.of(), null, null, null));
        }
        return grade(expected);
    }

    private List<SqlTable> references(List<String> problems) {
        List<SqlTable> expected = new ArrayList<>();
        for (SqlDataset dataset : key.datasets()) {
            SqlRunResult reference = run(dataset, SqlPolicy.checkReference(key.reference(), key.kind(), SqlLimits.student()),
                    input.limits().datasetTimeoutMs(), "reference");
            if (!reference.isSuccess() || reference.table().truncated()) {
                if (!reference.isSuccess() && reference.failure().kind() == SqlFailure.Kind.BUSY) {
                    throw new IllegalStateException("SQL capacity unavailable during reference validation");
                }
                problems.add("dataset " + dataset.id() + ": reference failed or exceeded comparison limits");
            } else {
                expected.add(reference.table());
            }
        }
        return expected;
    }

    private SqlOperationResult preview() {
        if (input.answer() == null) {
            List<SqlTableView> tables = inEngine(input.limits().datasetTimeoutMs(), engine ->
                    new SqlCatalogReader(engine, properties(remainingMs())).read(setup(key.visibleDataset()),
                            SqlSchemaTypes.of(key.schema())));
            return report(SqlOperationResult.Status.COMPLETED, new Body(null, null, tables, null));
        }
        SqlRunResult result;
        try {
            result = run(key.visibleDataset(), SqlPolicy.checkStudent(input.answer(), key.kind(), SqlLimits.student()),
                    input.limits().datasetTimeoutMs(), "preview");
        } catch (SqlPolicyViolationException rejected) {
            result = SqlRunResult.failure(new SqlFailure(SqlFailure.Kind.REJECTED, rejected.getMessage(), rejected.error()), 0);
        }
        SqlRunResponse response = result.isSuccess()
                ? new SqlRunResponse(SqlRunResponse.OK, result.table().columns(), result.table().rows(),
                        result.table().rows().size(), result.table().truncated(), result.durationMs(), null)
                : new SqlRunResponse(SqlRunResponse.ERROR, null, null, null, null, result.durationMs(),
                        SqlRunResponse.RunError.of(result.failure().kind().name(), result.failure().message(), result.failure().error()));
        return report(SqlOperationResult.Status.COMPLETED, new Body(null, response, null, null));
    }

    private SqlOperationResult grade(List<SqlTable> expected) {
        SqlScript student;
        try {
            student = SqlPolicy.checkStudent(input.answer(), key.kind(), SqlLimits.student());
        } catch (SqlPolicyViolationException rejected) {
            return allFailed(rejected.getMessage(), rejected.error());
        }
        List<Item> items = new ArrayList<>();
        for (int index = 0; index < key.datasets().size(); index++) {
            SqlDataset dataset = key.datasets().get(index);
            SqlRunResult actual = remainingMs() <= 0
                    ? SqlRunResult.failure(SqlFailure.Kind.TIMEOUT, "SQL work budget exhausted", 0)
                    : run(dataset, student, input.limits().datasetTimeoutMs(), "answer");
            items.add(compare(dataset, index, expected.get(index), actual));
        }
        return report(SqlOperationResult.Status.COMPLETED, new Body(null, null, null, items));
    }

    private Item compare(SqlDataset dataset, int index, SqlTable expected, SqlRunResult actual) {
            SqlDatasetFeedback feedback;
            boolean correct = false;
            if (!actual.isSuccess()) {
                if (actual.failure().kind() == SqlFailure.Kind.BUSY) {
                    throw new IllegalStateException("SQL execution capacity unavailable");
                }
                feedback = index == 0
                        ? SqlDatasetFeedback.scriptError(actual.failure().message(), actual.failure().error())
                        : SqlDatasetFeedback.hiddenError("The script failed on a hidden dataset");
            } else {
                SqlResultComparator.Comparison comparison = SqlResultComparator.compare(expected, actual.table(), key.compare());
                correct = comparison.matches();
                feedback = correct ? SqlDatasetFeedback.match() : index == 0
                        ? SqlDatasetFeedback.differs("Your result differs from the expected one: " + comparison.reason(),
                                comparison, expected, actual.table())
                        : SqlDatasetFeedback.hiddenDiffers("Your result differs on a hidden dataset");
            }
            return new Item(dataset.id(), correct, feedback);
    }

    private SqlOperationResult allFailed(String message, SqlError error) {
        List<Item> items = new ArrayList<>();
        for (int index = 0; index < key.datasets().size(); index++) {
            items.add(new Item(key.datasets().get(index).id(), false, index == 0
                    ? SqlDatasetFeedback.scriptError(message, error)
                    : SqlDatasetFeedback.hiddenError("The script failed on a hidden dataset")));
        }
        return report(SqlOperationResult.Status.COMPLETED, new Body(null, null, null, items));
    }

    private SqlRunResult run(SqlDataset dataset, SqlScript script, long budgetMs, String phase) {
        long left = budgetMs - TimeUnit.NANOSECONDS.toMillis(datasetNanos.getOrDefault(dataset.id(), 0L));
        if (left <= 0) {
            return SqlRunResult.failure(SqlFailure.Kind.TIMEOUT, "SQL dataset budget exhausted", 0);
        }
        long started = System.nanoTime();
        try {
            return inEngine(left, engine -> engine.run(new SqlRunRequest(setup(dataset), script,
                    key.kind().needsVerifyQuery() ? SqlPolicy.checkVerifyQuery(key.verifyQuery(), SqlLimits.student()) : null,
                    input.limits().maxRows())));
        } finally {
            long elapsed = System.nanoTime() - started;
            datasetNanos.merge(dataset.id(), elapsed, Long::sum);
            LOG.info("sql phase={} elapsed_ms={}", phase, TimeUnit.NANOSECONDS.toMillis(elapsed));
        }
    }

    private List<SqlScript> setup(SqlDataset dataset) {
        SqlScript schema = SqlPolicy.checkSetup(key.schema(), SqlLimits.setup());
        return dataset.seed() == null || dataset.seed().isBlank() ? List.of(schema)
                : List.of(schema, SqlPolicy.checkSetup(dataset.seed(), SqlLimits.setup()));
    }

    private <T> T inEngine(long budgetMs, Function<H2SqlEngine, T> work) {
        long remaining = Math.min(remainingMs(), Math.min(budgetMs, input.limits().statementTimeoutMs()));
        if (remaining <= 0) {
            throw new IllegalStateException("SQL work budget exhausted before complete reference evidence");
        }
        SqlProperties settings = properties(remaining);
        SqlExecutionGuard guard = new SqlExecutionGuard(settings, null);
        try {
            return work.apply(new H2SqlEngine(guard, settings));
        } finally {
            guard.shutdown();
        }
    }

    private long remainingMs() {
        return TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
    }

    private SqlProperties properties(long timeoutMs) {
        return new SqlProperties(true, 1, 0, THREAD_START_WAIT_MS, Math.max(1, timeoutMs), input.limits().workTimeoutMs(),
                KILL_GRACE_MS, ALLOCATION_MB, input.limits().maxRows(), input.limits().maxRows(), input.limits().maxCells(),
                input.limits().maxValueChars(), 1, 1, 1);
    }

    private SqlOperationResult report(SqlOperationResult.Status status, Body body) {
        return new SqlOperationResult(SqlOperationInput.VERSION, input.operationId(), input.engineVersion(),
                input.exerciseSnapshot(), input.responseSnapshot(), status, SqlJson.MAPPER.valueToTree(body));
    }
}
