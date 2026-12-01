package fixture.overlay_same_path;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class GreeterTest {
    @Test
    void testGreet() {
        Greeter greeter = new Greeter();
        assertEquals("Hola, Ana", greeter.greet("Ana"));
    }
}
