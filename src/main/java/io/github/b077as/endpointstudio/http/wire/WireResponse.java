package io.github.b077as.endpointstudio.http.wire;

import io.github.b077as.endpointstudio.http.body.BodyStore;

import java.security.cert.X509Certificate;
import java.util.List;

/**
 * A response as it arrived. The body is after transfer decoding (chunks joined) but before content decoding (still gzip if the server
 * sent gzip); {@code http.body.ContentDecoder} does the rest.
 *
 * @param version      as sent, e.g. {@code HTTP/1.1}
 * @param reason       the reason phrase exactly as sent, possibly empty
 * @param interim      1xx responses that came before this one (100 Continue, 103 Early Hints…)
 * @param trailers     headers sent after a chunked body
 * @param body         the raw body; owned by the caller, who must close it
 * @param bodyComplete false when the connection ended before the declared length or the last chunk
 * @param bodyNote     why the body is incomplete or was cut, or null
 * @param headBytes    bytes of the status line and headers
 * @param bodyWireBytes bytes of the body on the wire (chunk framing included)
 * @param requestHead  the exact bytes of the request line and headers that were written
 * @param requestBodyBytes bytes of request body written
 */
public record WireResponse(String version, int status, String reason, List<Header> headers, List<Interim> interim, List<Header> trailers,
                           BodyStore body, boolean bodyComplete, String bodyNote, long headBytes, long bodyWireBytes,
                           Timing timing, ConnectionInfo connection, byte[] requestHead, long requestBodyBytes) {

    /** A 1xx response. */
    public record Interim(int status, String reason, List<Header> headers) {}

    /**
     * @param remoteAddress the address actually connected to (the proxy's when there is one)
     * @param reused        the connection was taken from the pool
     * @param tls           null for plain http
     */
    public record ConnectionInfo(String remoteAddress, String localAddress, boolean reused, String proxy, TlsInfo tls) {}

    public record TlsInfo(String protocol, String cipherSuite, List<X509Certificate> peerCertificates) {}
}
