package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The rows an exercise starts from. The first dataset of a key is shown to the
 * student; the others are hidden and only used when grading.
 * @param id the identifier, which is also the id of its verdict in the result
 * @param seed the INSERT statements that fill the tables, may be empty
 */
public record SqlDataset(
        @JsonProperty("id") String id,
        @JsonProperty("seed") String seed) {
}
