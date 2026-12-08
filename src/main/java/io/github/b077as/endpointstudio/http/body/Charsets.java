package io.github.b077as.endpointstudio.http.body;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out which character set a text body is in, in this order: the Content-Type's charset, a byte order mark, the format's own rule
 * (JSON is always UTF-8; XML and HTML declare it inside), then a guess (valid UTF-8, else Windows-1252). The result says where the
 * answer came from, so the UI can show it and offer to switch.
 */
public final class Charsets {

    private Charsets() {}

    public record Detected(Charset charset, String source, int bomLength) {}

    private static final Pattern XML_DECL = Pattern.compile("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._:-]+)[\"']");
    private static final Pattern META_CHARSET = Pattern.compile("<meta[^>]+charset\\s*=\\s*[\"']?([A-Za-z0-9._:-]+)", Pattern.CASE_INSENSITIVE);

    public static Detected detect(MediaType type, byte[] prefix) {
        return detect(type, prefix, false);
    }

    /** @param truncated {@code prefix} is only the start of the body, so it may end in the middle of a character */
    public static Detected detect(MediaType type, byte[] prefix, boolean truncated) {
        int bom = bomLength(prefix);
        if (type != null && type.param("charset") != null) {
            Charset declared = forName(type.param("charset"));
            if (declared != null) {
                return new Detected(declared, "Content-Type", bom > 0 && bomCharset(prefix).equals(declared) ? bom : 0);
            }
        }
        if (bom > 0) {
            return new Detected(bomCharset(prefix), "byte order mark", bom);
        }
        if (type != null && type.isJson()) {
            return new Detected(StandardCharsets.UTF_8, "JSON is always UTF-8", 0);
        }
        String ascii = new String(prefix, 0, Math.min(prefix.length, 2048), StandardCharsets.ISO_8859_1);
        if (type == null || type.isXml() || type.isHtml() || ascii.stripLeading().startsWith("<")) {
            Matcher xml = XML_DECL.matcher(ascii);
            if (xml.find()) {
                Charset c = forName(xml.group(1));
                if (c != null) {
                    return new Detected(c, "XML declaration", 0);
                }
            }
            if (type == null || type.isHtml()) {
                Matcher meta = META_CHARSET.matcher(ascii);
                if (meta.find()) {
                    Charset c = forName(meta.group(1));
                    if (c != null) {
                        return new Detected(c, "HTML meta tag", 0);
                    }
                }
            }
            if (type != null && type.isXml()) {
                return new Detected(StandardCharsets.UTF_8, "XML default", 0);
            }
        }
        if (truncated ? isValidUtf8(prefix) : isCompleteUtf8(prefix)) {
            return new Detected(StandardCharsets.UTF_8, "guessed (valid UTF-8)", 0);
        }
        return new Detected(Charset.forName("windows-1252"), "guessed (not valid UTF-8)", 0);
    }

    public static Charset forName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String n = name.trim().toLowerCase(Locale.ROOT);
        // what browsers do: ISO-8859-1 and US-ASCII labels mean Windows-1252
        if (n.equals("iso-8859-1") || n.equals("latin1") || n.equals("us-ascii") || n.equals("ascii")) {
            n = "windows-1252";
        }
        if (n.equals("utf8")) {
            n = "utf-8";
        }
        try {
            return Charset.forName(n);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            return null;
        }
    }

    static int bomLength(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) {
            return 3;
        }
        if (b.length >= 4 && ((b[0] == 0 && b[1] == 0 && (b[2] & 0xFF) == 0xFE && (b[3] & 0xFF) == 0xFF)
                || ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE && b[2] == 0 && b[3] == 0))) {
            return 4;
        }
        if (b.length >= 2 && (((b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) || ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE))) {
            return 2;
        }
        return 0;
    }

    private static Charset bomCharset(byte[] b) {
        return switch (bomLength(b)) {
            case 3 -> StandardCharsets.UTF_8;
            case 4 -> b[0] == 0 ? Charset.forName("UTF-32BE") : Charset.forName("UTF-32LE");
            case 2 -> (b[0] & 0xFF) == 0xFE ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE;
            default -> StandardCharsets.UTF_8;
        };
    }

    /** Valid UTF-8, allowing a sequence cut off at the very end (the prefix may stop in the middle of a character). */
    public static boolean isValidUtf8(byte[] bytes) {
        int end = bytes.length;
        // step back over a possibly incomplete final sequence
        int back = 0;
        while (back < 3 && end - back - 1 >= 0 && (bytes[end - back - 1] & 0xC0) == 0x80) {
            back++;
        }
        if (end - back - 1 >= 0) {
            int lead = bytes[end - back - 1] & 0xFF;
            int need = lead >= 0xF0 ? 3 : lead >= 0xE0 ? 2 : lead >= 0xC0 ? 1 : 0;
            if (need > back) {
                end = end - back - 1;
            }
        }
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, end));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** Valid UTF-8 from start to end, with no allowance for a cut-off final character. */
    public static boolean isCompleteUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    /** Whether bytes look like text: no NUL bytes and mostly printable, or valid UTF-8. Used when there is no Content-Type. */
    public static boolean looksLikeText(byte[] prefix) {
        if (prefix.length == 0) {
            return true;
        }
        if (bomLength(prefix) > 0) {
            return true;
        }
        int control = 0;
        for (byte b : prefix) {
            int c = b & 0xFF;
            if (c == 0) {
                return false;
            }
            if (c < 0x20 && c != '\n' && c != '\r' && c != '\t' && c != '\f') {
                control++;
            }
        }
        return control * 20 < prefix.length && isValidUtf8(prefix);
    }

    /** Decodes with replacement characters for bad bytes, skipping a BOM. */
    public static String decode(byte[] bytes, Detected detected) {
        return new String(bytes, detected.bomLength(), bytes.length - detected.bomLength(), detected.charset());
    }
}
