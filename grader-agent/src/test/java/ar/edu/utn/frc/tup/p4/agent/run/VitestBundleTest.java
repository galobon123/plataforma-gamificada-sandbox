package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The bundle of a Vitest job: the JavaScript of the student with the hidden tests laid over it. */
class VitestBundleTest {

    private static final String ROOT = "owner-repo-0123abc/";
    private static final byte[] NO_TESTS = new Builder().build();

    private static byte[] tests(String name, String content) {
        return new Builder().file(name, content).build();
    }

    private static Map<String, String> assembled(byte[] source, byte[] tests) throws RunException {
        return TarFixtures.files(VitestBundle.assemble(source, tests));
    }

    @Test
    void keepsTheJavaScriptOfTheStudentWithoutTheGithubPrefix() throws RunException {
        byte[] source = new Builder()
                .dir(ROOT)
                .file(ROOT + "src/sum.js", "exports.sum = (a, b) => a + b")
                .file(ROOT + "lib/esm.mjs", "export {}")
                .file(ROOT + "lib/old.cjs", "module.exports = {}")
                .file(ROOT + "README.md", "# no")
                .file(ROOT + "package.json", "{}")
                .file(ROOT + "data/users.json", "[]")
                .file(ROOT + "src/types.ts", "export {}")
                .build();

        assertThat(assembled(source, tests("generated.test.js", "hidden"))).containsOnlyKeys(
                "src/sum.js", "lib/esm.mjs", "lib/old.cjs", "src/types.ts", "data/users.json", "generated.test.js");
    }

    @Test
    void keepsTheStylesDataAndPagesAFrontendImportsButNotTheProjectConfiguration() throws RunException {
        byte[] source = new Builder()
                .file(ROOT + "src/main.js", "import './app.css'; import data from './data.json';")
                .file(ROOT + "src/app.css", ".app { color: red }")
                .file(ROOT + "src/data.json", "{\"label\":\"Click\"}")
                .file(ROOT + "index.html", "<div id=\"app\"></div>")
                .file(ROOT + "package.json", "{\"type\":\"module\"}")
                .file(ROOT + "package-lock.json", "{}")
                .file(ROOT + "tsconfig.json", "{}")
                .file(ROOT + "tsconfig.app.json", "{}")
                .file(ROOT + "jsconfig.json", "{}")
                .file(ROOT + "logo.png", "png")
                .build();

        Map<String, String> files = assembled(source, NO_TESTS);

        assertThat(files).containsOnlyKeys("src/main.js", "src/app.css", "src/data.json", "index.html");
        assertThat(files).containsEntry("src/app.css", ".app { color: red }");
    }

    @Test
    void aProjectWithOnlyStylesAndDataIsRefused() {
        byte[] source = new Builder()
                .file(ROOT + "src/app.css", ".app {}")
                .file(ROOT + "src/data.json", "[]")
                .build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("no Node source");
    }

    @Test
    void aHiddenTestReplacesTheFileOfTheStudentAtTheSamePath() throws RunException {
        byte[] source = new Builder().file(ROOT + "generated.test.js", "student version").build();

        Map<String, String> files = assembled(source, tests("generated.test.js", "hidden version"));

        assertThat(files).containsExactly(Map.entry("generated.test.js", "hidden version"));
    }

    @Test
    void theOwnTestFilesOfTheStudentDoNotJoinTheSuite() throws RunException {
        byte[] source = new Builder()
                .file(ROOT + "sum.js", "x")
                .file(ROOT + "sum.test.js", "student test")
                .file(ROOT + "sum.spec.mjs", "student spec")
                .build();

        assertThat(assembled(source, NO_TESTS)).containsOnlyKeys("sum.js");
    }

    @Test
    void trustedTypeScriptTestsSelectTypeCheckingWithoutAdmittingStudentTests() throws RunException {
        byte[] source = new Builder()
                .file(ROOT + "src/index.ts", "export const answer = 42")
                .file(ROOT + "src/helper.mts", "export const helper = 1")
                .file(ROOT + "visible/index.test.ts", "student test")
                .file(ROOT + "tests/hidden/index.test.ts", "forged hidden test")
                .file(ROOT + ".sandbox-typescript", "forged marker")
                .build();

        assertThat(assembled(source, tests("hidden/index.test.ts", "trusted hidden test"))).containsOnlyKeys(
                "src/index.ts", "src/helper.mts", "hidden/index.test.ts", ".sandbox-typescript");
    }

