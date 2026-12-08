package io.github.b077as.endpointstudio.cookies;

import java.util.Objects;

/**
 * A stored cookie (RFC 6265 §5.3).
 *
 * @param domain    lower case, without a leading dot
 * @param hostOnly  true when the server gave no Domain attribute: then only exactly {@code domain} gets it
 * @param expires   epoch milliseconds, or null for a session cookie (kept until the jar is cleared)
 * @param sameSite  Strict, Lax, None or null (stored and shown; an API client has no cross-site context to apply it to)
 * @param created   epoch milliseconds, kept when the cookie is replaced (orders cookies with the same path length)
 */
public record Cookie(String name, String value, String domain, boolean hostOnly, String path, Long expires, boolean secure,
                     boolean httpOnly, String sameSite, long created) {

    public Cookie {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(domain, "domain");
        Objects.requireNonNull(path, "path");
    }

    public boolean expired(long now) {
        return expires != null && expires <= now;
    }

    /** Same identity: name, domain and path (a new Set-Cookie with these replaces the old one). */
    public boolean sameAs(Cookie other) {
        return name.equals(other.name) && domain.equals(other.domain) && path.equals(other.path);
    }

    public Cookie withValue(String newValue) {
        return new Cookie(name, newValue, domain, hostOnly, path, expires, secure, httpOnly, sameSite, created);
    }

    public Cookie withCreated(long time) {
        return new Cookie(name, value, domain, hostOnly, path, expires, secure, httpOnly, sameSite, time);
    }
}
