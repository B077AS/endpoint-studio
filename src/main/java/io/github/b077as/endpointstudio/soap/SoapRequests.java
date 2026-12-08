package io.github.b077as.endpointstudio.soap;

import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.SoapSpec;
import io.github.b077as.endpointstudio.model.WsSecurity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a SOAP request into the HTTP request that carries it: POST, the envelope as the body (with a WS-Security header added when
 * configured), and the version's headers: SOAP 1.1 {@code Content-Type: text/xml} plus a quoted {@code SOAPAction}, SOAP 1.2
 * {@code Content-Type: application/soap+xml; action="…"}. Headers the user typed win.
 */
public final class SoapRequests {

    private SoapRequests() {}

    public static final String SOAP11 = "http://schemas.xmlsoap.org/soap/envelope/";
    public static final String SOAP12 = "http://www.w3.org/2003/05/soap-envelope";

    private static final Pattern ENVELOPE = Pattern.compile("<(?:([A-Za-z_][\\w.-]*):)?Envelope\\b[^>]*>", Pattern.DOTALL);
    private static final Pattern HEADER_OPEN = Pattern.compile("<(?:([A-Za-z_][\\w.-]*):)?Header\\b[^>]*?(/?)>", Pattern.DOTALL);
    private static final Pattern BODY_OPEN = Pattern.compile("<(?:([A-Za-z_][\\w.-]*):)?Body\\b", Pattern.DOTALL);

    public static RequestSpec toHttp(RequestSpec spec, Instant now) {
        SoapSpec soap = spec.soap();
        String envelope = spec.body().text();
        WsSecurity ws = spec.wsSecurity();
        if (ws != null && ws.enabled()) {
            envelope = addSecurity(envelope, ws, soap.is12(), now);
        }
        List<KeyValue> headers = new ArrayList<>(spec.headers());
        boolean hasType = headers.stream().anyMatch(h -> h.isEnabled() && h.key().equalsIgnoreCase("Content-Type"));
        String action = soap.action() == null ? "" : soap.action();
        if (soap.is12()) {
            if (!hasType) {
                headers.add(KeyValue.of("Content-Type", "application/soap+xml; charset=utf-8" + (action.isEmpty() ? "" : "; action=\"" + action + "\"")));
            }
        } else {
            if (!hasType) {
                headers.add(KeyValue.of("Content-Type", "text/xml; charset=utf-8"));
            }
            boolean hasAction = headers.stream().anyMatch(h -> h.isEnabled() && h.key().equalsIgnoreCase("SOAPAction"));
            if (!hasAction) {
                headers.add(KeyValue.of("SOAPAction", "\"" + action + "\""));
            }
        }
        Body body = new Body("xml", envelope, null, null, null, null, null, null);
        return spec.withMethod("POST").withHeaders(headers).withBody(body);
    }

    /** Inserts a wsse:Security element at the start of the envelope's Header, creating the Header when there is none. */
    static String addSecurity(String envelope, WsSecurity ws, boolean soap12, Instant now) {
        Matcher env = ENVELOPE.matcher(envelope);
        if (!env.find()) {
            throw new IllegalArgumentException("The body has no SOAP Envelope element, so WS-Security cannot be added");
        }
        String prefix = env.group(1);
        String security = WsSecurityHeader.build(ws, prefix, soap12, now);
        String p = prefix == null ? "" : prefix + ":";
        Matcher body = BODY_OPEN.matcher(envelope);
        int bodyAt = body.find(env.end()) ? body.start() : envelope.length();
        Matcher header = HEADER_OPEN.matcher(envelope);
        if (header.find(env.end()) && header.start() < bodyAt) {
            if (header.group(2).equals("/")) {
                return envelope.substring(0, header.start()) + "<" + p + "Header>" + security + "</" + p + "Header>"
                        + envelope.substring(header.end());
            }
            return envelope.substring(0, header.end()) + security + envelope.substring(header.end());
        }
        if (bodyAt < envelope.length()) {
            return envelope.substring(0, bodyAt) + "<" + p + "Header>" + security + "</" + p + "Header>" + envelope.substring(bodyAt);
        }
        return envelope.substring(0, env.end()) + "<" + p + "Header>" + security + "</" + p + "Header>" + envelope.substring(env.end());
    }
}