    @Test
    void javaScriptTestsDoNotSelectTypeChecking() throws RunException {
        byte[] source = new Builder().file(ROOT + "src/index.js", "export const answer = 42")
                .file(ROOT + "src/unused.ts", "const bad: number = 'invalid'").build();

        assertThat(assembled(source, tests("hidden/index.test.js", "trusted hidden test"))).containsOnlyKeys(
                "src/index.js", "src/unused.ts", "hidden/index.test.js");
    }

    @Test
    void nodeModulesAndDotDirectoriesAreLeftOut() throws RunException {
        byte[] source = new Builder()
                .file(ROOT + "index.js", "x")
                .file(ROOT + "node_modules/left-pad/index.js", "x")
                .file(ROOT + "frontend/node_modules/a/b.js", "x")
                .file(ROOT + ".github/scripts/ci.js", "x")
                .file(ROOT + ".eslintrc.cjs", "module.exports = {}")
                .build();

        assertThat(assembled(source, NO_TESTS)).containsOnlyKeys("index.js", ".eslintrc.cjs");
    }

    @Test
    void readsAGzipTarball() throws RunException {
        byte[] source = new Builder().file(ROOT + "index.js", "x").buildGzip();

        assertThat(assembled(source, NO_TESTS)).containsOnlyKeys("index.js");
    }

    @Test
    void linksAreNotFollowed() throws RunException {
        byte[] source = new Builder().file(ROOT + "index.js", "x").symlink(ROOT + "link.js", "/etc/passwd").build();

        assertThat(assembled(source, NO_TESTS)).containsOnlyKeys("index.js");
    }

    @Test
    void aProjectWithoutJavaScriptIsRefused() {
        byte[] source = new Builder().file(ROOT + "README.md", "x").build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("no Node source");
    }

    @Test
    void aProjectWithMoreFilesThanTheSupervisorAcceptsIsRefusedNotCut() {
        Builder source = new Builder();
        for (int i = 0; i <= VitestBundle.MAX_ENTRIES; i++) {
            source.file(ROOT + "f" + i + ".js", "x");
        }

        assertThatThrownBy(() -> VitestBundle.assemble(source.build(), NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("more than 500");
    }

    @Test
    void aPathTooDeepIsRefused() {
        byte[] source = new Builder().file(ROOT + "a/b/c/d/e/f/g/h/i/j/k.js", "x").build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("too deep");
    }

    @Test
    void aPathTooLongIsRefused() {
        byte[] source = new Builder().file(ROOT + "a".repeat(VitestBundle.MAX_NAME_BYTES) + ".js", "x").build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("too long");
    }

    @Test
    void aBundleOverTheSupervisorLimitIsRefused() {
        byte[] big = new byte[(int) (VitestBundle.MAX_TAR_BYTES / 2)];
        java.util.Arrays.fill(big, (byte) 'x');
        byte[] source = new Builder().file(ROOT + "a.js", big).file(ROOT + "b.js", big).file(ROOT + "c.js", big)
                .build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("limit");
    }

    @Test
    void aFileOverTheBundleLimitIsRefused() {
        byte[] huge = new byte[(int) VitestBundle.MAX_TAR_BYTES + 1];
        byte[] source = new Builder().file(ROOT + "a.js", huge).build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("over the bundle limit");
    }

    @Test
    void aTarballThatCannotBeReadIsRefused() {
        byte[] garbage = new byte[1024];
        java.util.Arrays.fill(garbage, (byte) 1);

        assertThatThrownBy(() -> VitestBundle.assemble(garbage, NO_TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("source archive");
    }

    @Test
    void aSourceArchiveWithAnUnsafePathIsRefused() {
        byte[] source = new Builder().file(ROOT + "../escape.js", "x").build();

        assertThatThrownBy(() -> VitestBundle.assemble(source, NO_TESTS)).isInstanceOf(RunException.class);
    }

    @Test
    void theResultIsAPlainTarTheSupervisorCanValidate() throws RunException {
        byte[] source = new Builder().file(ROOT + "src/index.js", "x").build();

        byte[] bundle = VitestBundle.assemble(source, tests("t.test.js", "y"));

        // A gzip header would be refused by the supervisor: it reads a plain tar.
        assertThat(bundle[0] & 0xFF).isNotEqualTo(0x1f);
        assertThat(bundle.length).isLessThanOrEqualTo((int) VitestBundle.MAX_TAR_BYTES);
    }
}
