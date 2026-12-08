package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.checks.CheckEvaluator;
import io.github.b077as.endpointstudio.http.tls.CertificateInfo;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.http.wire.Timing;

import java.util.List;

/**
 * Everything the page shows about one send. Plain records, so Gson writes exactly this to the page (see {@code api.ts}).
 *
 * @param id        identifies the stored body for paging, previews and Save as ({@link ResponseStore})
 * @param error     set when no final response arrived (DNS, connect, TLS, timeout, cancelled…); the other response fields are then empty
 * @param timing    the last hop's phases
 * @param totalMs   the whole send, all hops and auth round trips included
 * @param hops      every exchange in order: redirects and authentication challenges, the final response last
 * @param sent      what went over the wire in the last exchange (secrets masked)
 * @param unresolved variable names that were used but are defined nowhere
 * @param warnings  things that worked but deserve a look (dropped HTTP/2 headers, a Content-Encoding that lied…)
 */
public record ExecutionResult(String id, Problem error, int status, String reason, String version, List<Header> headers,
                              List<Header> trailers, List<Interim> interim, Timing timing, double totalMs, Sizes sizes,
                              String remoteAddress, String proxy, Tls tls, BodyInfo body, List<Hop> hops, Sent sent,
                              List<CookieChange> cookies, List<CheckEvaluator.CheckResult> checks,
                              List<CheckEvaluator.CaptureResult> captures, List<String> unresolved, List<String> warnings,
                              long startedAt) {

    /** A failure before a response arrived. {@code phase} is one of WireException.Phase, or "prepare" / "auth". */
    public record Problem(String phase, String message, String hint) {}

    public record Interim(int status, String reason, List<Header> headers) {}

    /** @param headers response head bytes, @param bodyWire body bytes on the wire, @param bodyDecoded after content decoding */
    public record Sizes(long headers, long bodyWire, long bodyDecoded, long requestHeaders, long requestBody) {}

    public record Tls(String protocol, String cipher, List<CertificateInfo> certificates) {}

    /**
     * @param kind          text, binary or empty
     * @param mediaType     the Content-Type's essence, or null
     * @param charset       the charset used to read text
     * @param charsetSource where the charset came from
     * @param text          the text, up to the preview limit; null for binary
     * @param truncated     the text is only the start of a longer body
     * @param format        json, xml, html, javascript, css, yaml, csv, text (for syntax and pretty printing)
     * @param preview       image, svg, pdf, audio, video, html or null
     * @param complete      false when the connection ended early or the body was cut
     * @param note          why it is incomplete, or a decoding warning
     * @param encodings     content encodings that were undone
     * @param fileName      a suggested name for Save as
     */
    public record BodyInfo(String kind, String mediaType, String charset, String charsetSource, String text, boolean truncated,
                           long size, String format, String preview, boolean complete, String note, List<String> encodings,
                           String fileName) {}

    /** One exchange: a redirect, an authentication challenge, or the final response. */
    public record Hop(String method, String url, int status, String reason, List<Header> responseHeaders, Timing timing, String kind,
                      String note) {}

    /**
     * @param head  the request line and headers exactly as written (CONNECT included when a tunnel was opened)
     * @param body  the body as text when it is text and small, else a description
     */
    public record Sent(String method, String url, String head, String body, long bodyBytes, boolean bodyIsText) {}

    /** A cookie stored, deleted or refused because of this response. */
    public record CookieChange(String name, String value, String domain, String path, String action, String reason) {}
}
