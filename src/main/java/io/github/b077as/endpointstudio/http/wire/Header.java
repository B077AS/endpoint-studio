package io.github.b077as.endpointstudio.http.wire;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * One header line exactly as it is sent or was received: the name keeps its case, duplicates are separate lines and the order of a
 * list of headers is the order on the wire.
 */
public record Header(String name, String value) {

    public Header {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
    }

    public boolean is(String other) {
        return name.equalsIgnoreCase(other);
    }

    /** The first value of a header in a list, compared case-insensitively. */
    public static Optional<String> first(List<Header> headers, String name) {
        for (Header h : headers) {
            if (h.is(name)) {
                return Optional.of(h.value());
            }
        }
        return Optional.empty();
    }

    /** Every value of a header in a list, in order. */
    public static List<String> all(List<Header> headers, String name) {
        return headers.stream().filter(h -> h.is(name)).map(Header::value).toList();
    }

    public static boolean has(List<Header> headers, String name) {
        return first(headers, name).isPresent();
    }

    /** Whether a comma-separated header (Connection, Transfer-Encoding) contains a token, case-insensitively. */
    public static boolean hasToken(List<Header> headers, String name, String token) {
        String wanted = token.toLowerCase(Locale.ROOT);
        for (String value : all(headers, name)) {
            for (String part : value.split(",")) {
                if (part.trim().toLowerCase(Locale.ROOT).equals(wanted)) {
                    return true;
                }
            }
        }
        return false;
    }
}
