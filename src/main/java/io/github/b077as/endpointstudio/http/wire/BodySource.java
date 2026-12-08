package io.github.b077as.endpointstudio.http.wire;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The body of a request. It can be opened more than once (a redirect that keeps the body, an authentication retry), so it is a recipe
 * for a stream rather than a stream.
 */
public interface BodySource {

    /** The number of bytes, or -1 when unknown (then the body is sent chunked). */
    long length();

    InputStream open() throws IOException;

    /** The body as bytes when it is small enough to keep (for the "what was sent" view and for signatures), else null. */
    default byte[] bytesIfSmall(int limit) throws IOException {
        long length = length();
        if (length < 0 || length > limit) {
            return null;
        }
        try (InputStream in = open()) {
            return in.readAllBytes();
        }
    }

    BodySource EMPTY = ofBytes(new byte[0]);

    static BodySource ofBytes(byte[] bytes) {
        byte[] copy = bytes.clone();
        return new BodySource() {
            @Override
            public long length() {
                return copy.length;
            }

            @Override
            public InputStream open() {
                return new ByteArrayInputStream(copy);
            }

            @Override
            public byte[] bytesIfSmall(int limit) {
                return copy.length <= limit ? copy.clone() : null;
            }
        };
    }

    static BodySource ofFile(Path file) throws IOException {
        long size = Files.size(file);
        return new BodySource() {
            @Override
            public long length() {
                return size;
            }

            @Override
            public InputStream open() throws IOException {
                return Files.newInputStream(file);
            }
        };
    }

    /** Several sources one after another (multipart: text, file, text…). The length is known when every part's is. */
    static BodySource concat(List<BodySource> parts) {
        List<BodySource> copy = List.copyOf(parts);
        long total = 0;
        for (BodySource part : copy) {
            if (part.length() < 0) {
                total = -1;
                break;
            }
            total += part.length();
        }
        long length = total;
        return new BodySource() {
            @Override
            public long length() {
                return length;
            }

            @Override
            public InputStream open() throws IOException {
                List<InputStream> streams = new ArrayList<>();
                try {
                    for (BodySource part : copy) {
                        streams.add(part.open());
                    }
                } catch (IOException e) {
                    for (InputStream s : streams) {
                        s.close();
                    }
                    throw e;
                }
                return new SequenceInputStream(Collections.enumeration(streams));
            }
        };
    }

    /** A stream of unknown length: sent with chunked transfer coding. Opened once only. */
    static BodySource streaming(InputStream in) {
        return new BodySource() {
            private boolean used;

            @Override
            public long length() {
                return -1;
            }

            @Override
            public synchronized InputStream open() throws IOException {
                if (used) {
                    throw new IOException("This body can only be sent once");
                }
                used = true;
                return in;
            }
        };
    }
}
