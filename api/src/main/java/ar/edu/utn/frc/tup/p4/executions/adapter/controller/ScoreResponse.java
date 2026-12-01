package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Puntaje de los tests del Sandbox (HU-7.1-T4). Es la nota de los tests,
 * no necesariamente la final: G05 puede combinarla con otros criterios.
 * @param earned puntos obtenidos
 * @param max puntos posibles
 */
public record ScoreResponse(BigDecimal earned, BigDecimal max) {

    /** score_ratio travels with four decimals (D50). */
    private static final int RATIO_SCALE = 4;

    /**
     * @param earned puntos obtenidos, nulo si todavía no se puntuó
     * @param max puntos posibles, nulo si todavía no se puntuó
     * @return el puntaje, o nulo si falta alguna de las dos partes
     */
    static ScoreResponse of(final BigDecimal earned, final BigDecimal max) {
        return earned == null || max == null ? null : new ScoreResponse(earned, max);
    }

    /**
     * Not named as an accessor so Jackson does not add it to the score object.
     * @return earned / max between 0 and 1, rounded half up to four decimals (HU-12.2-T3, D50)
     */
    BigDecimal toRatio() {
        return earned.divide(max, RATIO_SCALE, RoundingMode.HALF_UP);
    }
}
