package io.github.b077as.endpointstudio.auth;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.model.Auth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * HTTP Digest authentication (RFC 7616, compatible with RFC 2617 servers): MD5, MD5-sess, SHA-256, SHA-256-sess, SHA-512-256 and
 * their -sess variants; qop auth and auth-int; userhash. The request is sent once without credentials, the 401's challenge is read,
 * and the request is sent again with the answer.
 */
public final class DigestAuth {

    private DigestAuth() {}

    private static final SecureRandom RANDOM = new SecureRandom();

    /** Parses the Digest challenge among a 401's WWW-Authenticate values (several schemes may be offered), or null if none. */
    public static Map<String, String> challenge(List<String> wwwAuthenticate) {
        for (String value : wwwAuthenticate) {
            int at = indexOfScheme(value, "digest");
            if (at >= 0) {
                return parseParams(value.substring(at + "digest".length()));
            }
        }
        return null;
    }

    private static int indexOfScheme(String header, String scheme) {
        String lower = header.toLowerCase(Locale.ROOT);
        int i = lower.indexOf(scheme);
        while (i >= 0) {
            boolean start = i == 0 || lower.charAt(i - 1) == ' ' || lower.charAt(i - 1) == ',';
            boolean end = i + scheme.length() == lower.length() || lower.charAt(i + scheme.length()) == ' ';
            if (start && end) {
                return i;
            }
            i = lower.indexOf(scheme, i + 1);
        }
        return -1;
    }

    /** name=value and name="quoted, value" pairs, names lower-cased; stops at the next auth scheme. */
    static Map<String, String> parseParams(String text) {
        Map<String, String> params = new LinkedHashMap<>();
        int i = 0;
        int n = text.length();
        while (i < n) {
            while (i < n && (text.charAt(i) == ' ' || text.charAt(i) == ',')) {
                i++;
            }
            int nameStart = i;
            while (i < n && text.charAt(i) != '=' && text.charAt(i) != ',' && text.charAt(i) != ' ') {
                i++;
            }
            String name = text.substring(nameStart, i).toLowerCase(Locale.ROOT);
            while (i < n && text.charAt(i) == ' ') {
                i++;
            }
            if (i >= n || text.charAt(i) != '=') {
                if (!name.isEmpty() && !params.isEmpty()) {
                    break; // a new scheme name: "Digest ..., Basic realm=..."
                }
                continue;
            }
            i++;
            while (i < n && text.charAt(i) == ' ') {
                i++;
            }
            StringBuilder value = new StringBuilder();
            if (i < n && text.charAt(i) == '"') {
                i++;
                while (i < n && text.charAt(i) != '"') {
                    if (text.charAt(i) == '\\' && i + 1 < n) {
                        i++;
                    }
                    value.append(text.charAt(i++));
                }
                i++;
            } else {
                while (i < n && text.charAt(i) != ',') {
                    value.append(text.charAt(i++));
                }
            }
            params.put(name, value.toString().strip());
        }
        return params;
    }

    /** Adds the Authorization header answering the challenge. {@code nonceCount} starts at 1 for a fresh nonce. */
    public static void apply(PreparedRequest request, Auth auth, Map<String, String> challenge, int nonceCount) throws IOException {
        apply(request, auth, challenge, nonceCount, newCnonce());
    }

    static void apply(PreparedRequest request, Auth auth, Map<String, String> challenge, int nonceCount, String cnonce) throws IOException {
        String realm = challenge.getOrDefault("realm", "");
        String nonce = challenge.get("nonce");
        if (nonce == null) {
            throw new AuthException("The server's Digest challenge has no nonce");
        }
        String algorithm = auth.get("algorithm", challenge.getOrDefault("algorithm", "MD5"));
        String algorithmUpper = algorithm.toUpperCase(Locale.ROOT);
        boolean sess = algorithmUpper.endsWith("-SESS");
        String hashName = switch (sess ? algorithmUpper.substring(0, algorithmUpper.length() - 5) : algorithmUpper) {
            case "MD5" -> "MD5";
            case "SHA-256" -> "SHA-256";
            case "SHA-512-256" -> "SHA-512/256";
            default -> throw new AuthException("The Digest algorithm " + algorithm + " is not supported");
        };
        String qopOffered = challenge.get("qop");
        String qop = null;
        if (qopOffered != null) {
            List<String> offered = java.util.Arrays.stream(qopOffered.split(",")).map(String::strip).map(s -> s.toLowerCase(Locale.ROOT)).toList();
            byte[] body = request.bodyBytes();
            if (offered.contains("auth")) {
                qop = "auth";
            } else if (offered.contains("auth-int") && body != null) {
                qop = "auth-int";
            } else {
                throw new AuthException("The server only offers Digest qop \"" + qopOffered + "\", which needs the whole body in memory");
            }
        }
        String user = auth.get("username");
        String password = auth.get("password");
        boolean userhash = "true".equalsIgnoreCase(challenge.get("userhash"));
        String uri = request.target();
        String nc = String.format("%08x", nonceCount);

        String ha1 = hash(hashName, user + ":" + realm + ":" + password);
        if (sess) {
            ha1 = hash(hashName, ha1 + ":" + nonce + ":" + cnonce);
        }
        String ha2 = "auth-int".equals(qop)
                ? hash(hashName, request.method + ":" + uri + ":" + hash(hashName, request.bodyBytes()))
                : hash(hashName, request.method + ":" + uri);
        String response = qop == null
                ? hash(hashName, ha1 + ":" + nonce + ":" + ha2)
                : hash(hashName, ha1 + ":" + nonce + ":" + nc + ":" + cnonce + ":" + qop + ":" + ha2);

        StringBuilder header = new StringBuilder("Digest ");
        header.append("username=\"").append(escape(userhash ? hash(hashName, user + ":" + realm) : user)).append('"');
        header.append(", realm=\"").append(escape(realm)).append('"');
        header.append(", nonce=\"").append(escape(nonce)).append('"');
        header.append(", uri=\"").append(escape(uri)).append('"');
        header.append(", algorithm=").append(algorithm);
        if (qop != null) {
            header.append(", qop=").append(qop).append(", nc=").append(nc).append(", cnonce=\"").append(cnonce).append('"');
        }
        header.append(", response=\"").append(response).append('"');
        if (challenge.containsKey("opaque")) {
            header.append(", opaque=\"").append(escape(challenge.get("opaque"))).append('"');
        }
        if (userhash) {
            header.append(", userhash=true");
        }
        request.setHeader("Authorization", header.toString());
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String newCnonce() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String hash(String algorithm, String text) {
        return hash(algorithm, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(String algorithm, byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new AuthException("This Java runtime has no " + algorithm, e);
        }
    }
}
