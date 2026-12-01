package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Reads the attributes of PMD report elements, refusing anything malformed. */
final class FindingReader {

    /** Longest message kept per finding. */
    static final int MAX_MESSAGE = 300;

    private FindingReader() {
    }

    /**
     * Reads one violation, whose message is the element text; leaves the reader after the element's end tag.
     *
     * @param reader positioned on the start of a violation
     * @param file   file the violation belongs to
     * @return the finding
     * @throws XMLStreamException if the XML is broken
     * @throws PmdReportException if a required attribute is missing or wrong
     */
    static Finding read(XMLStreamReader reader, String file) throws XMLStreamException, PmdReportException {
        String className = reader.getAttributeValue(null, "class");
        String rule = required(reader, "rule");
        int begin = line(reader, "beginline");
        int end = line(reader, "endline");
        return new Finding(file, className == null ? "" : className, rule, begin, end,
                cut(reader.getElementText()), false);
    }

    /**
     * Reads one suppressed violation. PMD 7.10 writes it as a child of the root, with only the file, how it was
     * suppressed and the message: no rule, class or line. Leaves the reader after the element's end tag.
     *
     * @param reader positioned on the start of a suppressedviolation
     * @return the finding, with an empty rule and class and no lines
     * @throws XMLStreamException if the XML is broken
     * @throws PmdReportException if the file attribute is missing
     */
    static Finding readSuppressed(XMLStreamReader reader) throws XMLStreamException, PmdReportException {
        String file = required(reader, "filename");
        String message = reader.getAttributeValue(null, "msg");
        reader.getElementText();
        return new Finding(file, "", "", 0, 0, cut(message), true);
    }

    private static String cut(String message) {
        String text = message == null ? "" : message.strip();
        return text.length() > MAX_MESSAGE ? text.substring(0, MAX_MESSAGE) : text;
    }

    /**
     * Reads a mandatory, non blank attribute.
     *
     * @param reader    positioned on a start element
     * @param attribute attribute name
     * @return its value
     * @throws PmdReportException if absent or blank
     */
    static String required(XMLStreamReader reader, String attribute) throws PmdReportException {
        String value = reader.getAttributeValue(null, attribute);
        if (value == null || value.isBlank()) {
            throw invalid("<" + reader.getLocalName() + "> has no " + attribute, null);
        }
        return value;
    }

    /**
     * Builds the exception for an invalid report.
     *
     * @param message what is wrong
     * @param cause   underlying failure, may be null
     * @return the exception to throw
     */
    static PmdReportException invalid(String message, Throwable cause) {
        return new PmdReportException(CauseCode.RESULTS_INVALID, message, cause);
    }

    private static int line(XMLStreamReader reader, String attribute) throws PmdReportException {
        try {
            int value = Integer.parseInt(required(reader, attribute));
            if (value < 0) {
                throw invalid(attribute + " is negative", null);
            }
            return value;
        } catch (NumberFormatException e) {
            throw invalid(attribute + " is not a number", e);
        }
    }
}
