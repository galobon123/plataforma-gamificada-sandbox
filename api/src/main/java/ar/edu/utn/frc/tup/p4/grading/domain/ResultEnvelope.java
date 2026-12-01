package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * The delivered result once its content is checked (HU-3.1-T5): strict UTF-8,
 * exactly one JSON object without duplicate keys nor NUL characters, and a
 * root {@code job_id} string equal to the id of the path. The checks are made by
 * the adapter that reads the request body; this record only carries the outcome.
 *
 * @param json the validated result text, as delivered
 */
public record ResultEnvelope(String json) {
}
