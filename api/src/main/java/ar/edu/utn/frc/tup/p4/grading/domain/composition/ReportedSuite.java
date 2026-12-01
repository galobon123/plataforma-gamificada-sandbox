package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * A suite as a v2 result reports it: its id and the component it claims to belong to.
 *
 * @param suiteId reported suite id
 * @param componentId reported component id, null when absent
 */
public record ReportedSuite(String suiteId, String componentId) {
}
