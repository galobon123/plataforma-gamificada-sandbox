package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CreateExecutionRequestTestBuilderTest {

    @Test
    @DisplayName("Default builder produces valid request matching schema constraints")
    void defaultBuilderProducesValidRequest() {
        CreateExecutionRequest request = TestBuilders.aCreateExecutionRequest().build();

        assertThat(request.profileId()).isEqualTo("java21-junit5");
        assertThat(request.studentId()).isEqualTo("student-1");
        assertThat(request.courseId()).isNotBlank();
        assertThat(request.attemptId()).isNotBlank();
        assertThat(request.source().repo()).isEqualTo("tup-utn-frc/tp-student-submission");
        assertThat(request.source().sha()).matches("^[0-9a-f]{40}$");
        assertThat(request.tests().repo()).isEqualTo("tup-utn-frc/tp-private-tests");
        assertThat(request.tests().sha()).matches("^[0-9a-f]{40}$");
        assertThat(request.tests().path()).isEqualTo("tests/assignment-1");
    }

    @Test
    @DisplayName("Custom attributes are properly mapped")
    void customAttributesAreMapped() {
        CreateExecutionRequest request = TestBuilders.aCreateExecutionRequest()
                .withStudentId("999999")
                .withProfileId("python311-pytest")
                .withCourseId("cs101")
                .withAttemptId("attempt-x")
                .withSourceRepo("org/custom-repo")
                .withSourceSha("0123456789abcdef0123456789abcdef01234567")
                .withTestsRepo("org/custom-tests")
                .withTestsSha("fedcba9876543210fedcba9876543210fedcba98")
                .withTestsPath("unit-tests/module1")
                .build();

        assertThat(request.studentId()).isEqualTo("999999");
        assertThat(request.profileId()).isEqualTo("python311-pytest");
        assertThat(request.courseId()).isEqualTo("cs101");
        assertThat(request.attemptId()).isEqualTo("attempt-x");
        assertThat(request.source().repo()).isEqualTo("org/custom-repo");
        assertThat(request.source().sha()).isEqualTo("0123456789abcdef0123456789abcdef01234567");
        assertThat(request.tests().path()).isEqualTo("unit-tests/module1");
    }

    @Test
    @DisplayName("Invalid test builders provide expected defect configurations")
    void invalidTestBuildersProduceExpectedDefects() {
        CreateExecutionRequest invalidRepo = TestBuilders.aCreateExecutionRequest()
                .withInvalidRepo()
                .build();
        assertThat(invalidRepo.source().repo()).contains(" ");

        CreateExecutionRequest invalidSha = TestBuilders.aCreateExecutionRequest()
                .withInvalidSha()
                .build();
        assertThat(invalidSha.source().sha()).hasSizeLessThan(40);

        CreateExecutionRequest pathTraversal = TestBuilders.aCreateExecutionRequest()
                .withPathTraversalTests()
                .build();
        assertThat(pathTraversal.tests().path()).contains("..");
    }
}
