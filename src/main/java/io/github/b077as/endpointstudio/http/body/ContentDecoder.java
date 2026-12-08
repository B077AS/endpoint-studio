package io.github.b077as.endpointstudio.http.body;

import io.airlift.compress.zstd.ZstdInputStream;
import org.brotli.dec.BrotliInputStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Undoes Content-Encoding: gzip (and x-gzip), deflate (zlib-wrapped or raw, both are seen in the wild), br and zstd, stacked in any order
 * ({@code Content-Encoding: gzip, br} was applied gzip first, so it is decoded br first). A server that announces an encoding but sends
 * something else does not make the response unreadable: the raw bytes are kept and the result says why.
 */
public final class ContentDecoder {

    private ContentDecoder() {}

    /**
     * @param body     the decoded body, or the raw one when nothing was decoded
     * @param decoded  the encodings that were undone, in the order they were undone
     * @param warning  why decoding stopped early, or null
     */
    public record Result(BodyStore body, List<String> decoded, String warning) {}

    /** The encodings named by the Content-Encoding header values, in the order they were applied. */
    public static List<String> parse(List<String> headerValues) {
        List<String> list = new ArrayList<>();
        for (String value : headerValues) {
            for (String part : value.split(",")) {
                String p = part.trim().toLowerCase(Locale.ROOT);
                if (!p.isEmpty() && !p.equals("identity")) {
                    list.add(p);
                }
            }
        }
        return list;
    }

    /**
     * Decodes {@code raw} into a new store. {@code raw} stays untouched (it is shown in the raw view); the caller closes both.
     */
    public static Result decode(BodyStore raw, List<String> encodings, int memoryLimit) {
        if (encodings.isEmpty() || raw.size() == 0) {
            return new Result(raw, List.of(), null);
        }
        BodyStore current = raw;
        List<String> done = new ArrayList<>();
        for (int i = encodings.size() - 1; i >= 0; i--) {
            String encoding = encodings.get(i);
            if (!isSupported(encoding)) {
                return new Result(current, done, "The body is encoded with \"" + encoding + "\", which Endpoint Studio cannot decode; it is shown as received");
            }
            BodyStore next = new BodyStore(memoryLimit);
            try (InputStream in = current.open(); InputStream decoder = decoder(encoding, in)) {
                decoder.transferTo(next);
                next.finish();
            } catch (IOException | RuntimeException e) {
                next.close();
                String what = done.isEmpty() ? "as received" : "after undoing " + String.join(", ", done);
                return new Result(current, done, "The server said the body is " + encoding + "-encoded, but it could not be decoded ("
                        + message(e) + "); it is shown " + what);
            }
            if (current != raw) {
                current.close();
            }
            current = next;
            done.add(encoding);
        }
        return new Result(current, done, null);
    }

    public static boolean isSupported(String encoding) {
        return switch (encoding) {
            case "gzip", "x-gzip", "deflate", "br", "zstd" -> true;
            default -> false;
        };
    }

    private static InputStream decoder(String encoding, InputStream in) throws IOException {
        return switch (encoding) {
            case "gzip", "x-gzip" -> new GZIPInputStream(in, 16 * 1024);
            case "deflate" -> deflate(in);
            case "br" -> new BrotliInputStream(in);
            case "zstd" -> new ZstdInputStream(in);
            default -> throw new IOException("unsupported encoding " + encoding);
        };
    }

    /** RFC 9110 says deflate means zlib format, but many servers send raw deflate: look at the first two bytes to tell. */
    private static InputStream deflate(InputStream in) throws IOException {
        BufferedInputStream buffered = new BufferedInputStream(in, 2);
        buffered.mark(2);
        int b0 = buffered.read();
        int b1 = buffered.read();
        buffered.reset();
        boolean zlib = b0 >= 0 && b1 >= 0 && (b0 & 0x0F) == 8 && ((b0 << 8) | b1) % 31 == 0;
        return new InflaterInputStream(buffered, new Inflater(!zlib), 16 * 1024);
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
