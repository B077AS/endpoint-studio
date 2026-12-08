package io.github.b077as.endpointstudio.auth;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.model.Auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * OAuth 1.0a request signing (RFC 5849): HMAC-SHA1, HMAC-SHA256, HMAC-SHA512, PLAINTEXT, RSA-SHA1 and RSA-SHA256; the oauth_*
 * parameters go in the Authorization header, the query or a form body. Form bodies are part of the signature base string.
 */
public final class OAuth1 {

    private OAuth1() {}

    private static final SecureRandom RANDOM = new SecureRandom();

    /** @param rsaKey reads the PEM private key for RSA methods (the consumerSecret field holds its file path or PEM text) */
    public static void apply(PreparedRequest request, Auth auth, long epochSeconds, String nonce, Function<String, PrivateKey> rsaKey)
            throws IOException {
        String method = auth.get("signatureMethod", "HMAC-SHA1").toUpperCase(Locale.ROOT);
        Map<String, String> oauth = new LinkedHashMap<>();
        oauth.put("oauth_consumer_key", auth.get("consumerKey"));
        if (!auth.get("token").isBlank()) {
            oauth.put("oauth_token", auth.get("token"));
        }
        oauth.put("oauth_signature_method", method);
        oauth.put("oauth_timestamp", String.valueOf(epochSeconds));
        oauth.put("oauth_nonce", nonce != null ? nonce : newNonce());
        oauth.put("oauth_version", "1.0");
        if (!auth.get("callback").isBlank()) {
            oauth.put("oauth_callback", auth.get("callback"));
        }
        if (!auth.get("verifier").isBlank()) {
            oauth.put("oauth_verifier", auth.get("verifier"));
        }

        String signingKey = UrlEncoder.strict(auth.get("consumerSecret")) + "&" + UrlEncoder.strict(auth.get("tokenSecret"));
        String signature;
        if (method.equals("PLAINTEXT")) {
            signature = signingKey;
        } else {
            String base = baseString(request, oauth);
            signature = switch (method) {
                case "HMAC-SHA1" -> hmac("HmacSHA1", signingKey, base);
                case "HMAC-SHA256" -> hmac("HmacSHA256", signingKey, base);
                case "HMAC-SHA512" -> hmac("HmacSHA512", signingKey, base);
                case "RSA-SHA1" -> rsa("SHA1withRSA", rsaKey.apply(auth.get("consumerSecret")), base);
                case "RSA-SHA256" -> rsa("SHA256withRSA", rsaKey.apply(auth.get("consumerSecret")), base);
                default -> throw new AuthException("The OAuth 1 signature method " + method + " is not supported");
            };
        }
        oauth.put("oauth_signature", signature);

        switch (auth.get("addTo", "header")) {
            case "query" -> oauth.forEach((k, v) -> request.query.add(new PreparedRequest.QueryPair(UrlEncoder.strict(k), UrlEncoder.strict(v), true)));
            case "body" -> {
                byte[] body = request.bodyBytes();
                String existing = body == null ? "" : new String(body, StandardCharsets.UTF_8);
                StringBuilder sb = new StringBuilder(existing);
                oauth.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : "&").append(UrlEncoder.strict(k)).append('=').append(UrlEncoder.strict(v)));
                request.setBody(io.github.b077as.endpointstudio.http.wire.BodySource.ofBytes(sb.toString().getBytes(StandardCharsets.UTF_8)));
                request.setHeader("Content-Length", String.valueOf(sb.toString().getBytes(StandardCharsets.UTF_8).length));
                if (!request.hasHeader("Content-Type")) {
                    request.setHeader("Content-Type", "application/x-www-form-urlencoded");
                }
            }
            default -> {
                StringBuilder header = new StringBuilder("OAuth ");
                if (!auth.get("realm").isBlank()) {
                    header.append("realm=\"").append(auth.get("realm")).append("\", ");
                }
                boolean first = true;
                for (Map.Entry<String, String> e : oauth.entrySet()) {
                    if (!first) {
                        header.append(", ");
                    }
                    first = false;
                    header.append(UrlEncoder.strict(e.getKey())).append("=\"").append(UrlEncoder.strict(e.getValue())).append('"');
                }
                request.setHeader("Authorization", header.toString());
            }
        }
    }

    /** RFC 5849 §3.4.1: METHOD & encoded base URL & encoded normalized parameters (query + form body + oauth_*). */
    static String baseString(PreparedRequest request, Map<String, String> oauth) throws IOException {
        List<String[]> params = new ArrayList<>();
        for (PreparedRequest.QueryPair q : request.query) {
            params.add(new String[] {UrlEncoder.decode(q.key(), true), UrlEncoder.decode(q.value(), true)});
        }
        String type = request.header("Content-Type");
        if (type != null && type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
            byte[] body = request.bodyBytes();
            if (body != null && body.length > 0) {
                for (String pair : new String(body, StandardCharsets.UTF_8).split("&")) {
                    if (pair.isEmpty()) {
                        continue;
                    }
                    int eq = pair.indexOf('=');
                    params.add(new String[] {UrlEncoder.decode(eq < 0 ? pair : pair.substring(0, eq), true),
                            eq < 0 ? "" : UrlEncoder.decode(pair.substring(eq + 1), true)});
                }
            }
        }
        oauth.forEach((k, v) -> params.add(new String[] {k, v}));
        List<String[]> encoded = new ArrayList<>();
        for (String[] p : params) {
            encoded.add(new String[] {UrlEncoder.strict(p[0]), UrlEncoder.strict(p[1])});
        }
        encoded.sort((a, b) -> a[0].equals(b[0]) ? a[1].compareTo(b[1]) : a[0].compareTo(b[0]));
        StringBuilder normalized = new StringBuilder();
        for (String[] p : encoded) {
            if (!normalized.isEmpty()) {
                normalized.append('&');
            }
            normalized.append(p[0]).append('=').append(p[1]);
        }
        String host = request.url.asciiHost();
        boolean defaultPort = request.url.defaultPort();
        String baseUrl = request.url.scheme() + "://" + host + (defaultPort ? "" : ":" + request.url.effectivePort()) + request.path;
        return request.method.toUpperCase(Locale.ROOT) + "&" + UrlEncoder.strict(baseUrl) + "&" + UrlEncoder.strict(normalized.toString());
    }

    private static String hmac(String algorithm, String key, String data) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), algorithm));
            return Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new AuthException("Could not sign the request: " + e.getMessage(), e);
        }
    }

    private static String rsa(String algorithm, PrivateKey key, String data) {
        try {
            Signature s = Signature.getInstance(algorithm);
            s.initSign(key);
            s.update(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(s.sign());
        } catch (GeneralSecurityException e) {
            throw new AuthException("Could not sign the request with RSA: " + e.getMessage(), e);
        }
    }

    private static String newNonce() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return java.util.HexFormat.of().formatHex(b);
    }
}
