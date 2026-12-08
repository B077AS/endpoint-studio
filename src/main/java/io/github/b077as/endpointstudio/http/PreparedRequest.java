package io.github.b077as.endpointstudio.http;

import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.http.wire.BodySource;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.http.wire.WireRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A request on its way to the wire: everything resolved and encoded, still editable by the steps that come last (cookies, auth
 * signatures). {@code path} and the query pairs are already percent-encoded exactly as they will be sent.
 */
public final class PreparedRequest {

    /** One query pair as sent: encoded key and value; {@code hasValue} false for a bare {@code ?flag}. */
    public record QueryPair(String key, String value, boolean hasValue) {}

    public String method;
    public UrlParts url;
    public String path;
    public final List<QueryPair> query = new ArrayList<>();
    public final List<Header> headers = new ArrayList<>();
    public BodySource body;
    /** A short text shown instead of the body bytes (files, multipart), or null. */
    public String bodyPreview;
    private byte[] cachedBodyBytes;
    private boolean bodyBytesRead;

    public PreparedRequest(String method, UrlParts url, String path) {
        this.method = method;
        this.url = url;
        this.path = path;
    }

    /** The request-target: path plus query. */
    public String target() {
        if (query.isEmpty()) {
            return path + (url.query() != null && url.query().isEmpty() ? "?" : "");
        }
        StringBuilder sb = new StringBuilder(path).append('?');
        for (int i = 0; i < query.size(); i++) {
            QueryPair q = query.get(i);
            if (i > 0) {
                sb.append('&');
            }
            sb.append(q.key());
            if (q.hasValue()) {
                sb.append('=').append(q.value());
            }
        }
        return sb.toString();
    }

    /** The full URL as sent (for history, redirects and the UI). */
    public String fullUrl() {
        String host = url.hostHeader();
        return url.scheme() + "://" + host + target();
    }

    public String header(String name) {
        return Header.first(headers, name).orElse(null);
    }

    public boolean hasHeader(String name) {
        return Header.has(headers, name);
    }

    public void setHeader(String name, String value) {
        removeHeader(name);
        headers.add(new Header(name, value));
    }

    public void removeHeader(String name) {
        headers.removeIf(h -> h.is(name));
    }

    /** The body bytes when the body is small enough to sign or hash in memory (16 MB), else null. */
    public byte[] bodyBytes() throws IOException {
        if (!bodyBytesRead) {
            bodyBytesRead = true;
            cachedBodyBytes = body == null ? new byte[0] : body.bytesIfSmall(16 * 1024 * 1024);
        }
        return cachedBodyBytes;
    }

    public void setBody(BodySource newBody) {
        this.body = newBody;
        this.cachedBodyBytes = null;
        this.bodyBytesRead = false;
    }

    public WireRequest toWire() {
        return new WireRequest(method, url.secure(), url.asciiHost(), url.effectivePort(), target(), headers, body);
    }

    /** A copy for a retry (Digest, NTLM) or a redirect hop. */
    public PreparedRequest copy() {
        PreparedRequest c = new PreparedRequest(method, url, path);
        c.query.addAll(query);
        c.headers.addAll(headers);
        c.body = body;
        c.bodyPreview = bodyPreview;
        c.cachedBodyBytes = cachedBodyBytes;
        c.bodyBytesRead = bodyBytesRead;
        return c;
    }
}
