package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A composition graded from a folder sees that folder as the root of its project, under the GitHub wrapper. */
class SourceRootTest {

    private static final String WRAPPER = "owner-repo-0123abc/";

    // The layout of a C# web stack challenge: the service under components/api, a stray file at the root.
    private static TarFixtures.Builder composedRepository() {
        return new TarFixtures.Builder()
                .dir(WRAPPER)
                .file(WRAPPER + "src/Exercise/Solution.cs", "stray file without Main")
                .dir(WRAPPER + "components/api/")
                .file(WRAPPER + "components/api/src/Exercise/Program.cs", "app")
                .file(WRAPPER + "components/api/src/Exercise/appsettings.json", "{}")
                .file(WRAPPER + "components/apiextra/Other.cs", "a sibling folder that only shares the prefix")
                .file(WRAPPER + "frontend/src/index.js", "ui");
    }

    @Test
    void keepsOnlyTheComponentFolderAtTheRepositoryRootUnderTheWrapper() throws RunException {
        byte[] rerooted = SourceRoot.reroot(composedRepository().build(), "components/api");

        assertThat(TarFixtures.files(rerooted)).containsOnlyKeys(
                WRAPPER + "src/Exercise/Program.cs", WRAPPER + "src/Exercise/appsettings.json")
                .containsEntry(WRAPPER + "src/Exercise/Program.cs", "app");
    }

    @Test
    void readsAGzipTarballAsGithubServesIt() throws RunException {
        byte[] rerooted = SourceRoot.reroot(composedRepository().buildGzip(), "components/api");

        assertThat(TarFixtures.files(rerooted)).containsKey(WRAPPER + "src/Exercise/Program.cs");
    }

    @Test
    void theRerootedTarballIsAssembledLikeAProjectAtTheRepositoryRoot() throws RunException {
        byte[] tests = new TarFixtures.Builder()
                .file("hidden/HiddenTests.csproj", "project")
                .file("hidden/packages.lock.json", "lock")
                .build();

        byte[] bundle = DotnetBundle.assembleWeb(SourceRoot.reroot(composedRepository().build(), "components/api"),
                tests);

        Map<String, String> files = TarFixtures.files(bundle);
        assertThat(files).containsKeys("src/Exercise/Program.cs", "src/Exercise/appsettings.json",
                        "tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json")
                .doesNotContainKey("src/Exercise/Solution.cs")
                .doesNotContainKey("components/api/src/Exercise/Program.cs");
    }

    @Test
    void theRerootedVitestTarballIsAssembledWithExactRelativeNames() throws RunException {
        byte[] source = new TarFixtures.Builder()
                .file(WRAPPER + "frontend/src/app.ts", "export const app = 1;")
                .file(WRAPPER + "frontend/src/helper.ts", "export const helper = 2;")
                .file(WRAPPER + "backend/api/src/Main.java", "class Main {}")
                .build();
        byte[] tests = new TarFixtures.Builder()
                .file("src/app.test.ts", "test('app', () => {});")
                .build();

        byte[] bundle = VitestBundle.assemble(SourceRoot.reroot(source, "frontend"), tests);

        Map<String, String> files = TarFixtures.files(bundle);
        assertThat(files).containsOnlyKeys("src/app.ts", "src/helper.ts", "src/app.test.ts", ".sandbox-typescript")
                .doesNotContainKey("app.ts")
                .doesNotContainKey("frontend/src/app.ts")
                .doesNotContainKey("src/Main.java");
    }

    @Test
    void theRerootedJavaTarballIsAssembledWithExactRelativeNames() throws RunException {
        byte[] source = new TarFixtures.Builder()
                .file(WRAPPER + "backend/api/pom.xml", "<project/>")
                .file(WRAPPER + "backend/api/src/main/java/App.java", "class App {}")
                .file(WRAPPER + "frontend/package.json", "{}")
                .build();
        byte[] tests = new TarFixtures.Builder()
                .file("src/test/java/AppTest.java", "class AppTest {}")
                .build();

        byte[] bundle = JavaBundle.assemble(SourceRoot.reroot(source, "backend/api"), tests);

        Map<String, String> files = TarFixtures.files(bundle);
        assertThat(files).containsOnlyKeys("pom.xml", "src/main/java/App.java", "src/test/java/AppTest.java")
                .doesNotContainKey("App.java")
                .doesNotContainKey("backend/api/pom.xml")
                .doesNotContainKey("package.json");
    }

    @Test
    void aLinkUnderTheRootTravelsAsALinkSoTheRuntimeStillRefusesIt() throws RunException, IOException {
        byte[] source = new TarFixtures.Builder()
                .file(WRAPPER + "components/api/src/Exercise/Program.cs", "app")
                .symlink(WRAPPER + "components/api/src/Exercise/Secret.cs", "/etc/passwd")
                .build();

        byte[] rerooted = SourceRoot.reroot(source, "components/api");

        List<TarArchiveEntry> entries = entries(rerooted);
        assertThat(entries).filteredOn(entry -> entry.getName().equals(WRAPPER + "src/Exercise/Secret.cs"))
                .singleElement().satisfies(entry -> {
                    assertThat(entry.isSymbolicLink()).isTrue();
                    assertThat(entry.getLinkName()).isEqualTo("/etc/passwd");
                });
        assertThatThrownBy(() -> DotnetBundle.assemble(rerooted, new TarFixtures.Builder()
                .file("hidden/HiddenTests.csproj", "project").file("hidden/packages.lock.json", "lock").build()))
                .isInstanceOf(RunException.class);
    }

    @Test
    void aRootWithoutAnyFileIsRefusedInsteadOfGradingAnEmptyProject() {
        byte[] source = new TarFixtures.Builder()
                .file(WRAPPER + "src/Exercise/Program.cs", "at the repository root")
                .dir(WRAPPER + "components/api/")
                .build();

        assertThatThrownBy(() -> SourceRoot.reroot(source, "components/api"))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("no file under the source root");
    }

    @Test
    void entriesWithoutTheGithubWrapperDoNotMatchTheRoot() {
        byte[] source = new TarFixtures.Builder().file("components/api/Program.cs", "no wrapper").build();

        assertThatThrownBy(() -> SourceRoot.reroot(source, "components/api")).isInstanceOf(RunException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/components/api", "../components", ".", ""})
    void refusesARootThatIsNotAFolderOfTheRepository(String root) {
        assertThatThrownBy(() -> SourceRoot.reroot(composedRepository().build(), root))
                .isInstanceOf(RunException.class);
    }

    @Test
    void anUnreadableArchiveIsRefused() {
        assertThatThrownBy(() -> SourceRoot.reroot(new byte[] {1, 2, 3}, "components/api"))
                .isInstanceOf(RunException.class);
    }

    private static List<TarArchiveEntry> entries(byte[] tar) throws IOException {
        List<TarArchiveEntry> entries = new ArrayList<>();
        try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                entries.add(entry);
                entry = in.getNextEntry();
            }
        }
        return entries;
    }
}
