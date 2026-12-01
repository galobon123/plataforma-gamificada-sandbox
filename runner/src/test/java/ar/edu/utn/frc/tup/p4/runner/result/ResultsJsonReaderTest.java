package ar.edu.utn.frc.tup.p4.runner.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The reader is the agent's side of the {@code results.json} contract (HU-4.4): it must read back exactly what
 * {@link ResultsJsonWriter} writes, and the v1 example of the contract.
 */
class ResultsJsonReaderTest {

    private final ResultsJsonReader reader = new ResultsJsonReader();
    private final ResultsJsonWriter writer = new ResultsJsonWriter();

    /** Same values as {@code contract/results-v1.example.json}. */
    private static RunnerResults exampleResults() {
        TestId adds = new TestId("fixture.AddTest", "adds");
        TestId addsEach = new TestId("fixture.AddTest", "addsEachValue");
        TestId loop = new TestId("fixture.LoopTest", "neverEnds");
        return new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("calculator", SuiteStatus.COMPLETED, List.of(adds, addsEach)),
                        new SuiteResult("slow", SuiteStatus.TIMEOUT, List.of(loop))),
                List.of(new Invocation("calculator", adds, List.of("fast"), InvocationStatus.PASSED),
                        new Invocation("calculator", addsEach, List.of(), InvocationStatus.PASSED),
                        new Invocation("calculator", addsEach, List.of(), InvocationStatus.FAILED)));
    }

    private static byte[] golden() throws IOException {
        try (InputStream in = ResultsJsonReaderTest.class.getResourceAsStream("/contract/results-v1.example.json")) {
            return in.readAllBytes();
        }
    }

    private RunnerResults roundTrip(RunnerResults results) throws InvalidResultsException {
        return reader.parse(writer.render(results).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsTheV1ExampleOfTheContract() throws Exception {
        assertThat(reader.parse(golden())).isEqualTo(exampleResults());
    }

    @Test
    void readsBackWhatTheWriterWrites() throws Exception {
        assertThat(roundTrip(exampleResults())).isEqualTo(exampleResults());
    }

    @Test
    void readsBackAFailedCompilationWithReason() throws Exception {
        RunnerResults failed = new RunnerResults(
                CompilationStatus.FAILED, "timed_out", List.of(), List.of());

        assertThat(roundTrip(failed)).isEqualTo(failed);
    }

    @Test
    void readsBackAFailedCompilation() throws Exception {
        RunnerResults failed = new RunnerResults(CompilationStatus.FAILED, List.of(), List.of());

        assertThat(roundTrip(failed)).isEqualTo(failed);
    }

    @Test
    void tagsWithQuotesAndBackslashesSurviveARoundTrip() throws Exception {
        TestId test = new TestId("fixture.TagTest", "tagged");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.COMPLETED, List.of(test))),
                List.of(new Invocation("s", test, List.of("say \"hi\"", "back\\slash", "line\nbreak"),
                        InvocationStatus.PASSED)));

        assertThat(roundTrip(results)).isEqualTo(results);
    }

    @Test
    void nonAsciiNamesSurviveARoundTrip() throws Exception {
        TestId test = new TestId("ejercicio.CálculoTest", "sumaÑandú");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("básicos", SuiteStatus.COMPLETED, List.of(test))),
                List.of(new Invocation("básicos", test, List.of("lento", "日本"), InvocationStatus.PASSED)));

        assertThat(roundTrip(results)).isEqualTo(results);
    }

    @Test
    void readsEveryStatusOfASuiteAndOfAnInvocation() throws Exception {
        TestId a = new TestId("p.T", "a");
        TestId b = new TestId("p.T", "b");
        TestId c = new TestId("p.T", "c");
        TestId d = new TestId("p.T", "d");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("done", SuiteStatus.COMPLETED, List.of(a, b, c, d)),
                        new SuiteResult("oom", SuiteStatus.OOM, List.of()),
                        new SuiteResult("broken", SuiteStatus.ERROR, List.of())),
                List.of(new Invocation("done", a, List.of(), InvocationStatus.PASSED),
                        new Invocation("done", b, List.of(), InvocationStatus.FAILED),
                        new Invocation("done", c, List.of(), InvocationStatus.ERROR),
                        new Invocation("done", d, List.of(), InvocationStatus.SKIPPED)));

        assertThat(roundTrip(results)).isEqualTo(results);
    }

    @Test
    void v2RoundTripWithStallAndWallMetrics() throws Exception {
        TestId test = new TestId("fixture.SlowTest", "slowMethod");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("slow", SuiteStatus.TIMEOUT, List.of(test), 1500L, 5000L)),
                List.of(new Invocation("slow", test, List.of(), InvocationStatus.ERROR)));

        RunnerResults actual = roundTrip(results);
        assertThat(actual).isEqualTo(results);
        assertThat(actual.suites().get(0).cpuStallMs()).isEqualTo(1500L);
        assertThat(actual.suites().get(0).wallMs()).isEqualTo(5000L);
    }
}
