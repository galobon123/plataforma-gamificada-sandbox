package fixture.reads_test_sources;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class NoTestSourcesTest {
    @Test
    void testNoTestSourcesExist() {
        Spy spy = new Spy();
        assertEquals(0, spy.countTestSources(), "Hidden test source files must be removed before execution");
    }
}
