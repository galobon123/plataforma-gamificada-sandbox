package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive.PreparedInput;
import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import com.github.dockerjava.api.exception.NotFoundException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * A Java exercise whose base is an in-memory H2 database, graded by the real Java runner image: the student project
 * opens {@code jdbc:h2:mem:}, loads the {@code schema.sql} and {@code data.sql} that travel with the project, and the
 * hidden test counts the rows. It runs with the production container lifecycle: closed network, read-only root
 * filesystem and the limits of the runner. Opt-in with {@code -Dsandbox.docker.it=true}; skipped without a daemon or
 * the image.
 *
 * <p>Build the image from the repository root with
 * {@code docker build -f images/java21-runner/Dockerfile -t grader-agent-it-runner .} and run
 * {@code mvn -pl grader-agent -am verify -Dsandbox.docker.it=true -Dgrader.it.runner.image=grader-agent-it-runner
 * -Dtest=JavaH2RunnerIntegrationTest}.
 */
@EnabledIfSystemProperty(named = "sandbox.docker.it", matches = "true")
class JavaH2RunnerIntegrationTest {

    private static final String ROOT = "owner-repo-0123abc/";
    private static final String TESTS = "template/tests/generated/";
    private static final String SUITES = "{\"schema\":\"sandbox.runner.suites/v1\",\"suites\":"
            + "[{\"id\":\"database\",\"classes\":[\"ej.StudentsTest\"],\"timeout_seconds\":30}]}";

    private static final String SCHEMA = "CREATE TABLE students (id INT PRIMARY KEY, name VARCHAR(80) NOT NULL);\n";
    private static final String DATA = "INSERT INTO students VALUES (1, 'Ada');\nINSERT INTO students VALUES (2, 'Linus');\n"
            + "INSERT INTO students VALUES (3, 'Grace');\n";

    /** The student's class: it loads the two scripts from the classpath or, failing that, from the project folder. */
    private static final String STUDENTS = "package ej;\n"
            + "import java.io.InputStream;\n"
            + "import java.nio.charset.StandardCharsets;\n"
            + "import java.nio.file.Files;\n"
            + "import java.nio.file.Path;\n"
            + "import java.sql.Connection;\n"
            + "import java.sql.DriverManager;\n"
            + "import java.sql.ResultSet;\n"
            + "import java.sql.Statement;\n"
            + "public class Students {\n"
            + "  static String script(String name) throws Exception {\n"
            + "    try (InputStream in = Students.class.getResourceAsStream('/' + name)) {\n"
            + "      if (in != null) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }\n"
            + "    }\n"
            + "    return Files.readString(Path.of(\"src/main/resources\", name));\n"
            + "  }\n"
            + "  public static int count() throws Exception {\n"
            + "    try (Connection c = DriverManager.getConnection(\"jdbc:h2:mem:exercise\"); Statement s = c.createStatement()) {\n"
            + "      s.execute(script(\"schema.sql\"));\n"
            + "      s.execute(script(\"data.sql\"));\n"
            + "      try (ResultSet r = s.executeQuery(\"SELECT COUNT(*) FROM students\")) { r.next(); return r.getInt(1); }\n"
            + "    }\n"
            + "  }\n"
            + "}\n";

    private static final String TEST_SOURCE = "package ej;\n"
            + "import org.junit.jupiter.api.Test;\n"
            + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
            + "public class StudentsTest { @Test void countsTheRowsOfTheEmbeddedDatabase() throws Exception {"
            + " assertEquals(3, Students.count()); } }\n";

    private static DockerEngine engine;
    private static String imageId;
    private static Path workDir;

    @BeforeAll
    static void requireDockerAndImage() throws Exception {
        String image = System.getProperty("grader.it.runner.image", "grader-agent-it-runner");
        engine = DockerClients.connect();
        boolean cgroupV2 = false;
        try {
            engine.control().pingCmd().exec();
            imageId = engine.control().inspectImageCmd(image).exec().getId();
            cgroupV2 = "2".equals(String.valueOf(engine.control().infoCmd().exec().getRawValues().get("CgroupVersion")));
        } catch (NotFoundException e) {
            assumeTrue(false, "image " + image + " is not built");
        } catch (RuntimeException e) {
            assumeTrue(false, "no Docker daemon: " + e);
        }
        assumeTrue(cgroupV2, "the daemon does not use cgroup v2");
        workDir = Files.createTempDirectory("grader-agent-it");
    }

    @AfterAll
    static void cleanUp() throws IOException {
        if (workDir != null) {
            try (var paths = Files.walk(workDir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static byte[] hiddenTests() throws RunException {
        byte[] tarball = new Builder().file(ROOT + TESTS + "ej/StudentsTest.java", TEST_SOURCE)
                .file(ROOT + TESTS + "grading.yml", "secret: true").build();
        return TestsArchive.repack(tarball, TESTS);
    }

    private PreparedInput prepare(Builder project) throws RunException {
        PreparedInput input = SourceArchive.open(workDir);
        try {
            SourceArchive.fill(input, new ByteArrayInputStream(project.build()),
                    SUITES.getBytes(StandardCharsets.UTF_8));
        } catch (RunException e) {
            input.close();
            throw e;
        }
        return input;
    }

    private RunnerRun run(PreparedInput input, String hint) throws RunException {
        RunnerJob job = new RunnerJob(imageId, new RunnerLimits(1, 512, 200, 60), input.inputDir(),
                input.outputDir(), hint);
        return new RunnerContainer(engine, System.err).execute(job, hiddenTests());
    }

    private static long containersOf(String hint) {
        return engine.control().listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of("sandbox.job", hint)).exec().size();
    }

    @Test
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void aProjectWithAnEmbeddedH2BaseCompilesAndItsTestCountsTheRows() throws Exception {
        String hint = "it-h2-" + UUID.randomUUID().toString().substring(0, 8);
        Builder project = new Builder().dir("ej/").file("ej/Students.java", STUDENTS)
                .dir("src/").dir("src/main/").dir("src/main/resources/")
                .file("src/main/resources/schema.sql", SCHEMA).file("src/main/resources/data.sql", DATA);
        try (PreparedInput input = prepare(project)) {
            RunnerRun run = run(input, hint);

            assertThat(run.outcome()).as(run.evidence().toString()).isEqualTo(new RunnerOutcome.Exited(0));
            String results = Files.readString(input.outputDir().resolve("results.json"));
            System.out.println("H2 results.json: " + results);
            assertThat(results).contains("database").contains("PASSED").doesNotContain("FAILED");
        }
        assertThat(containersOf(hint)).isZero();
    }

    @Test
    @Timeout(value = 240, unit = TimeUnit.SECONDS)
    void aWrongSchemaFailsTheTestInsteadOfCrashingTheRunner() throws Exception {
        String hint = "it-h2-bad-" + UUID.randomUUID().toString().substring(0, 8);
        Builder project = new Builder().dir("ej/").file("ej/Students.java", STUDENTS)
                .dir("src/").dir("src/main/").dir("src/main/resources/")
                .file("src/main/resources/schema.sql", SCHEMA)
                .file("src/main/resources/data.sql", "INSERT INTO students VALUES (1, 'Ada');\n");
        try (PreparedInput input = prepare(project)) {
            RunnerRun run = run(input, hint);

            assertThat(run.outcome()).isEqualTo(new RunnerOutcome.Exited(0));
            assertThat(Files.readString(input.outputDir().resolve("results.json"))).contains("FAILED");
        }
        assertThat(containersOf(hint)).isZero();
    }
}
