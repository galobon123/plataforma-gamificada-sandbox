package fixture.compile_error;

public class BrokenClass {
    public int getValue() {
        return 10 // Missing semicolon intentionally
    }
}
