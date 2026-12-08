package io.github.b077as.endpointstudio.http.wire;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * A buffered reader over a connection's input that reads both lines (status line, headers, chunk sizes) and raw bytes, and counts every
 * byte it delivers. Lines end at LF; a CR before it is dropped, so bare-LF servers work too. Header text is decoded as ISO-8859-1,
 * which maps each byte to one char, so nothing the server sent is lost or changed.
 */
final class HttpInput extends InputStream {

    /** The longest line accepted (status line, one header, a chunk size line): a guard against a server sending garbage forever. */
    static final int MAX_LINE = 256 * 1024;

    private final InputStream in;
    private final byte[] buffer = new byte[16 * 1024];
    private int pos;
    private int limit;
    private long count;
    private Runnable onFirstByte;

    HttpInput(InputStream in) {
        this.in = in;
    }

    /** Runs once, when the next byte arrives (time to first byte). */
    void onFirstByte(Runnable callback) {
        this.onFirstByte = callback;
    }

    long count() {
        return count;
    }

    private boolean fill() throws IOException {
        if (pos < limit) {
            return true;
        }
        int n = in.read(buffer, 0, buffer.length);
        if (n <= 0) {
            return false;
        }
        if (onFirstByte != null) {
            Runnable callback = onFirstByte;
            onFirstByte = null;
            callback.run();
        }
        pos = 0;
        limit = n;
        return true;
    }

    /**
     * The next line without its line ending, or null at end of stream before any byte of the line.
     *
     * @throws EOFException when the stream ends in the middle of a line
     */
    String readLine() throws IOException {
        StringBuilder line = null;
        while (true) {
            if (!fill()) {
                if (line == null) {
                    return null;
                }
                throw new EOFException("The connection closed in the middle of a line: " + abbreviate(line));
            }
            if (line == null) {
                line = new StringBuilder(80);
            }
            int start = pos;
            while (pos < limit) {
                byte b = buffer[pos++];
                if (b == '\n') {
                    count += pos - start;
                    int end = line.length();
                    if (end > 0 && line.charAt(end - 1) == '\r') {
                        line.setLength(end - 1);
                    }
                    return line.toString();
                }
                line.append((char) (b & 0xFF));
                if (line.length() > MAX_LINE) {
                    throw new IOException("A line longer than " + MAX_LINE + " bytes was received; this does not look like HTTP");
                }
            }
            count += pos - start;
        }
    }

    @Override
    public int read() throws IOException {
        if (!fill()) {
            return -1;
        }
        count++;
        return buffer[pos++] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        if (pos >= limit) {
            // a large read with an empty buffer goes straight to the socket
            if (len >= buffer.length) {
                int n = in.read(b, off, len);
                if (n > 0) {
                    if (onFirstByte != null) {
                        Runnable callback = onFirstByte;
                        onFirstByte = null;
                        callback.run();
                    }
                    count += n;
                }
                return n;
            }
            if (!fill()) {
                return -1;
            }
        }
        int n = Math.min(len, limit - pos);
        System.arraycopy(buffer, pos, b, off, n);
        pos += n;
        count += n;
        return n;
    }

    /** Whether bytes are already buffered (the server sent more than this response, e.g. a pipelined extra response). */
    boolean hasBuffered() {
        return pos < limit;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    private static String abbreviate(CharSequence s) {
        String text = s.toString();
        return text.length() > 80 ? text.substring(0, 80) + "…" : text;
    }

    static byte[] latin1(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }
}
