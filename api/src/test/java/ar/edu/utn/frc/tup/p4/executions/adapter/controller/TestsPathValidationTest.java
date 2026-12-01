package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #240: {@code tests.path} se valida al pedir la ejecucion con las mismas
 * reglas con las que el agente lee {@code material.tests_path} del manifiesto,
 * asi un path que el agente rechazaria es un 400 y no un INFRA_ERROR despues
 * del despacho.
 */
class TestsPathValidationTest {

    private static final String SHA = "a".repeat(40);

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {".", "./tests", "a/./b", "tests/."})
    void rejectsADotSegment(final String path) {
        assertThat(violationsFor(path)).isNotZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"..", "a/../b", "/tests", "tests/", "a//b"})
    void keepsRejectingWhatItAlreadyRejected(final String path) {
        assertThat(violationsFor(path)).isNotZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {257, 500})
    void rejectsMoreThan256Characters(final int length) {
        assertThat(violationsFor("a".repeat(length))).isNotZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"tests", "template/tests", ".hidden/tests", "a.b/c_d-e", "tests/v1."})
    void acceptsPathsTheAgentAccepts(final String path) {
        assertThat(violationsFor(path)).isZero();
    }

    @Test
    void acceptsExactly256Characters() {
        assertThat(violationsFor("a".repeat(256))).isZero();
    }

    private int violationsFor(final String path) {
        return validator.validate(new CreateExecutionRequest.TestsRequest("tpi-org/private-tests", SHA, path)).size();
    }
}
