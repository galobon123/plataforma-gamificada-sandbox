package ar.edu.utn.frc.tup.p4.agent.analysis;

import java.util.List;

/**
 * What a PMD report says, before any scoring.
 *
 * @param version    the version attribute of the root element
 * @param findings   violations and suppressed violations
 * @param toolErrors count of error and configerror elements
 */
record PmdReport(String version, List<Finding> findings, int toolErrors) {

    /**
     * Number of distinct files that have at least one finding.
     *
     * @return the count
     */
    long filesWithFindings() {
        return findings.stream().map(Finding::file).distinct().count();
    }
}
