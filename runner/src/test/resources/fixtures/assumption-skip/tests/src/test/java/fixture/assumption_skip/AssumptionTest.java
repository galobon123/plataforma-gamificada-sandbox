package fixture.assumption_skip;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class AssumptionTest {
    private final Checker checker = new Checker();

    @Test
    void testSkippedByAssumption() {
        Assumptions.assumeTrue(false, "Assumption failed, skipping test");
        assertTrue(checker.check());
    }

    @Test
    void testPassing() {
        assertTrue(checker.check());
    }
}
