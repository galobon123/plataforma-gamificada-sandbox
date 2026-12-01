package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.OptionalLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class OomKillCounterTest {

    @Test
    void readsTheOomKillCountOfMemoryEvents(@TempDir Path root) throws IOException {
        Path events = root.resolve("memory.events");
        Files.writeString(events, "low 0\nhigh 0\nmax 12\noom 3\noom_kill 2\noom_group_kill 0\n");

        assertThat(new OomKillCounter(events).read()).isEqualTo(OptionalLong.of(2));
    }

    @Test
    void aMissingFileIsUnknown(@TempDir Path root) {
        assertThat(new OomKillCounter(root.resolve("memory.events")).read()).isEmpty();
    }

    @Test
    void aFileWithoutTheOomKillCountIsUnknown(@TempDir Path root) throws IOException {
        Path events = root.resolve("memory.events");
        Files.writeString(events, "low 0\nhigh 0\nmax 0\noom 0\n");

        assertThat(new OomKillCounter(events).read()).isEmpty();
    }

    @Test
    void aMalformedOomKillCountIsUnknown(@TempDir Path root) throws IOException {
        Path events = root.resolve("memory.events");
        Files.writeString(events, "oom_kill many\n");

        assertThat(new OomKillCounter(events).read()).isEmpty();
    }
}
