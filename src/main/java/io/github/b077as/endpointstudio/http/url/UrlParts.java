package io.github.b077as.endpointstudio.http.url;

import java.net.IDN;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A URL as the user typed it, split into its parts without decoding or normalising anything. A missing scheme means {@code http://}
 * (what every API client assumes for {@code localhost:3000/x}). The fragment is kept for display and never sent.
 *
 * @param scheme   lower case: http or https
 * @param userInfo {@code user:password} before an {@code @}, or null
 * @param host     as typed (an IPv6 address without its brackets)
 * @param port     -1 for the scheme's default
 * @param path     raw, never empty ("/" when none was typed)
 * @param query    raw text after {@code ?}, null when there is no {@code ?}, empty for a bare {@code ?}
 * @param fragment raw text after {@code #}, or null
 */
public record UrlParts(String scheme, String userInfo, String host, int port, String path, String query, String fragment) {

    /** A URL that cannot be sent; the message is for the user. */
    public static final class BadUrlException extends IllegalArgumentException {
        public BadUrlException(String message) {
            super(message);
        }
    }

    /** One query pair exactly as written ({@code a}, {@code a=}, {@code a=1}). */
    public record QueryParam(String key, String value, boolean hasEquals) {}

    public static UrlParts parse(String input) {
        if (input == null || input.isBlank()) {
            throw new BadUrlException("Enter a URL to send the request to");
        }
        String url = input.strip();
        String scheme;
        String rest;
        int schemeEnd = url.indexOf("://");
        if (schemeEnd > 0 && url.substring(0, schemeEnd).chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.')) {
            scheme = url.substring(0, schemeEnd).toLowerCase(Locale.ROOT);
            rest = url.substring(schemeEnd + 3);
        } else if (url.startsWith("//")) {
            scheme = "http";
            rest = url.substring(2);
        } else {
            scheme = "http";
            rest = url;
        }
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new BadUrlException("Only http:// and https:// URLs can be sent (this one starts with " + scheme + "://)");
        }

        int authorityEnd = indexOfAny(rest, "/?#");
        String authority = authorityEnd < 0 ? rest : rest.substring(0, authorityEnd);
        String afterAuthority = authorityEnd < 0 ? "" : rest.substring(authorityEnd);

        String userInfo = null;
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            userInfo = authority.substring(0, at);
            authority = authority.substring(at + 1);
        }

        String host;
        int port = -1;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) {
                throw new BadUrlException("The IPv6 address in the URL is missing its closing ]");
            }
            host = authority.substring(1, close);
            String after = authority.substring(close + 1);
            if (after.startsWith(":")) {
                port = parsePort(after.substring(1));
            } else if (!after.isEmpty()) {
                throw new BadUrlException("Unexpected text after the IPv6 address: " + after);
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) {
                host = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
            } else {
                host = authority;
            }
        }
        if (host.isEmpty()) {
            throw new BadUrlException("The URL has no host name");
        }
        if (host.indexOf(' ') >= 0) {
            throw new BadUrlException("The host name \"" + host + "\" contains a space");
        }

        String path = afterAuthority;
        String fragment = null;
        int hash = path.indexOf('#');
        if (hash >= 0) {
            fragment = path.substring(hash + 1);
            path = path.substring(0, hash);
        }
        String query = null;
        int question = path.indexOf('?');
        if (question >= 0) {
            query = path.substring(question + 1);
            path = path.substring(0, question);
        }
        if (path.isEmpty()) {
            path = "/";
        }
        return new UrlParts(scheme, userInfo, host, port, path, query, fragment);
    }

    private static int parsePort(String text) {
        if (text.isEmpty()) {
            return -1; // "host:" means the default port
        }
        try {
            int p = Integer.parseInt(text);
            if (p < 1 || p > 65535) {
                throw new BadUrlException("The port " + p + " is out of range (1–65535)");
            }
            return p;
        } catch (NumberFormatException e) {
            throw new BadUrlException("\"" + text + "\" is not a port number");
        }
    }

    private static int indexOfAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    public boolean secure() {
        return scheme.equals("https");
    }

    public int effectivePort() {
        return port > 0 ? port : (secure() ? 443 : 80);
    }

    public boolean defaultPort() {
        return port < 0 || port == (secure() ? 443 : 80);
    }

    /**
     * The host to connect to and to put in the Host header and TLS SNI: lower case, internationalised names as punycode
     * ({@code bücher.example} → {@code xn--bcher-kva.example}), IPv6 without brackets, a zone id ({@code %25eth0}) decoded.
     */
    public String asciiHost() {
        if (host.indexOf(':') >= 0) {
            return host.replace("%25", "%").toLowerCase(Locale.ROOT);
        }
        try {
            return IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            throw new BadUrlException("\"" + host + "\" is not a valid host name: " + e.getMessage());
        }
    }

    /** The Host header value: host (bracketed for IPv6) plus the port unless it is the default. */
    public String hostHeader() {
        String h = asciiHost();
        if (h.indexOf(':') >= 0) {
            h = "[" + h.replace("%", "%25") + "]";
        }
        return defaultPort() ? h : h + ":" + port;
    }

    /** The URL without query and fragment, as typed: {@code scheme://host:port/path}. */
    public String base() {
        String h = host.indexOf(':') >= 0 ? "[" + host + "]" : host;
        return scheme + "://" + (userInfo == null ? "" : userInfo + "@") + h + (port > 0 ? ":" + port : "") + path;
    }

    /** Splits a raw query into pairs, keeping the difference between {@code a}, {@code a=} and {@code a=1}. Nothing is decoded. */
    public static List<QueryParam> parseQuery(String query) {
        List<QueryParam> params = new ArrayList<>();
        if (query == null || query.isEmpty()) {
            return params;
        }
        for (String pair : query.split("&", -1)) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            if (eq < 0) {
                params.add(new QueryParam(pair, "", false));
            } else {
                params.add(new QueryParam(pair.substring(0, eq), pair.substring(eq + 1), true));
            }
        }
        return params;
    }
}
