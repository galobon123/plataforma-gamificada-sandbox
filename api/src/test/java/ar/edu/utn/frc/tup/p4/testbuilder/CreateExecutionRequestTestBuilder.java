package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.SourceRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.TestsRequest;

/**
 * Fluent test builder for {@link CreateExecutionRequest} and its nested value records.
 * Provides sensible defaults that conform to database schema and validation regexes.
 */
public final class CreateExecutionRequestTestBuilder {

    private static final String DEFAULT_PROFILE = "java21-junit5";
    private static final String DEFAULT_STUDENT = "student-1";
    private static final String DEFAULT_COURSE = "tup-programacion-4-2026";
    private static final String DEFAULT_ATTEMPT = "att-2026-10-01-001";
    private static final String DEFAULT_REPO_SOURCE = "tup-utn-frc/tp-student-submission";
    private static final String DEFAULT_SHA_SOURCE = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678";
    private static final String DEFAULT_REPO_TESTS = "tup-utn-frc/tp-private-tests";
    private static final String DEFAULT_SHA_TESTS = "b2c3d4e5f6a10718293a4b5c6d7e8f9012345679";
    private static final String DEFAULT_PATH_TESTS = "tests/assignment-1";

    private String profileId = DEFAULT_PROFILE;
    private String studentId = DEFAULT_STUDENT;
    private String courseId = DEFAULT_COURSE;
    private String attemptId = DEFAULT_ATTEMPT;
    private String sourceRepo = DEFAULT_REPO_SOURCE;
    private String sourceSha = DEFAULT_SHA_SOURCE;
    private String testsRepo = DEFAULT_REPO_TESTS;
    private String testsSha = DEFAULT_SHA_TESTS;
    private String testsPath = DEFAULT_PATH_TESTS;

    private CreateExecutionRequestTestBuilder() {
    }

    public static CreateExecutionRequestTestBuilder aCreateExecutionRequest() {
        return new CreateExecutionRequestTestBuilder();
    }

    public CreateExecutionRequestTestBuilder withProfileId(String profileId) {
        this.profileId = profileId;
        return this;
    }

    public CreateExecutionRequestTestBuilder withStudentId(String studentId) {
        this.studentId = studentId;
        return this;
    }

    public CreateExecutionRequestTestBuilder withCourseId(String courseId) {
        this.courseId = courseId;
        return this;
    }

    public CreateExecutionRequestTestBuilder withAttemptId(String attemptId) {
        this.attemptId = attemptId;
        return this;
    }

    public CreateExecutionRequestTestBuilder withSourceRepo(String sourceRepo) {
        this.sourceRepo = sourceRepo;
        return this;
    }

    public CreateExecutionRequestTestBuilder withSourceSha(String sourceSha) {
        this.sourceSha = sourceSha;
        return this;
    }

    public CreateExecutionRequestTestBuilder withTestsRepo(String testsRepo) {
        this.testsRepo = testsRepo;
        return this;
    }

    public CreateExecutionRequestTestBuilder withTestsSha(String testsSha) {
        this.testsSha = testsSha;
        return this;
    }

    public CreateExecutionRequestTestBuilder withTestsPath(String testsPath) {
        this.testsPath = testsPath;
        return this;
    }

    public CreateExecutionRequestTestBuilder withInvalidRepo() {
        this.sourceRepo = "invalid repo format with spaces";
        return this;
    }

    public CreateExecutionRequestTestBuilder withInvalidSha() {
        this.sourceSha = "short-sha-123";
        return this;
    }

    public CreateExecutionRequestTestBuilder withPathTraversalTests() {
        this.testsPath = "tests/../../etc/passwd";
        return this;
    }

    public CreateExecutionRequest build() {
        SourceRequest source = new SourceRequest(sourceRepo, sourceSha);
        TestsRequest tests = new TestsRequest(testsRepo, testsSha, testsPath);
        return new CreateExecutionRequest(profileId, studentId, courseId, attemptId, source, tests, null);
    }
}
