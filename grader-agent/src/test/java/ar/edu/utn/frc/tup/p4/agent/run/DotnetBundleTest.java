package ar.edu.utn.frc.tup.p4.agent.run;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DotnetBundleTest {
    @Test
    void keepsOnlyStudentSourcesAndResourcesAndThePrivateInstructorProject() throws RunException {
        byte[] source = source().file("root/visible/FakeTests.cs", "untrusted")
                .file("root/tests/hidden/FakeTests.cs", "untrusted")
                .file("root/src/Exercise/obj/assets.json", "generated")
                .file("root/src/Exercise/global.json", "untrusted sdk")
                .file("root/src/Exercise/Directory.Build.props", "untrusted target")
                .file("root/src/Exercise/Directory.Build.targets", "untrusted target")
                .file("root/src/Exercise/Message.resx", "resource")
                .file("root/src/Exercise/data.txt", "data").build();
        byte[] githubTests = new TarFixtures.Builder().file("root/tests/hidden/HiddenTests.csproj", "project")
                .file("root/tests/hidden/packages.lock.json", "lock")
                .file("root/tests/hidden/AdditionTests.cs", "test")
                .file("root/tests/reference/Solution.cs", "secret reference")
                .file("root/tests/grading.yml", "secret config").build();
        byte[] tests = TestsArchive.repack(githubTests, "tests", TestLanguage.CSHARP);
        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assemble(source, tests));
        assertThat(bundle).containsOnlyKeys("src/Exercise/Solution.cs", "src/Exercise/Message.resx", "src/Exercise/data.txt",
                "tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json", "tests/hidden/AdditionTests.cs");
    }

    @Test
    void emptyStudentSourcesReachCompilationInsteadOfAStudentControlledRestore() throws RunException {
        byte[] tests = new TarFixtures.Builder().file("hidden/HiddenTests.csproj", "project")
                .file("hidden/packages.lock.json", "lock").build();
        assertThat(TarFixtures.files(DotnetBundle.assemble(new TarFixtures.Builder().build(), tests)))
                .containsOnlyKeys("tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json");
    }

    @Test
    void refusesIncompletePrivateProjectsAndSelectedLinks() {
        byte[] tests = new TarFixtures.Builder().file("hidden/HiddenTests.csproj", "project")
                .file("hidden/packages.lock.json", "lock").build();
        assertThatThrownBy(() -> DotnetBundle.assemble(source().build(), new TarFixtures.Builder().build()))
                .isInstanceOf(RunException.class);
        assertThatThrownBy(() -> DotnetBundle.assemble(source()
                .symlink("root/src/Exercise/Other.cs", "/etc/passwd").build(), tests))
                .isInstanceOf(RunException.class);
        assertThatThrownBy(() -> DotnetBundle.assemble(source()
                .file("root/src/Exercise/../Other.cs", "bad").build(), tests))
                .isInstanceOf(RunException.class);
    }

    @Test
    void supervisedRuntimeKindIsRequiredExplicitly() {
        assertThatThrownBy(() -> new SupervisedJob("image", new RunnerLimits(1, 512, 128, 30), "job", null))
                .isInstanceOf(NullPointerException.class).hasMessage("kind");
    }

    private static TarFixtures.Builder source() {
        return new TarFixtures.Builder().file("root/src/Exercise/Exercise.csproj", "untrusted project")
                .file("root/src/Exercise/packages.lock.json", "untrusted lock")
                .file("root/src/Exercise/Solution.cs", "source");
    }
}
