package ar.edu.utn.frc.tup.p4.sql.engine;


/**
 * Settings of the SQL challenges, under {@code app.sql}. The feature is off
 * by default, like the languages that are not confirmed yet.
 * @param enabled whether SQL_QUERY challenges can be created and opened
 * @param poolSize executions that may run at the same time
 * @param queueCapacity executions that may wait for a free slot
 * @param queueWaitMs longest wait for a free slot, in milliseconds
 * @param timeoutMs longest run of one execution, in milliseconds
 * @param gradingBudgetMs longest total time spent grading one submission, in milliseconds
 * @param killGraceMs wait between the cancellation of a statement and the closing of its database
 * @param maxAllocationMb memory one execution may allocate before it is stopped, in megabytes
 * @param maxRunRows rows returned to the student by a trial run
 * @param maxGradingRows rows read from a result when grading
 * @param maxCells cells (rows by columns) read from a result
 * @param maxValueChars longest value kept from a result, in characters
 * @param runsPerMinute trial runs one student may start each minute
 * @param zombieLimit stuck executions tolerated before new ones are refused
 * @param maxConcurrentPerStudent executions one student may have in flight at the same time
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveParameterList"})
public record SqlProperties(
         boolean enabled,
         int poolSize,
         int queueCapacity,
         long queueWaitMs,
         long timeoutMs,
         long gradingBudgetMs,
         long killGraceMs,
         long maxAllocationMb,
         int maxRunRows,
         int maxGradingRows,
         int maxCells,
         int maxValueChars,
         int runsPerMinute,
         int zombieLimit,
         int maxConcurrentPerStudent) {

    /**
     * Validates the settings at startup.
     */
    public SqlProperties {
        if (poolSize < 1 || queueCapacity < 0 || timeoutMs < 1 || gradingBudgetMs < 1 || maxAllocationMb < 1
                || maxRunRows < 1 || maxGradingRows < 1 || maxCells < 1 || maxValueChars < 1
                || runsPerMinute < 1 || zombieLimit < 1 || maxConcurrentPerStudent < 1 || killGraceMs < 0
                || queueWaitMs < 0) {
            throw new IllegalArgumentException("app.sql limits must be positive");
        }
    }
}
