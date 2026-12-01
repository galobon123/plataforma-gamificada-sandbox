package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** The bundle of a web service job keeps the service sources and settings, never project or launch files. */
class DotnetWebBundleTest {

    private static final byte[] TESTS = new TarFixtures.Builder().file("hidden/HiddenTests.csproj", "project")
            .file("hidden/packages.lock.json", "lock").file("hidden/HealthTests.cs", "test").build();

    private static TarFixtures.Builder source() {
        return new TarFixtures.Builder().file("root/src/Exercise/Exercise.csproj", "untrusted project")
                .file("root/src/Exercise/packages.lock.json", "untrusted lock")
                .file("root/src/Exercise/Program.cs", "app");
    }

    @Test
    void keepsSourcesAndAppSettingsOnly() throws RunException {
        byte[] source = source().file("root/src/Exercise/appsettings.json", "{}")
                .file("root/src/Exercise/appsettings.Production.json", "{}")
                .file("root/src/Exercise/Properties/launchSettings.json", "{\"profiles\":{}}")
                .file("root/src/Exercise/Directory.Build.props", "untrusted")
                .file("root/src/Exercise/nuget.config", "untrusted")
                .file("root/src/Exercise/global.json", "untrusted")
                .file("root/src/Exercise/Controllers/ItemsController.cs", "controller")
                .file("root/src/Exercise/obj/project.assets.json", "generated")
                .file("root/src/Exercise/bin/appsettings.json", "generated")
                .file("root/tests/hidden/Fake.cs", "untrusted").build();

        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assembleWeb(source, TESTS));

        assertThat(bundle).containsOnlyKeys("src/Exercise/Program.cs", "src/Exercise/appsettings.json",
                "src/Exercise/appsettings.Production.json", "src/Exercise/Controllers/ItemsController.cs",
                "tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json", "tests/hidden/HealthTests.cs");
    }

    @Test
    void keepsTheStaticFilesOfWwwRootAndNothingOfTheInstructorTests() throws RunException {
        byte[] source = source().file("root/src/Exercise/wwwroot/swagger/index.html", "<html>swagger</html>")
                .file("root/src/Exercise/wwwroot/swagger/swagger-ui.css", "body{}")
                .file("root/src/Exercise/wwwroot/index.html", "<html>home</html>")
                .file("root/src/Exercise/wwwroot/data/notes.txt", "notes")
                .file("root/src/Exercise/bin/wwwroot/swagger/index.html", "generated")
                .file("root/src/Exercise/obj/wwwroot/swagger/index.html", "generated")
                .file("root/tests/hidden/Fake.cs", "untrusted").build();

        Map<String, String> bundle = TarFixtures.files(DotnetBundle.assembleWeb(source, TESTS));

        assertThat(bundle).containsOnlyKeys("src/Exercise/Program.cs",
                "src/Exercise/wwwroot/swagger/index.html", "src/Exercise/wwwroot/swagger/swagger-ui.css",
                "src/Exercise/wwwroot/index.html", "src/Exercise/wwwroot/data/notes.txt",
                "tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json", "tests/hidden/HealthTests.cs");
        assertThat(bundle.get("src/Exercise/wwwroot/swagger/index.html")).isEqualTo("<html>swagger</html>");
    }

    @Test
    void theConsoleBundleNeverCarriesWwwRoot() throws RunException {
        byte[] source = source().file("root/src/Exercise/wwwroot/swagger/index.html", "<html>swagger</html>").build();

        assertThat(TarFixtures.files(DotnetBundle.assemble(source, TESTS)))
                .doesNotContainKey("src/Exercise/wwwroot/swagger/index.html");
    }

    @Test
    void aWwwRootThatDoesNotFitIsRefusedInsteadOfCut() {
        byte[] source = source()
                .file("root/src/Exercise/wwwroot/swagger/swagger-ui-bundle.js", new byte[(int) VitestBundle.MAX_TAR_BYTES + 1])
                .build();

        assertThatThrownBy(() -> DotnetBundle.assembleWeb(source, TESTS))
                .isInstanceOf(RunException.class).hasMessageContaining("exceeds the bundle limits");
    }

    @Test
    void theConsoleBundleStillDropsJsonSettings() throws RunException {
        byte[] source = source().file("root/src/Exercise/appsettings.json", "{}").build();

        assertThat(TarFixtures.files(DotnetBundle.assemble(source, TESTS)))
                .doesNotContainKey("src/Exercise/appsettings.json");
    }

    @Test
    void refusesLinksAndIncompleteHiddenProjects() {
        assertThatThrownBy(() -> DotnetBundle.assembleWeb(
                source().symlink("root/src/Exercise/appsettings.json", "/etc/passwd").build(), TESTS))
                .isInstanceOf(RunException.class);
        assertThatThrownBy(() -> DotnetBundle.assembleWeb(source().build(), new TarFixtures.Builder().build()))
                .isInstanceOf(RunException.class);
    }
}
