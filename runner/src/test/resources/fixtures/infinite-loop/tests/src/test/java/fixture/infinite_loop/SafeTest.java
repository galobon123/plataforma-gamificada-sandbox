package fixture.infinite_loop;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class SafeTest {
    @Test
    void testSafe() {
        assertEquals("OK", new SafeWorker().getStatus());
    }
}
