package fixture.quoted_tag;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class TaggedTest {
    private final Printer printer = new Printer();

    @Test
    @Tag("say\"hi\"")
    void testQuotedTag() {
        assertEquals("hi", printer.printHi());
    }

    @Test
    @Tag("back\\slash")
    void testBackslashTag() {
        assertEquals("\\", printer.printSlash());
    }
}
