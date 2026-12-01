package fixture.system_exit;

import org.junit.jupiter.api.Test;

public class ExitTest {
    @Test
    void testExit() {
        new Exiter().terminate();
    }
}
