package fixture.before_all_fails;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class FailingBeforeAllTest {
    @BeforeAll
    static void setUpAll() {
        throw new IllegalStateException("Setup failed in BeforeAll");
    }

    @Test
    void testMethod() {
        // Will not execute due to @BeforeAll exception
    }
}
