package fixture.before_all_fails;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SafeTest {
    @Test
    void testService() {
        assertTrue(new Service().isReady());
    }
}
