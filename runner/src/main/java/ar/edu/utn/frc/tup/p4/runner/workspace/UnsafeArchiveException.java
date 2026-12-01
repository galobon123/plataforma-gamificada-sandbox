package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;

/**
 * An archive was refused because it breaks the policy of the runner (an entry that escapes the target, a link, a
 * special file or a size over a limit). Nothing from the offending entry is written.
 */
@SuppressWarnings("PMD.CommentSize")
public class UnsafeArchiveException extends IOException {

    private static final long serialVersionUID = 1L;

    /** Most characters of an entry name that an error message repeats. */
    private static final int MAX_NAME_SHOWN = 80;

    /**
     * Creates the exception.
     *
     * @param message which entry or limit was refused and why
     */
    public UnsafeArchiveException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping the failure that caused it.
     *
     * @param message which entry or limit was refused and why
     * @param cause   the failure behind the refusal
     */
    public UnsafeArchiveException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Creates the exception for one entry. A very long name is cut so the message stays readable.
     *
     * @param name   name of the entry as it is in the archive
     * @param reason why it was refused
     * @return the exception, with a message such as {@code entry 'a/b' is an absolute path}
     */
    static UnsafeArchiveException forEntry(String name, String reason) {
        String shown = name.length() > MAX_NAME_SHOWN ? name.substring(0, MAX_NAME_SHOWN) + "..." : name;
        return new UnsafeArchiveException("entry '" + shown + "' " + reason);
    }
}
