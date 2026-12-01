package ar.edu.utn.frc.tup.p4.agent.manifest;

import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesFile;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesJsonWriter;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesSpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the suites of a manifest into the model of the runner. */
final class ManifestSuites {

    /** Keys of a suite, as the runner reads them; {@code component_id} only in a schema-version 2 manifest. */
    static final Set<String> SUITE_KEYS = Set.of("id", "classes", "methods", "timeout_seconds", "component_id");

    private ManifestSuites() {
    }

    /**
     * Reads the {@code suites} array.
     *
     * @param root the document
     * @return the suites, validated by the runner records
     * @throws ManifestException if a suite breaks the format
     */
    static SuitesSpec read(Fields root) throws ManifestException {
        List<SuiteSpec> parsed = new ArrayList<>();
        for (Fields suite : root.objects("suites", SUITE_KEYS)) {
            parsed.add(suite(suite, "suites[" + parsed.size() + "]"));
        }
        return buildSuitesSpec(parsed);
    }

    /**
     * Reads the {@code suites} array of a Vitest job: {@code classes} are the test files and {@code methods} the
     * {@code describe > it} names.
     *
     * @param root the document
     * @return the suites, at least one
     * @throws ManifestException if a suite breaks the format
     */
    static List<VitestSuite> readVitest(Fields root) throws ManifestException {
        List<VitestSuite> parsed = new ArrayList<>();
        for (Fields suite : root.objects("suites", SUITE_KEYS)) {
            parsed.add(vitestSuite(suite, "suites[" + parsed.size() + "]"));
        }
        if (parsed.isEmpty()) {
            throw new ManifestException("suites must hold at least one suite");
        }
        return parsed;
    }

    static ManifestGrading readPerComponent(Fields root, Overlay overlay, Map<String, RunnerKind> kindByComponent)
            throws ManifestException {
        List<SuiteSpec> plain = new ArrayList<>();
        List<VitestSuite> vitest = new ArrayList<>();
        int index = 0;
        for (Fields suite : root.objects("suites", SUITE_KEYS)) {
            String where = "suites[" + index + "]";
            index++;
            String componentId = suite.text("component_id");
            RunnerKind kind = kindByComponent.get(componentId);
            if (kind == null) {
                throw new ManifestException(where + ": component_id is not a selected component");
            }
            if (kind == RunnerKind.VITEST) {
                vitest.add(vitestSuite(suite, where));
            } else {
                plain.add(suite(suite, where));
            }
        }
        if (plain.isEmpty() && vitest.isEmpty()) {
            throw new ManifestException("suites must hold at least one suite");
        }
        SuitesSpec plainSpec = plain.isEmpty() ? null : buildSuitesSpec(plain);
        return new ManifestGrading(overlay, plainSpec, vitest);
    }

    private static SuitesSpec buildSuitesSpec(List<SuiteSpec> parsed) throws ManifestException {
        try {
            SuitesSpec spec = new SuitesSpec(parsed);
            if (SuitesJsonWriter.render(spec).length > SuitesFile.MAX_BYTES) {
                throw new ManifestException("suites render to more than " + SuitesFile.MAX_BYTES + " bytes");
            }
            return spec;
        } catch (IllegalArgumentException e) {
            throw new ManifestException("suites: " + e.getMessage(), e);
        }
    }

    private static VitestSuite vitestSuite(Fields suite, String where) throws ManifestException {
        try {
            return new VitestSuite(suite.text("id"), suite.texts("classes", true),
                    suite.texts("methods", false), Duration.ofSeconds(suite.whole("timeout_seconds")));
        } catch (IllegalArgumentException e) {
            throw new ManifestException(where + ": " + e.getMessage(), e);
        }
    }

    private static SuiteSpec suite(Fields suite, String where) throws ManifestException {
        String id = suite.text("id");
        List<String> classes = suite.texts("classes", true);
        List<String> methods = suite.texts("methods", false);
        long seconds = suite.whole("timeout_seconds");
        try {
            return new SuiteSpec(id, classes, methods, Duration.ofSeconds(seconds));
        } catch (IllegalArgumentException e) {
            throw new ManifestException(where + ": " + e.getMessage(), e);
        }
    }
}
