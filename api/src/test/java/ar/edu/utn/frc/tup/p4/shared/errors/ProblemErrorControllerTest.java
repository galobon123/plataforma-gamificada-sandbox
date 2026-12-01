package ar.edu.utn.frc.tup.p4.shared.errors;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The container's error dispatch, answered as problem+json (issue #287,
 * rule 9). Over real HTTP it is covered by ErrorDispatchStatusIntegrationTest.
 */
class ProblemErrorControllerTest {

    private final ProblemErrorController controller = new ProblemErrorController(TestProblems.factory());

    @Test
    void answersTheOriginalStatusAndUri() {
        final MockHttpServletRequest dispatch = new MockHttpServletRequest("GET", "/error");
        dispatch.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 408);
        dispatch.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/sandbox/public/grading-jobs/7/result");

        final ResponseEntity<ProblemDetail> response = controller.error(dispatch);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.REQUEST_TIMEOUT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("code", "TIMEOUT");
        assertThat(response.getBody().getDetail()).isEqualTo("Request Timeout");
        assertThat(response.getBody().getInstance()).hasToString("/api/sandbox/public/grading-jobs/7/result");
    }

    @Test
    void answersADirectRequestAsNotFound() {
        final ResponseEntity<ProblemDetail> response = controller.error(new MockHttpServletRequest("GET", "/error"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("code", "ROUTE_NOT_FOUND");
        assertThat(response.getBody().getInstance()).hasToString("/error");
    }
}
