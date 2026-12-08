package io.github.b077as.endpointstudio.http.tls;

import java.util.List;

/**
 * TLS settings for one request, after defaults and per-request overrides were combined.
 *
 * @param verify       check the server's certificate and host name
 * @param caFiles      extra trusted certificates (PEM files, each may hold several), added to the JDK's own
 * @param clientCert   the client certificate to present, or null
 * @param minVersion   e.g. "TLSv1.2"; null for the JDK default
 * @param maxVersion   e.g. "TLSv1.3"; null for the JDK default
 * @param sni          send the host name in the handshake
 */
public record TlsConfig(boolean verify, List<String> caFiles, ClientCert clientCert, String minVersion, String maxVersion, boolean sni) {

    /**
     * A client certificate: a PKCS#12 file ({@code .p12}/{@code .pfx}) with {@code certFile} only, or a PEM certificate plus a PEM
     * private key ({@code keyFile}, PKCS#8, optionally encrypted).
     */
    public record ClientCert(String certFile, String keyFile, String passphrase) {}

    public static final TlsConfig DEFAULT = new TlsConfig(true, List.of(), null, null, null, true);

    public TlsConfig {
        caFiles = caFiles == null ? List.of() : List.copyOf(caFiles);
    }

    public TlsConfig withVerify(boolean value) {
        return new TlsConfig(value, caFiles, clientCert, minVersion, maxVersion, sni);
    }
}
