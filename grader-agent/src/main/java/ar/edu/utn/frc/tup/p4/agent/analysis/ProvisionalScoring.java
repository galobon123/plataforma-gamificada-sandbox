package ar.edu.utn.frc.tup.p4.agent.analysis;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** The one place that turns findings into a score, so it can be replaced alone. */
final class ProvisionalScoring {

    /** Decimals of the ratio (D50). */
    private static final int SCALE = 4;

    private ProvisionalScoring() {
    }

    /**
     * Computes the score ratio.
     *
     * <p>provisional: pending agreement with the Motor via Practical (HU-12.3-T1).
     * {@code score_ratio = files without findings / files analysed}, HALF_UP to
     * 4 decimals. A file counts once however many findings it has.
     *
     * @param filesAnalysed      files the tool analysed, at least 1
     * @param filesWithFindings  files with at least one finding, at most filesAnalysed
     * @return the ratio between 0 and 1
     */
    static BigDecimal scoreRatio(int filesAnalysed, long filesWithFindings) {
        return BigDecimal.valueOf(filesAnalysed - filesWithFindings)
                .divide(BigDecimal.valueOf(filesAnalysed), SCALE, RoundingMode.HALF_UP);
    }
}
