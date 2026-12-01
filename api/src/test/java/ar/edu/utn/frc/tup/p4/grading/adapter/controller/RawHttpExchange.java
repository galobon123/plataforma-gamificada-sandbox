package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * Test helper: one raw HTTP/1.1 exchange over a plain socket, so a test can
 * send what {@code HttpClient} refuses to (chunked without length, a lying
 * Content-Length, a half-closed connection). The read is bounded by
 * {@link #SO_TIMEOUT_MS}.
 */
final class RawHttpExchange {

    /** Client read timeout; the exchange never waits longer than this. */
    static final int SO_TIMEOUT_MS = 5_000;

    private static final byte[] HEADER_END = {'\r', '\n', '\r', '\n'};

    private RawHttpExchange() {
    }

    /**
     * The outcome of one exchange.
     *
     * @param timedOut true when no complete response arrived within the timeout
     * @param status the HTTP status, or 0 when none was read
     * @param headers the raw header block
     * @param body the raw bytes after the header block
     * @param elapsedMs the time the exchange took
     */
    record Response(boolean timedOut, int status, String headers, String body, long elapsedMs) {
    }

    /**
     * @param port the server port
     * @param head the request line and headers, each ending in CRLF, without the blank line
     * @param body the bytes to send after the blank line
     * @param halfClose whether to shut down the output side after writing
     * @return what came back, or a timed-out response
     * @throws IOException on a socket failure other than the read timeout
     */
    static Response exchange(final int port, final String head, final String body, final boolean halfClose)
            throws IOException {
        final long started = System.nanoTime();
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(SO_TIMEOUT_MS);
            final OutputStream out = socket.getOutputStream();
            out.write((head + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.flush();
            if (halfClose) {
                socket.shutdownOutput();
            }
            return read(socket.getInputStream(), started);
        }
    }

    private static Response read(final InputStream in, final long started) throws IOException {
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        final byte[] chunk = new byte[4096];
        try {
            int n = in.read(chunk);
            while (n >= 0) {
                buffer.write(chunk, 0, n);
                if (complete(buffer.toByteArray())) {
                    break;
                }
                n = in.read(chunk);
            }
        } catch (SocketTimeoutException timeout) {
            return new Response(true, 0, "", "", elapsed(started));
        } catch (IOException reset) {
            if (buffer.size() == 0) {
                return new Response(true, 0, "", "", elapsed(started));
            }
        }
        return parse(buffer.toByteArray(), started);
    }

    /** True once the header block and the declared Content-Length of the body have arrived. */
    private static boolean complete(final byte[] bytes) {
        final int end = indexOf(bytes, HEADER_END);
        if (end < 0) {
            return false;
        }
        final String headers = new String(bytes, 0, end, StandardCharsets.ISO_8859_1);
        final int bodyLength = bytes.length - (end + HEADER_END.length);
        for (String line : headers.split("\r\n")) {
            if (line.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                return bodyLength >= Integer.parseInt(line.substring(15).trim());
            }
        }
        return !headers.toLowerCase(java.util.Locale.ROOT).contains("transfer-encoding: chunked");
    }

    private static Response parse(final byte[] bytes, final long started) {
        final int end = indexOf(bytes, HEADER_END);
        final String text = new String(bytes, StandardCharsets.UTF_8);
        if (end < 0) {
            return new Response(true, 0, text, "", elapsed(started));
        }
        final String headers = new String(bytes, 0, end, StandardCharsets.ISO_8859_1);
        final String body = new String(bytes, end + HEADER_END.length,
                bytes.length - end - HEADER_END.length, StandardCharsets.UTF_8);
        final String[] statusLine = headers.split("\r\n", 2)[0].split(" ");
        return new Response(false, Integer.parseInt(statusLine[1]), headers, body, elapsed(started));
    }

    private static int indexOf(final byte[] data, final byte[] pattern) {
        for (int i = 0; i <= data.length - pattern.length; i++) {
            int j = 0;
            while (j < pattern.length && data[i + j] == pattern[j]) {
                j++;
            }
            if (j == pattern.length) {
                return i;
            }
        }
        return -1;
    }

    private static long elapsed(final long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
