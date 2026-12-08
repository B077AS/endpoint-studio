package io.github.b077as.endpointstudio.http.wire;

import java.io.IOException;

/**
 * A failed exchange, with the phase it failed in so the message for the user can say what went wrong ("could not resolve",
 * "connection refused", "the certificate has expired"…). The cause is the original exception.
 */
public final class WireException extends IOException {

    public enum Phase { DNS, CONNECT, PROXY, TLS, SEND, RECEIVE, TIMEOUT, CANCELLED }

    private final Phase phase;
    private final String host;
    private final int port;

    public WireException(Phase phase, String host, int port, String message, Throwable cause) {
        super(message, cause);
        this.phase = phase;
        this.host = host;
        this.port = port;
    }

    public Phase phase() {
        return phase;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }
}
