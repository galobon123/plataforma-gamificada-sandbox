package fixture.ok_two_suites;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class SubtractTest {
    private final Calculator calculator = new Calculator();

    @Test
    void testSubtractPositiveNumbers() {
        assertEquals(1, calculator.subtract(3, 2));
    }

    @Test
    void testSubtractNegativeNumbers() {
        assertEquals(1, calculator.subtract(-2, -3));
    }
}
