package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * Snapshot de ejecución (#1778).
 * @param id Identificador
 * @param identity Identidad
 * @param bundleFingerprint Fingerprint de la request
 * @param status Estado
 */
public record ExecutionSnapshot(String id, ExecutionIdentity identity, String bundleFingerprint,
                                ExecutionStatus status) {
}
