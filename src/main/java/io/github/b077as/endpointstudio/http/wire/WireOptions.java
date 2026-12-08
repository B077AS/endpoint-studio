package io.github.b077as.endpointstudio.http.wire;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * How one request is sent.
 *
 * @param connectTimeout        per connection attempt (DNS + TCP + proxy handshake + TLS)
 * @param totalTimeout          the whole exchange, null for none
 * @param tls                   used for https targets
 * @param proxy                 {@link ProxyConfig#NONE} for a direct connection
 * @param resolve               host name (lower case) → address to use instead of DNS, like curl's {@code --resolve}
 * @param reuseConnections      keep-alive pooling; off means a fresh connection every time (exact timing every time)
 * @param memoryLimit           bytes of a response body held in memory before it moves to a temporary file
 * @param maxBodyBytes          stop reading a response body after this many bytes (0 = no limit)
 * @param expectContinueTimeout how long to wait for "100 Continue" when the request has {@code Expect: 100-continue}
 * @param progress              told about downloaded bytes, may be null
 */
public record WireOptions(Duration connectTimeout, Duration totalTimeout, TlsSetup tls, ProxyConfig proxy, Map<String, String> resolve,
                          boolean reuseConnections, int memoryLimit, long maxBodyBytes, Duration expectContinueTimeout,
                          Progress progress) {

    /** Download progress: bytes of the body read so far, and the total when the server said it. */
    @FunctionalInterface
    public interface Progress {
        void bytes(long received, long expected);
    }

    public WireOptions {
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        Objects.requireNonNull(tls, "tls");
        Objects.requireNonNull(proxy, "proxy");
        resolve = resolve == null ? Map.of() : Map.copyOf(resolve);
        expectContinueTimeout = expectContinueTimeout == null ? Duration.ofSeconds(1) : expectContinueTimeout;
    }

    public static WireOptions defaults() {
        return new WireOptions(Duration.ofSeconds(30), null, TlsSetup.systemDefault(), ProxyConfig.NONE, Map.of(), true,
                32 * 1024 * 1024, 0, Duration.ofSeconds(1), null);
    }

    public WireOptions withTls(TlsSetup value) {
        return new WireOptions(connectTimeout, totalTimeout, value, proxy, resolve, reuseConnections, memoryLimit, maxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withProxy(ProxyConfig value) {
        return new WireOptions(connectTimeout, totalTimeout, tls, value, resolve, reuseConnections, memoryLimit, maxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withTotalTimeout(Duration value) {
        return new WireOptions(connectTimeout, value, tls, proxy, resolve, reuseConnections, memoryLimit, maxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withConnectTimeout(Duration value) {
        return new WireOptions(value, totalTimeout, tls, proxy, resolve, reuseConnections, memoryLimit, maxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withReuseConnections(boolean value) {
        return new WireOptions(connectTimeout, totalTimeout, tls, proxy, resolve, value, memoryLimit, maxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withResolve(Map<String, String> value) {
        return new WireOptions(connectTimeout, totalTimeout, tls, proxy, value, reuseConnections, memoryLimit, maxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withLimits(int newMemoryLimit, long newMaxBodyBytes) {
        return new WireOptions(connectTimeout, totalTimeout, tls, proxy, resolve, reuseConnections, newMemoryLimit, newMaxBodyBytes,
                expectContinueTimeout, progress);
    }

    public WireOptions withProgress(Progress value) {
        return new WireOptions(connectTimeout, totalTimeout, tls, proxy, resolve, reuseConnections, memoryLimit, maxBodyBytes,
                expectContinueTimeout, value);
    }

    public WireOptions withExpectContinueTimeout(Duration value) {
        return new WireOptions(connectTimeout, totalTimeout, tls, proxy, resolve, reuseConnections, memoryLimit, maxBodyBytes,
                value, progress);
    }
}
