package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The tests tarball of a JavaScript challenge becomes the tests of the bundle, and nothing else does. */
class TestsArchiveJavaScriptTest {

    private static final String ROOT = "owner-repo-0123abc/";
    private static final String TESTS = "template/tests/generated/";
    private static final String BASE = ROOT + TESTS;

    @Test
    void keepsTheScriptsAndModulesUnderTheTestsPath() throws RunException {
        byte[] tar = new Builder()
                .file(BASE + "generated.test.js", "test")
                .file(BASE + "helpers/math.mjs", "export {}")
                .file(BASE + "legacy.cjs", "module.exports = {}")
                .build();

        Map<String, String> files = TarFixtures.files(TestsArchive.repack(tar, TESTS, TestLanguage.JAVASCRIPT));

        assertThat(files).containsOnlyKeys("generated.test.js", "helpers/math.mjs", "legacy.cjs");
    }

    @Test
    void keepsJavaScriptAndTypeScriptButNotMetadataOrJava() throws RunException {
        byte[] tar = new Builder()
                .file(BASE + "grading.yml", "secret: true")
                .file(BASE + "cases.json", "{}")
                .file(BASE + "data/fixtures.json", "[]")
                .file(BASE + "package.json", "{}")
                .file(BASE + "helpers.ts", "export {}")
                .file(BASE + "A.java", "class A {}")
                .file(BASE + "generated.test.js", "test")
                .file(BASE + "generated.test.js.map", "{}")
                .file(ROOT + "template/starter/index.js", "// not under the tests path")
                .build();

        Map<String, String> files = TarFixtures.files(TestsArchive.repack(tar, TESTS, TestLanguage.JAVASCRIPT));

        assertThat(files).containsOnlyKeys("generated.test.js", "helpers.ts");
    }

    @Test
    void aJavaChallengeStillKeepsOnlyJavaSources() throws RunException {
        byte[] tar = new Builder()
                .file(BASE + "A.java", "class A {}")
                .file(BASE + "generated.test.js", "test")
                .build();

        assertThat(TarFixtures.files(TestsArchive.repack(tar, TESTS))).containsOnlyKeys("A.java");
        assertThat(TarFixtures.files(TestsArchive.repack(tar, TESTS, TestLanguage.JAVA))).containsOnlyKeys("A.java");
    }

    @Test
    void aTarballWithoutJavaScriptIsRefused() {
        byte[] tar = new Builder().file(BASE + "A.java", "class A {}").file(BASE + "grading.yml", "x").build();

        assertThatThrownBy(() -> TestsArchive.repack(tar, TESTS, TestLanguage.JAVASCRIPT))
                .isInstanceOf(RunException.class).hasMessageContaining("no test source");
    }

    @Test
    void eachLanguageSaysWhichFilesItKeeps() {
        assertThat(TestLanguage.JAVA.keeps("a/B.java")).isTrue();
        assertThat(TestLanguage.JAVA.keeps("a/b.js")).isFalse();
        assertThat(TestLanguage.JAVASCRIPT.keeps("a/b.test.js")).isTrue();
        assertThat(TestLanguage.JAVASCRIPT.keeps("b.mjs")).isTrue();
        assertThat(TestLanguage.JAVASCRIPT.keeps("b.cjs")).isTrue();
        assertThat(TestLanguage.JAVASCRIPT.keeps("b.json")).isFalse();
    }
}
