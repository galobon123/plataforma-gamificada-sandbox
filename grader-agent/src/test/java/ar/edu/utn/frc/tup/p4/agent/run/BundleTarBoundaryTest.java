package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The header of {@link BundleTar} carries no clock time, which keeps the bundle reproducible. */
class BundleTarBoundaryTest {

    @Test
    void entriesHaveAZeroModificationTime() throws Exception {
        Map<String, byte[]> files = Map.of("index.js", "console.log('hi');".getBytes(StandardCharsets.UTF_8));

        try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(BundleTar.write(files)))) {
            TarArchiveEntry entry = in.getNextEntry();
            assertThat(entry.getName()).isEqualTo("index.js");
            assertThat(entry.getModTime().getTime()).isZero();
        }
    }
}
