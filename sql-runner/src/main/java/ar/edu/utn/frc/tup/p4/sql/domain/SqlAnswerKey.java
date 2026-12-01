package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * The part of an answer key that belongs to an SQL exercise. Students never
 * receive the reference, the verification query or the hidden datasets.
 * @param kind whether the student writes a query, changes data or defines structures
 * @param schema the DDL that creates the tables; it is shown to the student
 * @param datasets the data the exercise runs on; the first one is visible
 * @param reference the query or script that solves the exercise
 * @param verifyQuery the query that reads the final state, required for data and definition exercises
 * @param compare how results are compared
 */
@SuppressWarnings({"PMD.UnusedAssignment", "PMD.CommentSize"})
public record SqlAnswerKey(
        @JsonProperty("kind") SqlKind kind,
        @JsonProperty("schema") String schema,
        @JsonProperty("datasets") List<SqlDataset> datasets,
        @JsonProperty("reference") String reference,
        @JsonProperty("verify_query") String verifyQuery,
        @JsonProperty("compare") SqlCompareSpec compare) {

    /**
     * Creates the key with an immutable copy of its datasets and its default comparison.
     * @param kind the kind of exercise
     * @param schema the DDL
     * @param datasets the datasets
     * @param reference the reference script
     * @param verifyQuery the verification query
     * @param compare the comparison, defaults when null
     */
    public SqlAnswerKey {
        datasets = datasets == null ? List.of() : List.copyOf(datasets);
        compare = compare == null ? SqlCompareSpec.defaults() : compare;
    }

    /**
     * The dataset shown to the student.
     * @return the first dataset
     */
    public SqlDataset visibleDataset() {
        return datasets.get(0);
    }
}
