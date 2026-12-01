package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Diagnostic helper that checks where the protocol directory ends up.
 */
@SuppressWarnings("PMD.CommentSize")
public final class ProtocolDirectoryProbe {

    private ProtocolDirectoryProbe() {
    }

    /**
     * Inspects protocol directory location relative to workDir.
     *
     * @param args the first argument is the workDir path
     * @throws IOException if directory creation fails
     */
    public static void main(String[] args) throws IOException {
        Path workDir = Path.of(args[0]);
        Path protocolDir = SuiteProtocol.createDirectory(workDir);
        try {
            System.out.println("PROTOCOL_DIR=" + protocolDir);
            if (protocolDir.startsWith(workDir)) {
                if (!protocolDir.getFileName().toString().startsWith(".")) {
                    System.err.println(
                            "protocol directory inside workDir is not hidden: "
                                    + protocolDir);
                    System.exit(1);
                }
                if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                    String perms = PosixFilePermissions.toString(
                            Files.getPosixFilePermissions(protocolDir));
                    if (!"rwx------".equals(perms)) {
                        System.err.println(
                                "protocol directory permissions are not owner-only: "
                                        + perms);
                        System.exit(2);
                    }
                }
            }
        } finally {
            SuiteProtocol.deleteQuietly(protocolDir);
        }
    }
}
