package ar.edu.utn.frc.tup.p4.runner.result;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * Renders a {@link RunnerResults} as {@code results.json}, the file the agent reads after the run.
 *
 * <p>The JSON is generated with a library, never concatenated by hand: a tag with quotes or backslashes once broke
 * the output of the prototype. Keys are {@code snake_case}, like the rest of the Sandbox wire. The format is
 * versioned in {@link #SCHEMA} and pinned by a contract test against {@code contract/results-v1.example.json}.
 */
@SuppressWarnings("PMD.CommentSize")
public final class ResultsJsonWriter {

    /** Name of the file the agent looks for in the output directory. */
    public static final String FILE_NAME = "results.json";
    /** Version 1 of the schema, without stall or timing metrics. */
    public static final String SCHEMA_V1 = "sandbox.runner.results/v1";
    /** Version 2 of the schema, with cgroup v2 stall and wall clock metrics. */
    public static final String SCHEMA_V2 = "sandbox.runner.results/v2";
    /** Version of the format, written as the {@code schema} key so a reader can refuse what it does not know. */
    public static final String SCHEMA = SCHEMA_V1;

    /** Library that writes the JSON: it escapes every string, so no tag can break the document. */
    private final JsonMapper mapper;

    /**
     * Creates a writer whose keys are {@code snake_case}.
     */
    public ResultsJsonWriter() {
        this.mapper = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .build();
    }

    /**
     * Renders the results as compact JSON text.
     *
     * @param results what the runner found
     * @return the content of {@code results.json}
     */
    public String render(RunnerResults results) {
        boolean hasMetrics = results.suites().stream()
                .anyMatch(s -> s.cpuStallMs() != null || s.wallMs() != null);
        if (hasMetrics) {
            return mapper.writeValueAsString(FileDocumentV2.of(results));
        }
        return mapper.writeValueAsString(FileDocumentV1.of(results));
    }

    /**
     * Writes {@code results.json} into the output directory, creating the directory when it is missing.
     *
     * <p>The file appears complete or not at all: it is written to a temporary file in the same directory and
     * then moved over the final name, so a reader never sees half a document and a pre-existing file (or a link
     * planted at that name) is replaced, not followed.
     *
     * @param outputDir directory the agent will read
     * @param results   what the runner found
     * @return the path of the written file
     * @throws IOException if the directory cannot be created or the file cannot be written
     */
    public Path write(Path outputDir, RunnerResults results) throws IOException {
        Files.createDirectories(outputDir);
        Path target = outputDir.resolve(FILE_NAME);
        Path temporary = Files.createTempFile(outputDir, "results-", ".tmp");
        try {
            // getBytes replaces a lone surrogate with "?"; Files.writeString would throw and lose the whole run.
            Files.write(temporary, render(results).getBytes(StandardCharsets.UTF_8));
            makeReadableByTheAgent(temporary);
            removeDirectoryAt(target);
            move(temporary, target);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return target;
    }

    /**
     * A temporary file is created readable only by its owner, but the agent that reads the result is another
     * process, possibly with another user id. The file holds no secret (no message, no trace), so it is made
     * readable by everyone; only the owner can write it.
     *
     * @param file the temporary file that is about to become {@code results.json}
     * @throws IOException if the permissions cannot be set
     */
    private static void makeReadableByTheAgent(Path file) throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    /**
     * Removes a directory that stands where {@code results.json} must go. The code of the student runs with the same
     * user id and can plant one there; a move onto a directory fails, which ended the run with an infrastructure
     * failure that the student could provoke at will. Links inside it are deleted, never followed.
     *
     * @param target the path of {@code results.json}
     * @throws IOException if what is there cannot be deleted
     */
    private static void removeDirectoryAt(Path target) throws IOException {
        if (!Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        deleteTree(target);
    }

    /**
     * Deletes a directory tree without following links. Each directory gets its owner permissions back before it is
     * listed, because the student can plant one without read, write or execute permission and a plain tree walk opens
     * the directory before it could repair it.
     *
     * @param dir the directory to delete
     * @throws IOException if something inside cannot be deleted
     */
    private static void deleteTree(Path dir) throws IOException {
        makeOwnerWritableAndExecutable(dir);
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                children.add(child);
            }
        }
        for (Path child : children) {
            if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                deleteTree(child);
            } else {
                Files.delete(child);
            }
        }
        Files.delete(dir);
    }

    private static void makeOwnerWritableAndExecutable(Path path) {
        if (!FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            try {
                path.toFile().setWritable(true, true);
                path.toFile().setExecutable(true, true);
            } catch (Exception ignored) {
                // best effort
            }
            return;
        }
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS);
            Set<PosixFilePermission> updated = EnumSet.noneOf(PosixFilePermission.class);
            updated.addAll(perms);
            updated.add(PosixFilePermission.OWNER_READ);
            updated.add(PosixFilePermission.OWNER_WRITE);
            updated.add(PosixFilePermission.OWNER_EXECUTE);
            Files.setPosixFilePermissions(path, updated);
        } catch (Exception ignored) {
            // best effort
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Common interface for parsed or written documents across schema versions. */
    sealed interface Document permits FileDocumentV1, FileDocumentV2 {
        /**
         * Status of the compilation phase.
         *
         * @return compilation status
         */
        CompilationStatus compilationStatus();

        /**
         * The compilation failure reason, null when OK or omitted.
         *
         * @return compilation failure reason
         */
        String compilationReason();

        /**
         * Converts the document suites into runner suite results.
         *
         * @return list of suite results
         */
        List<SuiteResult> toSuiteResults();

        /**
         * Converts the document invocations into runner invocations.
         *
         * @return list of invocations
         */
        List<Invocation> toInvocations();
    }

    /**
     * Document format for schema v1.
     *
     * @param schema      schema identifier
     * @param compilation compilation status section
     * @param suites      executed suites
     * @param invocations individual test invocations
     */
    record FileDocumentV1(String schema, CompilationSection compilation, List<SuiteRecordV1> suites,
                          List<InvocationRecord> invocations) implements Document {

        static FileDocumentV1 of(RunnerResults results) {
            return new FileDocumentV1(
                    SCHEMA_V1,
                    new CompilationSection(results.compilation(), results.compilationReason()),
                    results.suites().stream().map(SuiteRecordV1::of).toList(),
                    results.invocations().stream().map(InvocationRecord::of).toList());
        }

        @Override
        public CompilationStatus compilationStatus() {
            return compilation.status();
        }

        @Override
        public String compilationReason() {
            return compilation.reason();
        }

        @Override
        public List<SuiteResult> toSuiteResults() {
            return suites.stream()
                    .map(s -> new SuiteResult(s.id(), s.status(),
                            s.discovered().stream().map(d -> new TestId(d.className(), d.methodName())).toList()))
                    .toList();
        }

        @Override
        public List<Invocation> toInvocations() {
            return invocations.stream()
                    .map(r -> new Invocation(r.suite(), new TestId(r.className(), r.methodName()), r.tags(), r.status()))
                    .toList();
        }
    }

    /**
     * Suite record for schema v1.
     *
     * @param id         suite identifier
     * @param status     suite outcome status
     * @param discovered discovered tests
     */
    record SuiteRecordV1(String id, SuiteStatus status, List<TestIdRecord> discovered) {

        static SuiteRecordV1 of(SuiteResult suite) {
            return new SuiteRecordV1(suite.id(), suite.status(),
                    suite.discovered().stream().map(TestIdRecord::of).toList());
        }
    }

    /**
     * Document format for schema v2 with stall and wall clock metrics.
     *
     * @param schema      schema identifier
     * @param compilation compilation status section
     * @param suites      executed suites with metrics
     * @param invocations individual test invocations
     */
    record FileDocumentV2(String schema, CompilationSection compilation, List<SuiteRecordV2> suites,
                          List<InvocationRecord> invocations) implements Document {

        static FileDocumentV2 of(RunnerResults results) {
            return new FileDocumentV2(
                    SCHEMA_V2,
                    new CompilationSection(results.compilation(), results.compilationReason()),
                    results.suites().stream().map(SuiteRecordV2::of).toList(),
                    results.invocations().stream().map(InvocationRecord::of).toList());
        }

        @Override
        public CompilationStatus compilationStatus() {
            return compilation.status();
        }

        @Override
        public String compilationReason() {
            return compilation.reason();
        }

        @Override
        public List<SuiteResult> toSuiteResults() {
            return suites.stream()
                    .map(s -> new SuiteResult(s.id(), s.status(),
                            s.discovered().stream().map(d -> new TestId(d.className(), d.methodName())).toList(),
                            s.cpuStallMs(), s.wallMs()))
                    .toList();
        }

        @Override
        public List<Invocation> toInvocations() {
            return invocations.stream()
                    .map(r -> new Invocation(r.suite(), new TestId(r.className(), r.methodName()), r.tags(), r.status()))
                    .toList();
        }
    }

    /**
     * Suite record for schema v2.
     *
     * @param id         suite identifier
     * @param status     suite outcome status
     * @param discovered discovered tests
     * @param cpuStallMs CPU pressure stall time in milliseconds
     * @param wallMs     elapsed wall clock time in milliseconds
     */
    record SuiteRecordV2(String id, SuiteStatus status, List<TestIdRecord> discovered,
                         long cpuStallMs, long wallMs) {

        static SuiteRecordV2 of(SuiteResult suite) {
            long stall = suite.cpuStallMs() != null ? suite.cpuStallMs() : 0L;
            long wall = suite.wallMs() != null ? suite.wallMs() : 0L;
            return new SuiteRecordV2(suite.id(), suite.status(),
                    suite.discovered().stream().map(TestIdRecord::of).toList(),
                    stall, wall);
        }
    }

    /**
     * Discovered test record in results.json.
     *
     * @param className  class name of the test
     * @param methodName method name of the test
     */
    record TestIdRecord(String className, String methodName) {

        static TestIdRecord of(TestId test) {
            return new TestIdRecord(test.className(), test.methodName());
        }
    }

    /**
    /**
     * The {@code compilation} object in results.json.
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    static final class CompilationSection {

        /** Status of the compilation. */
        private final CompilationStatus compilationStatus;

        /** Optional closed reason when compilation fails. */
        private String failureReason;

        @com.fasterxml.jackson.annotation.JsonCreator
        CompilationSection(@com.fasterxml.jackson.annotation.JsonProperty("status") CompilationStatus status) {
            this.compilationStatus = status;
        }

        CompilationSection(CompilationStatus status, String reason) {
            this.compilationStatus = status;
            this.failureReason = reason;
        }

        @com.fasterxml.jackson.annotation.JsonProperty("status")
        CompilationStatus status() {
            return compilationStatus;
        }

        @com.fasterxml.jackson.annotation.JsonProperty("reason")
        String reason() {
            return failureReason;
        }

        void setReason(String reason) {
            this.failureReason = reason;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof CompilationSection that)) {
                return false;
            }
            return compilationStatus == that.compilationStatus && java.util.Objects.equals(failureReason, that.failureReason);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(compilationStatus, failureReason);
        }
    }

    /**
     * One line of {@code invocations}: the test is flattened into {@code class_name} and {@code method_name}.
     *
     * @param suite      identifier of the suite that ran it
     * @param className  fully qualified name of the test class
     * @param methodName name of the test method
     * @param tags       JUnit tags of the method, possibly empty
     * @param status     outcome of this invocation
     */
    record InvocationRecord(String suite, String className, String methodName, List<String> tags,
                            InvocationStatus status) {

        static InvocationRecord of(Invocation invocation) {
            return new InvocationRecord(invocation.suite(), invocation.test().className(),
                    invocation.test().methodName(), invocation.tags(), invocation.status());
        }
    }
}
