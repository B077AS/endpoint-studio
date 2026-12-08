package io.github.b077as.endpointstudio.auth;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * AWS Signature Version 4 in the Authorization header. Signs host, content-type, content-md5 and every x-amz-* header; S3 gets
 * x-amz-content-sha256 and single-encoded paths, other services double-encoded paths, as AWS documents.
 */
public final class AwsSigV4 {

    private AwsSigV4() {}

    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final String UNSIGNED = "UNSIGNED-PAYLOAD";

    public static void apply(PreparedRequest request, Auth auth, Instant now) throws IOException {
        String accessKey = auth.get("accessKey").strip();
        String secretKey = auth.get("secretKey").strip();
        String region = auth.get("region", "us-east-1").strip();
        String service = auth.get("service").strip();
        if (accessKey.isEmpty() || secretKey.isEmpty()) {
            throw new AuthException("AWS Signature needs an access key and a secret key");
        }
        if (service.isEmpty()) {
            throw new AuthException("AWS Signature needs the service name (for example execute-api, s3, sqs)");
        }
        boolean s3 = service.equals("s3");
        String amzDate = AMZ_DATE.format(now);
        String date = amzDate.substring(0, 8);

        String payloadHash;
        if ("true".equalsIgnoreCase(auth.get("unsignedPayload"))) {
            payloadHash = UNSIGNED;
        } else {
            byte[] body = request.bodyBytes();
            if (body == null) {
                throw new AuthException("The body is too large to sign; turn on \"unsigned payload\" (supported by S3)");
            }
            payloadHash = hex(sha256(body));
        }
        request.removeHeader("X-Amz-Date");
        request.removeHeader("Authorization");
        request.headers.add(new Header("X-Amz-Date", amzDate));
        String session = auth.get("sessionToken").strip();
        if (!session.isEmpty()) {
            request.setHeader("X-Amz-Security-Token", session);
        }
        if (s3 || payloadHash.equals(UNSIGNED)) {
            request.setHeader("X-Amz-Content-Sha256", payloadHash);
        }
        if (!request.hasHeader("Host")) {
            request.headers.addFirst(new Header("Host", request.url.hostHeader()));
        }

        // canonical headers: name lower case, value trimmed with inner runs of spaces collapsed, several values joined by commas
        Map<String, String> signed = new TreeMap<>();
        for (Header h : request.headers) {
            String name = h.name().toLowerCase(Locale.ROOT);
            if (name.equals("host") || name.equals("content-type") || name.equals("content-md5") || name.startsWith("x-amz-")) {
                String value = h.value().strip().replaceAll("\\s+", " ");
                signed.merge(name, value, (a, b) -> a + "," + b);
            }
        }
        StringBuilder canonicalHeaders = new StringBuilder();
        signed.forEach((k, v) -> canonicalHeaders.append(k).append(':').append(v).append('\n'));
        String signedHeaders = String.join(";", signed.keySet());

        String canonicalRequest = request.method + "\n"
                + canonicalUri(request.path, s3) + "\n"
                + canonicalQuery(request.query) + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadHash;
        String scope = date + "/" + region + "/" + service + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n" + hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        byte[] key = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), date);
        key = hmac(key, region);
        key = hmac(key, service);
        key = hmac(key, "aws4_request");
        String signature = hex(hmac(key, stringToSign));
        request.setHeader("Authorization", "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + scope + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature);
    }

    static String canonicalUri(String path, boolean s3) {
        if (path.isEmpty()) {
            return "/";
        }
        List<String> segments = new ArrayList<>();
        for (String segment : path.split("/", -1)) {
            String normalized = UrlEncoder.strict(UrlEncoder.decode(segment, false));
            segments.add(s3 ? normalized : UrlEncoder.strict(normalized));
        }
        return String.join("/", segments);
    }

    static String canonicalQuery(List<PreparedRequest.QueryPair> query) {
        List<String[]> pairs = new ArrayList<>();
        for (PreparedRequest.QueryPair q : query) {
            pairs.add(new String[] {UrlEncoder.strict(UrlEncoder.decode(q.key(), true)), UrlEncoder.strict(UrlEncoder.decode(q.value(), true))});
        }
        pairs.sort((a, b) -> a[0].equals(b[0]) ? a[1].compareTo(b[1]) : a[0].compareTo(b[0]));
        StringBuilder sb = new StringBuilder();
        for (String[] p : pairs) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(p[0]).append('=').append(p[1]);
        }
        return sb.toString();
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }
}
