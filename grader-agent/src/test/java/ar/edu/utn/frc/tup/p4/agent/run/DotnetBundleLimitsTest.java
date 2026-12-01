package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Limits and selection rules of the .NET bundle that keep untrusted files out of the supervised run. */
class DotnetBundleLimitsTest {
    private static final String PROJECT = "root/src/Exercise/Exercise.csproj";
    private static final String LOCK = "root/src/Exercise/packages.lock.json";
    private static final String BASELINE = "root/src/Exercise/Baseline.cs";
    private static final String HIDDEN_PROJECT = "hidden/HiddenTests.csproj";
    private static final String HIDDEN_LOCK = "hidden/packages.lock.json";

    @ParameterizedTest
    @ValueSource(strings = {
        "root/src/Exercise/bin/Debug/Leftover.cs", "root/src/Exercise/obj/Debug/Leftover.cs",
        "root/src/Exercise/TestResults/old.txt", "root/src/Exercise/Directory.Build.props",
        "root/src/Exercise/Directory.Build.targets", "root/src/Exercise/nuget.config", "root/src/Exercise/Tool.dll",
        "root/src/Exercise/run.sh", "root/src/exercise/Lower.cs", "root/SRC/Exercise/Upper.cs",
        "root/src/Other/Other.cs", "root/Directory.Build.props", "root/global.json", "root/NuGet.Config",
        "root/tests/reference/Solution.cs", "root/tests/grading.yml", "root/visible/VisibleTests.csproj",
        PROJECT, LOCK, "root/src/Exercise/appsettings.json"})
    void sourceFilesOutsideTheExerciseProjectOrWithOtherExtensionsAreDropped(String name) throws RunException {
        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assemble(source().file(name, "x").build(),
                tests().build()));

        assertThat(bundle).containsOnlyKeys("src/Exercise/Baseline.cs", "tests/hidden/HiddenTests.csproj",
                "tests/hidden/packages.lock.json");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Model.cs", "Strings.resx", "notes.txt", "Nested/Deep/Type.cs"})
    void exerciseSourcesWithTheAllowedExtensionsAreKept(String name) throws RunException {
        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assemble(source()
                .file("root/src/Exercise/" + name, "kept").build(), tests().build()));

