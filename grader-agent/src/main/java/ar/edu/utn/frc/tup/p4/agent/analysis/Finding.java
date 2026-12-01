package ar.edu.utn.frc.tup.p4.agent.analysis;

/**
 * One rule violation reported by the tool, evidence for the professor.
 *
 * @param file       path of the analysed file
 * @param className  class the violation belongs to, empty when unknown
 * @param rule       rule name
 * @param beginLine  first line of the violation
 * @param endLine    last line of the violation
 * @param message    short message, cut to a fixed length
 * @param suppressed whether the student suppressed it in the source
 */
public record Finding(String file, String className, String rule, int beginLine, int endLine,
        String message, boolean suppressed) {
}
