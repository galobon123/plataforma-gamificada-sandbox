package ar.edu.utn.frc.tup.p4.grading.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DispatchReceiptTest {

    @Test
    void keepsTheWorkflowRunId() {
        assertEquals("42", new DispatchReceipt("42").workflowRunId());
    }

    @Test
    void allowsAnAbsentWorkflowRunId() {
        final DispatchReceipt[] receipt = new DispatchReceipt[1];

        assertDoesNotThrow(() -> receipt[0] = new DispatchReceipt(null));
        assertNull(receipt[0].workflowRunId());
    }
}
