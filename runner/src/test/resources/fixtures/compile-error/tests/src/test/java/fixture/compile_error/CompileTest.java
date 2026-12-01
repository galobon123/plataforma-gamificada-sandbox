package fixture.compile_error;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class CompileTest {
    @Test
    void testValue() {
        assertEquals(10, new BrokenClass().getValue());
    }
}
