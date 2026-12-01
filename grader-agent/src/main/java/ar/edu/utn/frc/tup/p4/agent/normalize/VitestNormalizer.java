package ar.edu.utn.frc.tup.p4.agent.normalize;

import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.result.Compilation;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedTest;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * From the {@code junit.xml} of Vitest and the suites of the manifest to the normalized result the agent publishes.
 *
 * <p>The report is the JUnit XML of Vitest ({@code <testsuites>/<testsuite>/<testcase>}): {@code classname} is the
 * test file and {@code name} is the {@code describe > it} path, which are the {@code classes} and the {@code methods}
 * of a Vitest suite (contract section 4.2). Vitest runs every test of the bundle, so a suite picks its tests out of the
 * report: the tests of its files, or only those whose name it lists. A test belongs to every suite that picks it, as
 * with the Java runner.
 *
 * <p>The report is hostile input (the student's code writes next to it): the parser refuses DOCTYPE and external
 * entities, so it cannot be made to read files or expand an entity bomb.
 */
public final class VitestNormalizer {

    /** Order of the tests of a suite: file, then name. */
    private final Comparator<TestRef> refOrder;

    /** The statuses of a repeated test, the one that decides first. */
    private static final List<TestStatus> WORST_FIRST = List.of(TestStatus.ERROR, TestStatus.FAILED,
            TestStatus.PASSED, TestStatus.SKIPPED);
    /** Prefix some reporters leave on a relative path. */
    private static final String CURRENT_DIR = "./";

    /** Creates a normalizer. */
    public VitestNormalizer() {
        refOrder = Comparator.comparing(TestRef::className).thenComparing(TestRef::methodName);
    }

    /**
     * Normalizes a report whose run finished.
     *
     * @param junitXml the bytes of {@code junit.xml}
     * @param suites   the suites of the manifest, in order
     * @return the result, or empty when the report has no test at all
     * @throws InvalidVitestReportException if the report is not well-formed JUnit XML
     */
    public Optional<NormalizedResult> normalize(byte[] junitXml, List<VitestSuite> suites)
            throws InvalidVitestReportException {
        List<ReportedTest> reported = read(junitXml);
        if (reported.isEmpty()) {
            return Optional.empty();
        }
        List<NormalizedSuite> normalizedSuites = new ArrayList<>();
        List<NormalizedTest> tests = new ArrayList<>();
        for (VitestSuite suite : suites) {
            Map<TestRef, TestStatus> picked = pick(suite, reported);
            normalizedSuites.add(new NormalizedSuite(suite.id(),
                    picked.isEmpty() ? SuiteState.ERROR : SuiteState.COMPLETED, List.copyOf(picked.keySet())));
            picked.forEach((ref, status) -> tests.add(new NormalizedTest(suite.id(), ref, List.of(), status)));
        }
        return Optional.of(new NormalizedResult(new Compilation(CompilationState.OK),
                normalizedSuites, tests));
    }

    /**
     * The result of a run that ended before the tests could finish: every suite has the same state and no test.
     *
     * @param suites the suites of the manifest
     * @param state  how the run ended for every suite
     * @return the result
     */
    public NormalizedResult unfinished(List<VitestSuite> suites, SuiteState state) {
        List<NormalizedSuite> ended = suites.stream()
                .map(suite -> new NormalizedSuite(suite.id(), state, List.of())).toList();
        return new NormalizedResult(new Compilation(CompilationState.OK), ended, List.of());
    }

    /**
     * The result of a project whose files do not even parse: a grade, not an infrastructure failure.
     *
     * @param reason why it failed
     * @return the result, without suites or tests
     */
    public NormalizedResult notRunnable(String reason) {
        return new NormalizedResult(new Compilation(CompilationState.FAILED, reason), List.of(), List.of());
    }

    // The tests the suite picks, sorted by file and name, each with the worst status of its repetitions.
    private Map<TestRef, TestStatus> pick(VitestSuite suite, List<ReportedTest> reported) {
        Set<String> files = Set.copyOf(suite.files());
        Map<TestRef, TestStatus> picked = new TreeMap<>(refOrder);
        reported.stream()
                .filter(test -> files.contains(test.file()))
                .filter(test -> suite.names().isEmpty() || suite.names().contains(test.name()))
                .forEach(test -> picked.merge(new TestRef(test.file(), test.name()), test.status(),
                        VitestNormalizer::worst));
        return picked;
    }

    // ERROR over FAILED over PASSED over SKIPPED: a test skipped once and passed once passed.
    private static TestStatus worst(TestStatus left, TestStatus right) {
        return WORST_FIRST.indexOf(left) <= WORST_FIRST.indexOf(right) ? left : right;
    }

    private static List<ReportedTest> read(byte[] junitXml) throws InvalidVitestReportException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Element root = factory.newDocumentBuilder().parse(new ByteArrayInputStream(junitXml))
                    .getDocumentElement();
            List<ReportedTest> tests = new ArrayList<>();
            NodeList cases = root.getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength(); i++) {
                tests.add(toTest((Element) cases.item(i)));
            }
            return tests;
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw notWellFormed(e);
        }
    }

    // The message of the parser can quote the report, which the student writes: the cause is not chained.
    private static InvalidVitestReportException notWellFormed(Exception failure) {
        return new InvalidVitestReportException("junit.xml is not a well-formed report ("
                + failure.getClass().getSimpleName() + ")");
    }

    private static ReportedTest toTest(Element testcase) {
        String file = testcase.getAttribute("classname");
        return new ReportedTest(file.startsWith(CURRENT_DIR) ? file.substring(CURRENT_DIR.length()) : file,
                testcase.getAttribute("name"), statusOf(testcase));
    }

    private static TestStatus statusOf(Element testcase) {
        TestStatus status = TestStatus.PASSED;
        for (Node child = testcase.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element) {
                status = switch (element.getTagName()) {
                    case "error" -> TestStatus.ERROR;
                    case "failure" -> status == TestStatus.ERROR ? status : TestStatus.FAILED;
                    case "skipped" -> status == TestStatus.PASSED ? TestStatus.SKIPPED : status;
                    default -> status;
                };
            }
        }
        return status;
    }

    /**
     * One {@code <testcase>} of the report.
     *
     * @param file   the test file ({@code classname})
     * @param name   the {@code describe > it} path
     * @param status how it ended
     */
    private record ReportedTest(String file, String name, TestStatus status) {
    }
}
