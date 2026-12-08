package io.github.b077as.endpointstudio.http.wire;

import java.util.Objects;

/**
 * How to reach the target.
 *
 * <ul>
 *   <li>{@code HTTP}: plain HTTP targets go to the proxy with an absolute-form target; HTTPS targets get a CONNECT tunnel.</li>
 *   <li>{@code SOCKS5}: RFC 1928 with optional RFC 1929 username/password; {@code remoteDns} sends the host name to the proxy
 *       (curl's socks5h) instead of resolving it here.</li>
 *   <li>{@code SOCKS4}: SOCKS4, or SOCKS4a when {@code remoteDns}.</li>
 * </ul>
 */
public record ProxyConfig(Type type, String host, int port, String username, String password, boolean remoteDns) {

    public enum Type { NONE, HTTP, SOCKS4, SOCKS5 }

    public static final ProxyConfig NONE = new ProxyConfig(Type.NONE, "", 0, null, null, false);

    public ProxyConfig {
        Objects.requireNonNull(type, "type");
        if (type != Type.NONE) {
            Objects.requireNonNull(host, "host");
            if (host.isBlank() || port < 1 || port > 65535) {
                throw new IllegalArgumentException("The proxy needs a host and a port between 1 and 65535");
            }
        }
    }

    public boolean hasCredentials() {
        return username != null && !username.isEmpty();
    }

    /** What makes two proxies interchangeable for connection reuse (the password is part of it, but never shown). */
    String poolKey() {
        return type == Type.NONE ? "direct" : type + "://" + (hasCredentials() ? username + ":" + Objects.hashCode(password) + "@" : "")
                + host + ":" + port + (remoteDns ? "/r" : "");
    }

    @Override
    public String toString() {
        return type == Type.NONE ? "no proxy" : type + " " + host + ":" + port + (hasCredentials() ? " as " + username : "");
    }
}
