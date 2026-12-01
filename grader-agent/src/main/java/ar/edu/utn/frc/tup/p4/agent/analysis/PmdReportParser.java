package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads a PMD 7 XML report. The report comes out of the student's container,
 * so it is hostile input: no DTD, no entities, bounded size and count, and
 * anything unexpected invalidates the whole report (no partial grading).
 */
final class PmdReportParser {

    /** Most bytes of report accepted. */
    static final int MAX_BYTES = 5 * 1024 * 1024;
    /** Most findings accepted. */
    static final int MAX_FINDINGS = 5000;
    /** Longest message kept per finding. */
    static final int MAX_MESSAGE = FindingReader.MAX_MESSAGE;

    /** Depth of the root element. */
    private static final int ROOT = 1;
    /** Depth of file, error, configerror and suppressedviolation. */
    private static final int CHILD = 2;
    /** Depth of a violation: pmd, file, violation. */
    private static final int VIOLATION = 3;

    /** Findings read so far. */
    private final List<Finding> findings = new ArrayList<>();
    /** Version of the tool, from the root element. */
    private String version = "";
    /** File being read, empty outside a file element. */
    private String file = "";
    /** Count of error and configerror elements. */
    private int toolErrors;
    /** Depth of the element being read. */
    private int depth;

    private PmdReportParser() {
    }

    /**
     * Parses the report.
     *
     * @param xml the raw report
     * @return the findings and the tool version
     * @throws PmdReportException if the report is invalid or over a bound
     */
    static PmdReport parse(byte[] xml) throws PmdReportException {
        if (xml.length > MAX_BYTES) {
            throw new PmdReportException(CauseCode.RESULTS_TOO_LARGE, "PMD report is over " + MAX_BYTES + " bytes");
        }
        try {
            XMLStreamReader reader = factory().createXMLStreamReader(new ByteArrayInputStream(xml));
            try {
                return new PmdReportParser().read(reader);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException | IllegalArgumentException e) {
            throw FindingReader.invalid("PMD report is not valid XML", e);
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        return factory;
    }

    private PmdReport read(XMLStreamReader reader) throws XMLStreamException, PmdReportException {
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                throw FindingReader.invalid("PMD report must not declare a DTD or entities", null);
            }
            if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
                if (depth == ROOT) {
                    file = "";
                }
            } else if (event == XMLStreamConstants.START_ELEMENT) {
                depth++;
                start(reader);
            }
        }
        if (version.isEmpty()) {
            throw FindingReader.invalid("PMD report is empty", null);
        }
        return new PmdReport(version, findings, toolErrors);
    }

    private void start(XMLStreamReader reader) throws XMLStreamException, PmdReportException {
        String name = reader.getLocalName();
        if (depth == ROOT && "pmd".equals(name)) {
            version = FindingReader.required(reader, "version");
        } else if (depth == CHILD && "file".equals(name)) {
            file = FindingReader.required(reader, "name");
        } else if (depth == CHILD && ("error".equals(name) || "configerror".equals(name))) {
            toolErrors++;
        } else if (depth == CHILD && "suppressedviolation".equals(name)) {
            addFinding(FindingReader.readSuppressed(reader));
        } else if (depth == VIOLATION && !file.isEmpty() && "violation".equals(name)) {
            addFinding(FindingReader.read(reader, file));
        } else {
            throw FindingReader.invalid("unexpected element <" + name + ">", null);
        }
    }

    private void addFinding(Finding finding) throws PmdReportException {
        if (findings.size() == MAX_FINDINGS) {
            throw new PmdReportException(CauseCode.RESULTS_TOO_LARGE,
                    "PMD report has more than " + MAX_FINDINGS + " findings");
        }
        findings.add(finding);
        // The finding was read up to its end tag.
        depth--;
    }
}
