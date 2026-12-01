package ar.edu.utn.frc.tup.p4.grading.usecase;

/**
 * Lo que la descarga de un tarball decide (mapa de errores de HU-1.2-T3):
 * devolver los bytes, reintentar, o rechazar. El coordinador (HU-2.3) mapea
 * {@code Retryable} a job en {@code PENDING} y {@code Rejected} a
 * {@code INFRA_FAILED}, nunca a nota cero.
 */
public sealed interface TarballDownloadDecision {

    /** @param tarball the downloaded bytes */
    record Downloaded(byte[] tarball) implements TarballDownloadDecision {
    }

    /** @param reason the failure detail kept for diagnostics
     *  @param retryAfterSeconds the server-suggested wait, or null */
    record Retryable(String reason, Long retryAfterSeconds) implements TarballDownloadDecision {
    }

    /** Fila del mapa de errores por la que se rechaza el tarball. */
    enum RejectKind {
        /** El repo o el sha no existen (404) o la credencial no habilita la lectura. */
        NOT_FOUND,
        /** El tarball supera el tope configurado. */
        TOO_LARGE,
        /** La configuración del pedido es inválida. */
        INVALID
    }

    /**
     * @param kind la fila del mapa de errores
     * @param reason el detalle de la falla
     */
    record Rejected(RejectKind kind, String reason) implements TarballDownloadDecision {
    }
}
