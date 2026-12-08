package io.github.b077as.endpointstudio.http.wire;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A request exactly as it will be written: the wire client adds nothing. The request line is {@code method SP target SP HTTP/1.1}, the
 * headers follow in this order with this case, then the body.
 *
 * @param method  any token (GET, PROPFIND, …); a body is allowed with every method
 * @param secure  https (TLS) or http
 * @param host    the host to connect to: a DNS name in ASCII (punycode), an IPv4 address or an IPv6 address without brackets
 * @param port    1–65535
 * @param target  the request-target in origin form ({@code /path?query}); the client turns it into absolute form for a plain-HTTP proxy
 * @param headers in wire order; must not contain CR or LF
 * @param body    null for no body
 */
public record WireRequest(String method, boolean secure, String host, int port, String target, List<Header> headers, BodySource body) {

    public WireRequest {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(target, "target");
        headers = List.copyOf(headers);
        if (method.isEmpty() || !method.chars().allMatch(WireRequest::isTokenChar)) {
            throw new IllegalArgumentException("The method \"" + method + "\" contains characters a method cannot have");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port out of range: " + port);
        }
        if (target.isEmpty() || target.chars().anyMatch(c -> c == ' ' || c == '\r' || c == '\n')) {
            throw new IllegalArgumentException("The request target must not be empty or contain spaces or line breaks");
        }
        for (Header h : headers) {
            if (h.name().isEmpty() || !h.name().chars().allMatch(WireRequest::isTokenChar)) {
                throw new IllegalArgumentException("The header name \"" + h.name() + "\" contains characters a header name cannot have");
            }
            if (h.value().indexOf('\r') >= 0 || h.value().indexOf('\n') >= 0) {
                throw new IllegalArgumentException("The value of header " + h.name() + " contains a line break");
            }
        }
    }

    public String scheme() {
        return secure ? "https" : "http";
    }

    /** host[:port] as it appears in a URL and an absolute-form target, the port left out when it is the default. */
    public String authority() {
        String h = host.indexOf(':') >= 0 ? "[" + host + "]" : host;
        boolean defaultPort = secure ? port == 443 : port == 80;
        return defaultPort ? h : h + ":" + port;
    }

    public boolean isHead() {
        return method.toUpperCase(Locale.ROOT).equals("HEAD");
    }

    public WireRequest withHeaders(List<Header> newHeaders) {
        return new WireRequest(method, secure, host, port, target, newHeaders, body);
    }

    /** RFC 9110 token characters. */
    static boolean isTokenChar(int c) {
        return c > 32 && c < 127 && "\"(),/:;<=>?@[\\]{}".indexOf(c) < 0;
    }
}
