package ar.edu.utn.frc.tup.p4.sql.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks the shape of the SQL part of an answer key and that every script in
 * it passes the policy. It does not run anything; running the reference on
 * every dataset is the readiness check of the application layer.
 */
public final class SqlKeyValidator {

    /**
     * Most datasets a key may have.
     */
    public static final int MAX_DATASETS = 5;

    /**
     * Longest schema, in characters.
     */
    public static final int MAX_SCHEMA_CHARS = 20_000;

    /**
     * Shape of the id of a dataset.
     */
    private static final Pattern DATASET_ID = Pattern.compile("[A-Za-z0-9_-]{1,40}");

    private SqlKeyValidator() {
    }

    /**
     * Validates the SQL part of a key.
     * @param key the SQL key, null when the answer key has none
     * @return the problems found, empty when the key is valid
     */
    public static List<String> validate(SqlAnswerKey key) {
        List<String> problems = new ArrayList<>();
        if (key == null) {
            problems.add("an SQL key needs kind, schema, datasets and reference");
            return problems;
        }
        validateSchema(key, problems);
        validateDatasets(key.datasets(), problems);
        validateReference(key, problems);
        if (key.compare().numericTolerance().compareTo(BigDecimal.ZERO) < 0) {
            problems.add("compare.numeric_tolerance can not be negative");
        }
        return problems;
    }

    private static void validateSchema(SqlAnswerKey key, List<String> problems) {
        if (key.schema() == null || key.schema().isBlank()) {
            problems.add("schema is required");
        } else if (key.schema().length() > MAX_SCHEMA_CHARS) {
            problems.add("schema is longer than " + MAX_SCHEMA_CHARS + " characters");
        } else {
            checkSetup("schema", key.schema(), problems);
        }
    }

    private static void validateDatasets(List<SqlDataset> datasets, List<String> problems) {
        if (datasets.isEmpty() || datasets.size() > MAX_DATASETS) {
            problems.add("datasets needs between 1 and " + MAX_DATASETS + " entries; the first one is visible");
        }
        Set<String> ids = new HashSet<>();
        for (SqlDataset dataset : datasets) {
            if (dataset.id() == null || !DATASET_ID.matcher(dataset.id()).matches() || !ids.add(dataset.id())) {
                problems.add("every dataset needs a unique id of letters, digits, - and _ (up to 40)");
            }
            if (dataset.seed() != null && !dataset.seed().isBlank()) {
                checkSetup("dataset " + dataset.id() + " seed", dataset.seed(), problems);
            }
        }
    }

    private static void validateReference(SqlAnswerKey key, List<String> problems) {
        if (key.kind() == null) {
            return;
        }
        if (key.reference() == null || key.reference().isBlank()) {
            problems.add("reference is required");
        } else {
            try {
                SqlPolicy.checkReference(key.reference(), key.kind(), SqlLimits.student());
            } catch (SqlPolicyViolationException rejected) {
                problems.add("reference: " + rejected.getMessage());
            }
        }
        if (key.kind().needsVerifyQuery()) {
            if (key.verifyQuery() == null || key.verifyQuery().isBlank()) {
                problems.add("verify_query is required for " + key.kind() + " exercises");
            } else {
                try {
                    SqlPolicy.checkVerifyQuery(key.verifyQuery(), SqlLimits.student());
                } catch (SqlPolicyViolationException rejected) {
                    problems.add("verify_query: " + rejected.getMessage());
                }
            }
        }
    }

    private static void checkSetup(String label, String script, List<String> problems) {
        try {
            SqlPolicy.checkSetup(script, SqlLimits.setup());
        } catch (SqlPolicyViolationException rejected) {
            problems.add(label + ": " + rejected.getMessage());
        }
    }
}
