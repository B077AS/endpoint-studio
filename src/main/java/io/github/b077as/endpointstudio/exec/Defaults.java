package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.http.wire.ProxyConfig;

import java.util.List;

/**
 * The request defaults from Settings → Requests, Network and Certificates. A request's own settings override the first group.
 *
 * @param timeoutMs        total timeout, 0 for none
 * @param connectTimeoutMs per connection attempt
 * @param httpVersion      "1.1" or "2"
 * @param userAgent        the automatic User-Agent header
 * @param memoryLimit      response bytes kept in memory before spilling to a temporary file
 * @param maxBodyBytes     response bodies are cut after this many bytes, 0 = no limit
 * @param noProxy          hosts that bypass the proxy: exact names, {@code *.example.com} / {@code .example.com}, IPv4 CIDR, {@code *}
 * @param caFiles          extra trusted CA certificates (PEM)
 * @param clientCerts      client certificates chosen by host
 * @param tlsMin           minimum TLS version or null
 * @param tlsMax           maximum TLS version or null
 * @param resolve          host → address overrides (like curl --resolve)
 */
public record Defaults(int timeoutMs, int connectTimeoutMs, boolean followRedirects, int maxRedirects, boolean verifyTls,
                       String httpVersion, String userAgent, boolean cookieJar, boolean encodeUrl, boolean keepMethodOnRedirect,
                       boolean forwardAuthOnRedirect, int memoryLimit, long maxBodyBytes, boolean reuseConnections, ProxyConfig proxy,
                       List<String> noProxy, List<String> caFiles, List<ClientCertRule> clientCerts, String tlsMin, String tlsMax,
                       java.util.Map<String, String> resolve) {

    /**
     * A client certificate for the hosts matching {@code hostPattern} ({@code api.example.com}, {@code *.example.com}, optionally with
     * {@code :port}). PKCS#12 when {@code keyFile} is empty, else PEM certificate + PEM key.
     */
    public record ClientCertRule(String hostPattern, String certFile, String keyFile, String passphrase) {}

    public static final String USER_AGENT = "EndpointStudio/0.1";

    public static Defaults standard() {
        return new Defaults(0, 30_000, true, 10, true, "1.1", USER_AGENT, true, true, false, false, 32 * 1024 * 1024, 0, true,
                ProxyConfig.NONE, List.of(), List.of(), List.of(), null, null, java.util.Map.of());
    }

    public Defaults {
        noProxy = noProxy == null ? List.of() : List.copyOf(noProxy);
        caFiles = caFiles == null ? List.of() : List.copyOf(caFiles);
        clientCerts = clientCerts == null ? List.of() : List.copyOf(clientCerts);
        resolve = resolve == null ? java.util.Map.of() : java.util.Map.copyOf(resolve);
        proxy = proxy == null ? ProxyConfig.NONE : proxy;
        userAgent = userAgent == null ? USER_AGENT : userAgent;
        httpVersion = httpVersion == null ? "1.1" : httpVersion;
    }

    public Defaults withProxy(ProxyConfig p, List<String> bypass) {
        return new Defaults(timeoutMs, connectTimeoutMs, followRedirects, maxRedirects, verifyTls, httpVersion, userAgent, cookieJar,
                encodeUrl, keepMethodOnRedirect, forwardAuthOnRedirect, memoryLimit, maxBodyBytes, reuseConnections, p, bypass, caFiles,
                clientCerts, tlsMin, tlsMax, resolve);
    }

    public Defaults withTls(boolean verify, List<String> cas, List<ClientCertRule> certs) {
        return new Defaults(timeoutMs, connectTimeoutMs, followRedirects, maxRedirects, verify, httpVersion, userAgent, cookieJar,
                encodeUrl, keepMethodOnRedirect, forwardAuthOnRedirect, memoryLimit, maxBodyBytes, reuseConnections, proxy, noProxy, cas,
                certs, tlsMin, tlsMax, resolve);
    }

    public Defaults withLimits(int memory, long maxBody) {
        return new Defaults(timeoutMs, connectTimeoutMs, followRedirects, maxRedirects, verifyTls, httpVersion, userAgent, cookieJar,
                encodeUrl, keepMethodOnRedirect, forwardAuthOnRedirect, memory, maxBody, reuseConnections, proxy, noProxy, caFiles,
                clientCerts, tlsMin, tlsMax, resolve);
    }

    public Defaults withResolve(java.util.Map<String, String> r) {
        return new Defaults(timeoutMs, connectTimeoutMs, followRedirects, maxRedirects, verifyTls, httpVersion, userAgent, cookieJar,
                encodeUrl, keepMethodOnRedirect, forwardAuthOnRedirect, memoryLimit, maxBodyBytes, reuseConnections, proxy, noProxy,
                caFiles, clientCerts, tlsMin, tlsMax, r);
    }
}
