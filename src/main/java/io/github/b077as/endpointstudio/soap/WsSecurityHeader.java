package io.github.b077as.endpointstudio.soap;

import io.github.b077as.endpointstudio.model.WsSecurity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;

/**
 * Builds a WS-Security header (OASIS WSS 1.0/1.1): UsernameToken with PasswordText or PasswordDigest (Nonce + Created), and a Timestamp.
 * The digest is {@code Base64(SHA-1(nonce bytes + created + password))}, where the nonce is the raw bytes, not their Base64 text (a
 * common mistake in hand-written clients).
 */
public final class WsSecurityHeader {

    private WsSecurityHeader() {}

    public static final String WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    public static final String WSU = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd";
    private static final String PROFILE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * The {@code wsse:Security} element as XML text.
     *
     * @param soapPrefix the prefix bound to the envelope namespace in the document (for mustUnderstand)
     * @param soap12     mustUnderstand is "true" in SOAP 1.2 and "1" in 1.1
     */
    public static String build(WsSecurity ws, String soapPrefix, boolean soap12, Instant now) {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        return build(ws, soapPrefix, soap12, now, nonce);
    }

    static String build(WsSecurity ws, String soapPrefix, boolean soap12, Instant now, byte[] nonce) {
        boolean mustUnderstand = ws.mustUnderstand() == null || ws.mustUnderstand();
        StringBuilder sb = new StringBuilder();
        sb.append("<wsse:Security xmlns:wsse=\"").append(WSSE).append("\" xmlns:wsu=\"").append(WSU).append('"');
        if (mustUnderstand && soapPrefix != null) {
            sb.append(' ').append(soapPrefix).append(":mustUnderstand=\"").append(soap12 ? "true" : "1").append('"');
        }
        sb.append('>');
        int ttl = ws.timestampTtl() == null ? 0 : ws.timestampTtl();
        if (ttl > 0) {
            sb.append("<wsu:Timestamp wsu:Id=\"TS-1\"><wsu:Created>").append(TIME.format(now)).append("</wsu:Created><wsu:Expires>")
                    .append(TIME.format(now.plusSeconds(ttl))).append("</wsu:Expires></wsu:Timestamp>");
        }
        if ("usernameToken".equals(ws.type())) {
            boolean digest = ws.digest() != null && ws.digest();
            boolean withNonce = digest || ws.nonce() == null || ws.nonce();
            boolean withCreated = digest || ws.created() == null || ws.created();
            String created = TIME.format(now);
            String password = ws.password() == null ? "" : ws.password();
            sb.append("<wsse:UsernameToken wsu:Id=\"UsernameToken-1\"><wsse:Username>").append(escape(ws.username() == null ? "" : ws.username()))
                    .append("</wsse:Username>");
            if (digest) {
                sb.append("<wsse:Password Type=\"").append(PROFILE).append("#PasswordDigest\">").append(digest(nonce, created, password))
                        .append("</wsse:Password>");
            } else {
                sb.append("<wsse:Password Type=\"").append(PROFILE).append("#PasswordText\">").append(escape(password)).append("</wsse:Password>");
            }
            if (withNonce) {
                sb.append("<wsse:Nonce EncodingType=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary\">")
                        .append(Base64.getEncoder().encodeToString(nonce)).append("</wsse:Nonce>");
            }
            if (withCreated) {
                sb.append("<wsu:Created>").append(created).append("</wsu:Created>");
            }
            sb.append("</wsse:UsernameToken>");
        }
        sb.append("</wsse:Security>");
        return sb.toString();
    }

    static String digest(byte[] nonce, String created, String password) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(nonce);
            sha1.update(created.getBytes(StandardCharsets.UTF_8));
            sha1.update(password.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sha1.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
