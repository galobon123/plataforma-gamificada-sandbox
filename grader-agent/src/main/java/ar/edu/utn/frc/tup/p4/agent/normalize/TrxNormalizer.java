package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.io.ByteArrayInputStream;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Reads bounded, hostile TRX without external entities, messages or stack traces. */
public final class TrxNormalizer {
    /** Stable ordering of normalized test identities. */
    private final Comparator<TestRef> refOrder;

    /** Creates an isolated report reader. */
    public TrxNormalizer() {
        refOrder = Comparator.comparing(TestRef::className).thenComparing(TestRef::methodName);
    }

    /** Converts MSTest results and selects the configured suites.
     * @param bytes TRX content
     * @param suites manifest suites
     * @return normalized evidence, never an empty successful run
     * @throws InvalidTrxReportException for malformed, empty or inconsistent reports
     */
    // Parser causes may quote private/hostile XML; preserve only the failure type at this boundary.
    @SuppressWarnings({"PMD.AvoidCatchingGenericException", "PMD.PreserveStackTrace"})
    public NormalizedResult normalize(byte[] bytes, List<SuiteSpec> suites) throws InvalidTrxReportException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Element root = factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes)).getDocumentElement();
            if (!"TestRun".equals(root.getTagName())) {
                throw new IllegalArgumentException("not a TRX report");
            }
            Map<String, TestRef> definitions = definitions(root);
            NodeList counters = root.getElementsByTagName("Counters");
            if (counters.getLength() != 1 || Integer.parseInt(((Element) counters.item(0)).getAttribute("total"))
                    != root.getElementsByTagName("UnitTestResult").getLength()) {
                throw new IllegalArgumentException("inconsistent result count");
            }
            Map<TestRef, TestStatus> results = results(root, definitions);
            if (results.isEmpty()) {
                throw new IllegalArgumentException("no test results");
            }
            return SuiteSelection.select(results, suites);
        } catch (Exception failure) {
            throw new InvalidTrxReportException("TRX report is invalid or incomplete ("
                    + failure.getClass().getSimpleName() + ")");
        }
    }

    private static Map<String, TestRef> definitions(Element root) {
        Map<String, TestRef> definitions = new HashMap<>();
        NodeList nodes = root.getElementsByTagName("UnitTest");
        for (int index = 0; index < nodes.getLength(); index++) {
            Element test = (Element) nodes.item(index);
            TestRef ref = definition(test);
            if (ref.className().isBlank() || ref.methodName().isBlank()
                    || definitions.putIfAbsent(test.getAttribute("id"), ref) != null) {
                throw new IllegalArgumentException("invalid test definition");
            }
        }
        return definitions;
    }

    private static TestRef definition(Element test) {
        Element method = (Element) test.getElementsByTagName("TestMethod").item(0);
        return new TestRef(method.getAttribute("className"), method.getAttribute("name"));
    }

    private Map<TestRef, TestStatus> results(Element root, Map<String, TestRef> definitions) {
        Map<TestRef, TestStatus> results = new TreeMap<>(refOrder);
        NodeList nodes = root.getElementsByTagName("UnitTestResult");
        for (int index = 0; index < nodes.getLength(); index++) {
            Element test = (Element) nodes.item(index);
            TestRef ref = definitions.get(test.getAttribute("testId"));
            if (ref == null) {
                throw new IllegalArgumentException("unknown test id");
            }
            TestStatus status = switch (test.getAttribute("outcome")) {
                case "Passed" -> TestStatus.PASSED;
                case "Failed" -> TestStatus.FAILED;
                case "NotExecuted", "Inconclusive" -> TestStatus.SKIPPED;
                case "Error", "Timeout", "Aborted", "Pending", "Warning", "Disconnected", "NotRunnable",
                        "InProgress", "PassedButRunAborted" -> TestStatus.ERROR;
                default -> throw new IllegalArgumentException("unknown test outcome");
            };
            results.merge(ref, status, TrxNormalizer::worst);
        }
        return results;
    }

    private static TestStatus worst(TestStatus first, TestStatus second) {
        List<TestStatus> order = List.of(TestStatus.ERROR, TestStatus.FAILED, TestStatus.SKIPPED, TestStatus.PASSED);
        return order.indexOf(first) < order.indexOf(second) ? first : second;
    }
}
