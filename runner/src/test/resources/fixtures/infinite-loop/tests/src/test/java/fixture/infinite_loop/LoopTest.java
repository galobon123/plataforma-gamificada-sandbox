package fixture.infinite_loop;

import org.junit.jupiter.api.Test;

public class LoopTest {
    @Test
    void testLoop() {
        new Looper().spinForever();
    }
}