        assertThat(bundle).containsEntry("src/Exercise/" + name, "kept");
    }

    @Test
    void theStudentProjectAndLockfileAreNotRequiredBecauseTheRunnerOwnsThem() throws RunException {
        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assemble(
                new TarFixtures.Builder().file(BASELINE, "kept").build(), tests().build()));

        assertThat(bundle).doesNotContainKeys("src/Exercise/Exercise.csproj", "src/Exercise/packages.lock.json");
    }

    @ParameterizedTest
    @ValueSource(strings = {HIDDEN_PROJECT, HIDDEN_LOCK})
    void eachRequiredHiddenFileIsMandatory(String missing) {
        TarFixtures.Builder tests = new TarFixtures.Builder();
        for (String name : new String[] {HIDDEN_PROJECT, HIDDEN_LOCK}) {
            if (!name.equals(missing)) {
                tests.file(name, "x");
            }
        }

        assertThatThrownBy(() -> DotnetBundle.assemble(source().build(), tests.build()))
                .isInstanceOf(RunException.class);
    }

    @Test
    void theHiddenProjectIsNeverTakenFromTheStudentSource() {
        byte[] forged = source().file("root/tests/hidden/HiddenTests.csproj", "forged")
                .file("root/tests/hidden/packages.lock.json", "forged").build();

        assertThatThrownBy(() -> DotnetBundle.assemble(forged, new TarFixtures.Builder().build()))
                .isInstanceOf(RunException.class);
    }

    @Test
    void hiddenFilesWinNothingFromTheSourceAndKeepTheirContent() throws RunException {
        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assemble(source()
                .file("root/tests/hidden/HiddenTests.csproj", "forged").build(), tests().build()));

        assertThat(bundle).containsEntry("tests/hidden/HiddenTests.csproj", "project");
    }

    @Test
    void aRepeatedSourceFileIsRejected() {
        byte[] repeated = source().file("root/src/Exercise/Solution.cs", "a")
                .file("root/src/Exercise/Solution.cs", "b").build();

        assertThatThrownBy(() -> DotnetBundle.assemble(repeated, tests().build())).isInstanceOf(RunException.class);
    }

    @Test
    void aRepeatedHiddenFileIsRejected() {
        byte[] repeated = tests().file("hidden/AdditionTests.cs", "a").file("hidden/AdditionTests.cs", "b").build();

        assertThatThrownBy(() -> DotnetBundle.assemble(source().build(), repeated)).isInstanceOf(RunException.class);
    }

    @Test
    void selectedHardLinksAndHiddenSymlinksAreRejected() {
        assertThatThrownBy(() -> DotnetBundle.assemble(source().hardlink("root/src/Exercise/Copy.cs",
                "root/src/Exercise/Exercise.csproj").build(), tests().build())).isInstanceOf(RunException.class);
        assertThatThrownBy(() -> DotnetBundle.assemble(source().build(),
                tests().symlink("hidden/Link.cs", "/etc/passwd").build())).isInstanceOf(RunException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/root/src/Exercise/Abs.cs", "root//src/Exercise/Gap.cs"})
    void unsafeNamesAnywhereInTheSourceAreRejected(String name) {
        assertThatThrownBy(() -> DotnetBundle.assemble(source().file(name, "x").build(), tests().build()))
                .isInstanceOf(RunException.class);
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "commons-compress normalizes backslashes to slashes on Windows")
    void backslashNamesAreRejected() {
        byte[] backslash = TarFixtures.withBackslash(new TarFixtures.Builder()
                .file("root/src/Exercise/Back.cs", "x").build());

        assertThatThrownBy(() -> DotnetBundle.assemble(backslash, tests().build())).isInstanceOf(RunException.class);
    }

    @Test
    void moreKeptFilesThanTheBundleAllowsAreRejected() {
        TarFixtures.Builder many = source();
        for (int index = 0; index < VitestBundle.MAX_ENTRIES; index++) {
            many.file("root/src/Exercise/Gen" + index + ".cs", "x");
        }

        assertThatThrownBy(() -> DotnetBundle.assemble(many.build(), tests().build()))
                .isInstanceOf(RunException.class);
    }

    @Test
    void droppedFilesDoNotCountAgainstTheKeptLimit() throws RunException {
        TarFixtures.Builder noisy = source();
        for (int index = 0; index < VitestBundle.MAX_ENTRIES; index++) {
            noisy.file("root/src/Exercise/obj/Gen" + index + ".cs", "x");
        }

        assertThat(TarFixtures.files(DotnetBundle.assemble(noisy.build(), tests().build()))).hasSize(3);
    }

    @Test
    void aSingleFileLargerThanTheBundleIsRejected() {
        byte[] huge = new byte[(int) VitestBundle.MAX_TAR_BYTES + 1];

        assertThatThrownBy(() -> DotnetBundle.assemble(source().file("root/src/Exercise/Huge.txt", huge).build(),
                tests().build())).isInstanceOf(RunException.class);
    }

    @Test
    void keptFilesTogetherLargerThanTheBundleAreRejected() {
        byte[] half = new byte[(int) (VitestBundle.MAX_TAR_BYTES / 2) + 1];

        assertThatThrownBy(() -> DotnetBundle.assemble(source().file("root/src/Exercise/A.txt", half)
                .file("root/src/Exercise/B.txt", half).build(), tests().build())).isInstanceOf(RunException.class);
    }

    @Test
    void largeDroppedFilesDoNotCountAgainstTheSizeLimit() throws RunException {
        byte[] huge = new byte[(int) VitestBundle.MAX_TAR_BYTES + 1];

        assertThat(TarFixtures.files(DotnetBundle.assemble(source().file("root/src/Exercise/bin/Huge.cs", huge)
                .build(), tests().build()))).hasSize(3);
    }

    @Test
    void anArchiveThatIsNotATarIsRejected() {
        byte[] notATar = "not a tar".repeat(100).getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> DotnetBundle.assemble(notATar, tests().build()))
                .isInstanceOf(RunException.class);
        assertThatThrownBy(() -> DotnetBundle.assemble(source().build(), notATar))
                .isInstanceOf(RunException.class);
    }

    private static TarFixtures.Builder source() {
        return new TarFixtures.Builder().file(BASELINE, "kept");
    }

    private static TarFixtures.Builder tests() {
        return new TarFixtures.Builder().file(HIDDEN_PROJECT, "project").file(HIDDEN_LOCK, "lock");
    }
}
