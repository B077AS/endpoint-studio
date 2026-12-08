package io.github.b077as.endpointstudio.http.wire;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import java.util.List;
import java.util.Objects;

/**
 * Everything the wire client needs for a TLS connection, built by {@code http.tls.TlsFactory} from the settings.
 *
 * @param context        the SSL context (the HTTP/2 client needs it rather than a socket factory)
 * @param factory        trust (verified, extra CAs, or trust-all) and client certificates are inside it
 * @param verifyHostname check the certificate's names against the host (off when the user turned verification off)
 * @param sni            send the host name in the handshake (never for IP addresses)
 * @param protocols      TLS versions to enable, null for the JDK's defaults
 * @param key            identifies the configuration for connection reuse: connections made with different trust or client
 *                       certificates are never shared
 */
public record TlsSetup(SSLContext context, SSLSocketFactory factory, boolean verifyHostname, boolean sni, List<String> protocols, String key) {

    public TlsSetup {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(factory, "factory");
        Objects.requireNonNull(key, "key");
        protocols = protocols == null ? null : List.copyOf(protocols);
    }

    public static TlsSetup systemDefault() {
        try {
            SSLContext context = SSLContext.getDefault();
            return new TlsSetup(context, context.getSocketFactory(), true, true, null, "default");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("No TLS support in this Java runtime", e);
        }
    }
}
