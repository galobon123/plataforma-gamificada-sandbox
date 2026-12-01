package fixture.parameterized_one_fails;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.assertTrue;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ParameterizedTestClass {
    private final NumberChecker checker = new NumberChecker();

    @Order(1)
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void testValueIsNotTwo(int value) {
        assertTrue(checker.isNotTwo(value), "Expected number not to be 2");
    }

    @Order(2)
    @Test
    void testNormalPasses() {
        assertTrue(true);
    }
}
