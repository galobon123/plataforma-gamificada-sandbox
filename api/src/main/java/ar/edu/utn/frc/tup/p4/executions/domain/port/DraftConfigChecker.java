package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.DraftConfigCheck;

/**
 * Valida un {@code grading.yml} borrador con las mismas reglas del despacho
 * (HU-9.2-T3). No lanza por un borrador inválido: lo devuelve como dato.
 */
public interface DraftConfigChecker {

    /**
     * @param gradingConfig el contenido del borrador
     * @return el resultado, con el perfil si es válido o la primera
     *         violación si no
     */
    DraftConfigCheck check(String gradingConfig);
}
