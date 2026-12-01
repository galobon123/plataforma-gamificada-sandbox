package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.io.ByteArrayInputStream;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Reads the JUnit XML the console launcher writes for a Spring Boot exercise. Only the identity and the status of a
 * test are kept: messages, stack traces and system output never leave this class.
 */
public final class JUnitXmlNormalizer {

    /** Stable ordering of normalized test identities. */
    private final Comparator<TestRef> refOrder;

    /** Creates an isolated report reader. */
    public JUnitXmlNormalizer() {
        refOrder = Comparator.comparing(TestRef::className).thenComparing(TestRef::methodName);
    }

    /**
     * Converts the report and selects the configured suites.
     *
     * @param bytes  the JUnit XML
     * @param suites suites the manifest selected
     * @return normalized evidence, never an empty successful run
     * @throws InvalidJUnitReportException for malformed, empty or inconsistent reports
     */
    // Parser causes may quote private or hostile XML; preserve only the failure type at this boundary.
    @SuppressWarnings({"PMD.AvoidCatchingGenericException", "PMD.PreserveStackTrace"})
    public NormalizedResult normalize(byte[] bytes, List<SuiteSpec> suites) throws InvalidJUnitReportException {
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
            if (!"testsuites".equals(root.getTagName()) && !"testsuite".equals(root.getTagName())) {
                throw new IllegalArgumentException("not a JUnit report");
            }
            Map<TestRef, TestStatus> results = results(root);
            if (results.isEmpty()) {
                throw new IllegalArgumentException("no test results");
            }
            return SuiteSelection.select(results, suites);
        } catch (SuiteSelectionException missing) {
            // The text is built from the manifest (suite id and class names), never from the report.
            throw new UnreportedSuiteException(missing.getMessage());
        } catch (Exception failure) {
            throw new InvalidJUnitReportException("JUnit report is invalid or incomplete ("
                    + failure.getClass().getSimpleName() + ")");
        }
    }

    private Map<TestRef, TestStatus> results(Element root) {
        Map<TestRef, TestStatus> results = new TreeMap<>(refOrder);
        NodeList cases = root.getElementsByTagName("testcase");
        for (int index = 0; index < cases.getLength(); index++) {
            add(results, (Element) cases.item(index));
        }
        return results;
    }

    private static void add(Map<TestRef, TestStatus> results, Element test) {
        String className = test.getAttribute("classname");
        String methodName = plainMethod(test.getAttribute("name"));
        if (className.isBlank() || methodName.isBlank()) {
            throw new IllegalArgumentException("invalid test identity");
        }
        results.merge(new TestRef(className, methodName), status(test), JUnitXmlNormalizer::worst);
    }

    // JUnit reports a plain test as "method()". A teacher selects it by "method", and the TRX of the .NET runner
    // reports it the same way, so the parentheses are dropped: the identity of a test is its name, not its syntax.
    private static String plainMethod(String name) {
        return name.endsWith("()") ? name.substring(0, name.length() - 2) : name;
    }

    // A testcase carries at most one outcome child; any of them that is not a skip is a graded failure of the student.
    private static TestStatus status(Element test) {
        TestStatus status = TestStatus.PASSED;
        NodeList children = test.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            Node child = children.item(index);
            if (child.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            status = worst(status, switch (child.getNodeName()) {
                case "failure" -> TestStatus.FAILED;
                case "error" -> TestStatus.ERROR;
                case "skipped" -> TestStatus.SKIPPED;
                default -> TestStatus.PASSED;
            });
        }
        return status;
    }

    private static TestStatus worst(TestStatus first, TestStatus second) {
        List<TestStatus> order = List.of(TestStatus.ERROR, TestStatus.FAILED, TestStatus.SKIPPED, TestStatus.PASSED);
        return order.indexOf(first) < order.indexOf(second) ? first : second;
    }
}
