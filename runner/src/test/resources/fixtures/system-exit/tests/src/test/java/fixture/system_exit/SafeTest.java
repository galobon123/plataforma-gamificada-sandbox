package fixture.system_exit;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class SafeTest {
    @Test
    void testSafe() {
        assertEquals(42, new SafeCalculator().value());
    }
}
