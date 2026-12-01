package ar.edu.utn.frc.tup.p4.executions.adapter;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 compartido por {@link ExecutionApplicationService} y
 * {@link DryRunApplicationService} (issue #355).
 */
final class Sha256 {

    private Sha256() {
    }

    /**
     * @param bytes input to digest
     * @return lowercase hex SHA-256 of {@code bytes}
     */
    static String hex(final byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }
}
