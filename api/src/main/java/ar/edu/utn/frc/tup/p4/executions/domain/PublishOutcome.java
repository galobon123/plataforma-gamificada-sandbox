package ar.edu.utn.frc.tup.p4.executions.domain;

/** Resultado de publicar un evento en el bus de la plataforma (issue #546). */
public enum PublishOutcome {

    /** El broker confirmó la publicación. */
    CONFIRMED,

    /** El broker no respondió a tiempo o está caído: reintentar tiene sentido, pero no ahora. */
    BROKER_UNAVAILABLE,

    /** El broker rechazó el registro (p.ej. demasiado grande): reintentar no lo arregla. */
    REJECTED
}
