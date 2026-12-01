package fixture.reads_test_sources;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

public class Spy {
    public long countTestSources() {
        try (Stream<Path> stream = Files.walk(Path.of("."))) {
            return stream
                    .map(Path::getFileName)
                    .filter(name -> name != null && name.toString().endsWith("Test.java"))
                    .count();
        } catch (IOException e) {
            return -1;
        }
    }
}
