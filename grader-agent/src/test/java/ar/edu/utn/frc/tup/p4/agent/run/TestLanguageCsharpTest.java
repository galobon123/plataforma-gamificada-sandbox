package ar.edu.utn.frc.tup.p4.agent.run;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/** The C# filter only admits the private project, and its rules do not leak into the Java or JavaScript filters. */
class TestLanguageCsharpTest {
    @ParameterizedTest
    @ValueSource(strings = {"hidden/HiddenTests.csproj", "hidden/packages.lock.json", "hidden/AdditionTests.cs",
        "hidden/Resources.resx", "hidden/data/input.txt", "hidden/Nested/Deep/MoreTests.cs"})
    void keepsThePrivateProjectFiles(String name) {
        assertThat(TestLanguage.CSHARP.keeps(name)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"reference/Solution.cs", "grading.yml", "HiddenTests.csproj", "visible/AdditionTests.cs",
        "hidden/bin/Debug/Stale.cs", "hidden/obj/project.assets.json", "hidden/TestResults/old.txt",
        "hidden/Directory.Build.props", "hidden/nuget.config", "hidden/Tool.dll", "hidden/run.sh",
        "Hidden/AdditionTests.cs", "hiddenx/AdditionTests.cs"})
    void dropsEverythingElse(String name) {
        assertThat(TestLanguage.CSHARP.keeps(name)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"obj/Gen.java", "bin/Old.java", "TestResults/R.java", "src/test/java/ExerciseTest.java"})
    void theJavaFilterOnlyDropsTheReferenceFolder(String name) {
        assertThat(TestLanguage.JAVA.keeps(name)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"reference/Solution.java", "reference/ar/edu/utn/student/StudentService.java"})
    void privateReferenceSolutionsNeverReachTheJavaRunner(String name) {
        assertThat(TestLanguage.JAVA.keeps(name)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"obj/gen.mjs", "bin/old.cjs", "TestResults/r.test.js"})
    void theJavaScriptFilterStillOnlyLooksAtTheExtension(String name) {
        assertThat(TestLanguage.JAVASCRIPT.keeps(name)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"reference/solution.test.js", "reference/solution.test.ts"})
    void privateReferenceSolutionsNeverReachTheNodeRunner(String name) {
        assertThat(TestLanguage.JAVASCRIPT.keeps(name)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"hidden/A.cs", "hidden/A.csproj", "hidden/packages.lock.json"})
    void theOtherFiltersIgnoreCsharpFiles(String name) {
        assertThat(TestLanguage.JAVA.keeps(name)).isFalse();
        assertThat(TestLanguage.JAVASCRIPT.keeps(name)).isFalse();
    }
}
