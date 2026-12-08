package io.github.b077as.endpointstudio.http.url;

import java.nio.charset.StandardCharsets;

/**
 * The URL encoding rule (see docs/research.md, quirk 5): <b>send what was typed and encode only what is illegal in that part of the
 * URL</b>. An existing valid {@code %XX} is never encoded again, reserved characters the user typed stay as they are, and characters
 * that cannot appear in a URL (space, control characters, non-ASCII, {@code " < > \ ^ ` { | }}) are percent-encoded as UTF-8.
 *
 * <p>In a query key or value from the parameter table, {@code &} and {@code #} (and {@code =} in a key) are encoded too, because they
 * would split the pair. {@code +} is kept: servers read it as a space, which is what people who type it mean.
 */
public final class UrlEncoder {

    private UrlEncoder() {}

    private static final String HEX = "0123456789ABCDEF";

    /** A path (with its slashes). */
    public static String path(String path) {
        return encode(path, Part.PATH);
    }

    /** One query key from the table. */
    public static String queryKey(String key) {
        return encode(key, Part.QUERY_KEY);
    }

    /** One query value from the table. */
    public static String queryValue(String value) {
        return encode(value, Part.QUERY_VALUE);
    }

    /** A whole query string as typed in the URL bar (keeps its {@code &} and {@code =}). */
    public static String query(String query) {
        return encode(query, Part.QUERY);
    }

    /** For x-www-form-urlencoded bodies: everything but unreserved characters is encoded; space is {@code +} or {@code %20}. */
    public static String form(String text, boolean spaceAsPlus) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if (isUnreserved(c)) {
                sb.append((char) c);
            } else if (c == ' ' && spaceAsPlus) {
                sb.append('+');
            } else {
                appendEscaped(sb, c);
            }
        }
        return sb.toString();
    }

    /** RFC 3986 encoding of everything but unreserved characters (used by OAuth 1 and AWS signatures). */
    public static String strict(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if (isUnreserved(c)) {
                sb.append((char) c);
            } else {
                appendEscaped(sb, c);
            }
        }
        return sb.toString();
    }

    private enum Part { PATH, QUERY, QUERY_KEY, QUERY_VALUE }

    private static String encode(String text, Part part) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length() + 8);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            int c = bytes[i] & 0xFF;
            if (c == '%' && i + 2 < bytes.length && isHex(bytes[i + 1]) && isHex(bytes[i + 2])) {
                sb.append('%').append((char) bytes[i + 1]).append((char) bytes[i + 2]);
                i += 2;
                continue;
            }
            if (keeps(c, part)) {
                sb.append((char) c);
            } else {
                appendEscaped(sb, c);
            }
        }
        return sb.toString();
    }

    private static boolean keeps(int c, Part part) {
        if (c >= 0x80 || c <= 0x20 || c == 0x7F) {
            return false; // non-ASCII (as UTF-8 bytes), space and controls
        }
        switch (c) {
            case '"', '<', '>', '\\', '^', '`', '{', '|', '}' -> {
                return false;
            }
            case '%' -> {
                return false; // a lone % (not followed by two hex digits)
            }
            case '#' -> {
                return false; // would start the fragment
            }
            case '?' -> {
                return part != Part.PATH; // a ? in the path would start the query
            }
            case '&' -> {
                return part == Part.PATH || part == Part.QUERY;
            }
            case '=' -> {
                return part != Part.QUERY_KEY;
            }
            default -> {
                return true;
            }
        }
    }

    static boolean isUnreserved(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~';
    }

    private static boolean isHex(byte b) {
        return (b >= '0' && b <= '9') || (b >= 'a' && b <= 'f') || (b >= 'A' && b <= 'F');
    }

    private static void appendEscaped(StringBuilder sb, int c) {
        sb.append('%').append(HEX.charAt(c >> 4)).append(HEX.charAt(c & 0xF));
    }

    /** Decodes %XX (and optionally + as space); invalid escapes stay as they are. */
    public static String decode(String text, boolean plusAsSpace) {
        if (text == null || (text.indexOf('%') < 0 && (!plusAsSpace || text.indexOf('+') < 0))) {
            return text;
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(text.length());
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            byte b = bytes[i];
            if (b == '%' && i + 2 < bytes.length && isHex(bytes[i + 1]) && isHex(bytes[i + 2])) {
                out.write(Character.digit(bytes[i + 1], 16) * 16 + Character.digit(bytes[i + 2], 16));
                i += 2;
            } else if (b == '+' && plusAsSpace) {
                out.write(' ');
            } else {
                out.write(b);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
