package ar.edu.utn.frc.tup.p4.shared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TestsScope boundary and security validation")
class TestsScopeBoundaryTest {

    private static final Pattern REPO_PATTERN = Pattern.compile(TestsScope.REPO_PATTERN);
    private static final Pattern PATH_PATTERN = Pattern.compile(TestsScope.TESTS_PATH_PATTERN);

    @Nested
    @DisplayName("TestsScope.REPO_PATTERN tests")
    class RepoPatternTests {

        @ParameterizedTest
        @ValueSource(strings = {
                "org-name/repo-name",
                "team.alpha/repo.beta",
                "user_123/proj_456",
                "a/b",
                "1/2",
                "a.b.c/x.y.z",
                "my-repo-123.test/another-sub-repo_99"
        })
        void validRepoFormatsAccepted(String repo) {
            assertThat(REPO_PATTERN.matcher(repo).matches()).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "",
                " ",
                "owner",
                "/repo",
                "owner/",
                "owner//repo",
                "owner/repo/extra",
                "owner/repo/sub/more",
                "../../repo",
                "owner/../..",
                "owner /repo",
                "owner/ repo",
                "owner/repo\n",
                "owner/repo\0",
                "owner\t/repo",
                "owner@org/repo",
                "owner#tag/repo",
                "owner:team/repo",
                "owner/repo;injection",
                "owner/$(whoami)",
                "owner/`id`",
                "<script>/repo"
        })
        void hostileOrMalformedRepoFormatsRejected(String repo) {
            assertThat(REPO_PATTERN.matcher(repo).matches()).isFalse();
        }
    }

    @Nested
    @DisplayName("TestsScope.TESTS_PATH_PATTERN tests")
    class PathPatternTests {

        @ParameterizedTest
        @ValueSource(strings = {
                "src",
                "tests",
                "src/test/java",
                "deeply/nested/directory/structure/tests",
                "suite-1/test_cases.json",
                "file.spec.ts",
                "0/1/2/3/4",
                "kebab-case/snake_case/dot.case"
        })
        void validPathFormatsAccepted(String path) {
            assertThat(PATH_PATTERN.matcher(path).matches()).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "",
                " ",
                "/leading/slash",
                "/",
                "trailing/slash/",
                "double//slash",
                "path/with/../traversal",
                "../outside",
                "..",
                ".",
                "./relative",
                "path/./current",
                "path/.",
                "path/with/space inside",
                "path/with\twhitespace",
                "path/with\nnewline",
                "path/with\0nullbyte",
                "path/with\\backslash",
                "C:/windows/path",
                "path/with;semicolon",
                "path/$(command)",
                "path/`eval`",
                "path/|pipe",
                "path/>redirect",
                "path/*wildcard"
        })
        void hostileOrMalformedPathFormatsRejected(String path) {
            assertThat(PATH_PATTERN.matcher(path).matches()).isFalse();
        }
    }

    @Nested
    @DisplayName("TestsScope.normalizeRepo tests")
    class NormalizeRepoTests {

        @Test
        void nullRepoThrowsNullPointerException() {
            assertThatThrownBy(() -> TestsScope.normalizeRepo(null))
                    .isInstanceOf(NullPointerException.class);
        }
    }
}
