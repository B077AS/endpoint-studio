package io.github.b077as.endpointstudio.auth;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.http.wire.BodySource;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Auth;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthSchemesTest {

    private static PreparedRequest request(String method, String url) {
        UrlParts u = UrlParts.parse(url);
        PreparedRequest r = new PreparedRequest(method, u, u.path());
        for (UrlParts.QueryParam q : UrlParts.parseQuery(u.query())) {
            r.query.add(new PreparedRequest.QueryPair(q.key(), q.value(), q.hasEquals()));
        }
        return r;
    }

    // ------------------------------------------------------------------------------------------------ simple

    @Test
    void basicBearerAndApiKey() {
        PreparedRequest r = request("GET", "https://x.test/");
        SimpleAuth.basic(r, new Auth("basic", Map.of("username", "Aladdin", "password", "open sesame")));
        assertEquals("Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==", r.header("Authorization"));
        SimpleAuth.basic(r, new Auth("basic", Map.of("username", "jöhn", "password", "pä")));
        assertEquals("Basic asO2aG46cMOk", r.header("Authorization"), "RFC 7617: UTF-8");
        assertThrows(AuthException.class, () -> SimpleAuth.basic(r, new Auth("basic", Map.of("username", "a:b"))));

        SimpleAuth.bearer(r, new Auth("bearer", Map.of("token", " abc ")));
        assertEquals("Bearer abc", r.header("Authorization"));
        SimpleAuth.bearer(r, new Auth("bearer", Map.of("token", "abc", "prefix", "Token")));
        assertEquals("Token abc", r.header("Authorization"));
        assertThrows(AuthException.class, () -> SimpleAuth.bearer(r, new Auth("bearer", Map.of())));

        SimpleAuth.apiKey(r, new Auth("apikey", Map.of("key", "X-Api-Key", "value", "k1")));
        assertEquals("k1", r.header("x-api-key"));
        SimpleAuth.apiKey(r, new Auth("apikey", Map.of("key", "api key", "value", "a&b", "in", "query")));
        assertEquals("/?api%20key=a%26b", r.target());
        SimpleAuth.apiKey(r, new Auth("apikey", Map.of("key", "session", "value", "s1", "in", "cookie")));
        SimpleAuth.apiKey(r, new Auth("apikey", Map.of("key", "other", "value", "s2", "in", "cookie")));
        assertEquals("session=s1; other=s2", r.header("Cookie"));
    }

    // ------------------------------------------------------------------------------------------------ digest (RFC 7616 §3.9.1)

    private static final Map<String, String> RFC7616_CHALLENGE = Map.of(
            "realm", "http-auth@example.org", "qop", "auth, auth-int",
            "nonce", "7ypf/xlj9XXwfDPEoM4URrv/xwf94BcCAzFZH4GiTo0v",
            "opaque", "FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS");

    @Test
    void digestMd5MatchesRfc7616() throws IOException {
        PreparedRequest r = request("GET", "http://www.example.org/dir/index.html");
        Auth auth = new Auth("digest", Map.of("username", "Mufasa", "password", "Circle of Life", "algorithm", "MD5"));
        DigestAuth.apply(r, auth, RFC7616_CHALLENGE, 1, "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ");
        String h = r.header("Authorization");
        assertTrue(h.contains("response=\"8ca523f5e9506fed4657c9700eebdbec\""), h);
        assertTrue(h.contains("qop=auth, nc=00000001"), h);
        assertTrue(h.contains("opaque=\"FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS\""), h);
    }

    @Test
    void digestSha256MatchesRfc7616() throws IOException {
        PreparedRequest r = request("GET", "http://www.example.org/dir/index.html");
        Auth auth = new Auth("digest", Map.of("username", "Mufasa", "password", "Circle of Life", "algorithm", "SHA-256"));
        DigestAuth.apply(r, auth, RFC7616_CHALLENGE, 1, "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ");
        assertTrue(r.header("Authorization").contains("response=\"753927fa0e85d155564e2e272a28d1802ca10daf4496794697cf8db5856cb6c1\""),
                r.header("Authorization"));
    }

    @Test
    void digestChallengeParsingAmongSeveralSchemes() {
        Map<String, String> c = DigestAuth.challenge(List.of("Basic realm=\"x\"",
                "Digest realm=\"a, b\", nonce=\"n\\\"q\", qop=\"auth\", algorithm=SHA-256, stale=FALSE"));
        assertEquals("a, b", c.get("realm"));
        assertEquals("n\"q", c.get("nonce"));
        assertEquals("SHA-256", c.get("algorithm"));
        assertNull(DigestAuth.challenge(List.of("Bearer realm=\"x\"")));
        Map<String, String> combined = DigestAuth.challenge(List.of("Digest realm=\"r\", nonce=\"n\", Basic realm=\"b\""));
        assertEquals("r", combined.get("realm"));
        assertEquals(2, combined.size());
    }

    @Test
    void digestWithoutQopUsesTheLegacyFormula() throws IOException {
        PreparedRequest r = request("GET", "http://x.test/a");
        DigestAuth.apply(r, new Auth("digest", Map.of("username", "u", "password", "p")), Map.of("realm", "r", "nonce", "n"), 1, "c");
        assertTrue(!r.header("Authorization").contains("qop="));
    }

    // ------------------------------------------------------------------------------------------------ AWS SigV4 (aws-sig-v4-test-suite)

    @Test
    void awsGetVanilla() throws IOException {
        PreparedRequest r = request("GET", "https://example.amazonaws.com/");
        r.headers.add(new Header("Host", "example.amazonaws.com"));
        Auth auth = new Auth("awsv4", Map.of("accessKey", "AKIDEXAMPLE", "secretKey", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",
                "region", "us-east-1", "service", "service"));
        AwsSigV4.apply(r, auth, Instant.parse("2015-08-30T12:36:00Z"));
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, "
                + "Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31", r.header("Authorization"));
        assertEquals("20150830T123600Z", r.header("X-Amz-Date"));
    }

    @Test
    void awsGetVanillaQueryOrder() throws IOException {
        PreparedRequest r = request("GET", "https://example.amazonaws.com/?Param2=value2&Param1=value1");
        r.headers.add(new Header("Host", "example.amazonaws.com"));
        Auth auth = new Auth("awsv4", Map.of("accessKey", "AKIDEXAMPLE", "secretKey", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY",
                "region", "us-east-1", "service", "service"));
        AwsSigV4.apply(r, auth, Instant.parse("2015-08-30T12:36:00Z"));
        assertTrue(r.header("Authorization").endsWith("Signature=b97d918cfa904a5beff61c982a1b6f458b799221646efd99d3219ec94cdf2500"),
                r.header("Authorization"));
    }

    @Test
    void awsCanonicalPathsAndS3() throws IOException {
        assertEquals("/a%2520b/c", AwsSigV4.canonicalUri("/a%20b/c", false), "other services: double encoded");
        assertEquals("/a%20b/c", AwsSigV4.canonicalUri("/a%20b/c", true), "S3: single");
        PreparedRequest r = request("PUT", "https://bucket.s3.amazonaws.com/key.txt");
        r.setBody(BodySource.ofBytes("hello".getBytes(StandardCharsets.UTF_8)));
        AwsSigV4.apply(r, new Auth("awsv4", Map.of("accessKey", "A", "secretKey", "S", "service", "s3", "sessionToken", "T")),
                Instant.parse("2026-01-01T00:00:00Z"));
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", r.header("X-Amz-Content-Sha256"));
        assertEquals("T", r.header("X-Amz-Security-Token"));
        assertTrue(r.header("Authorization").contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date;x-amz-security-token"));
        assertThrows(AuthException.class, () -> AwsSigV4.apply(request("GET", "https://x/"), new Auth("awsv4", Map.of("accessKey", "A")),
                Instant.now()));
    }

    // ------------------------------------------------------------------------------------------------ OAuth 1 (OAuth Core 1.0 appendix A)

    @Test
    void oauth1HmacSha1MatchesTheSpecExample() throws IOException {
        PreparedRequest r = request("GET", "http://photos.example.net/photos?file=vacation.jpg&size=original");
        Auth auth = new Auth("oauth1", Map.of("consumerKey", "dpf43f3p2l4k3l03", "consumerSecret", "kd94hf93k423kf44",
                "token", "nnch734d00sl2jdk", "tokenSecret", "pfkkdhi9sl3r4s00", "signatureMethod", "HMAC-SHA1"));
        OAuth1.apply(r, auth, 1191242096L, "kllo9940pd9333jh", key -> null);
        String h = r.header("Authorization");
        assertTrue(h.startsWith("OAuth oauth_consumer_key=\"dpf43f3p2l4k3l03\""), h);
        assertTrue(h.contains("oauth_signature=\"tR3%2BTy81lMeYAr%2FFid0kMTYa%2FWM%3D\""), h);
    }

    @Test
    void oauth1PlaintextAndQueryPlacement() throws IOException {
        PreparedRequest r = request("POST", "https://api.test/t");
        OAuth1.apply(r, new Auth("oauth1", Map.of("consumerKey", "ck", "consumerSecret", "c s", "signatureMethod", "PLAINTEXT",
                "addTo", "query")), 1, "n", key -> null);
        assertTrue(r.target().contains("oauth_signature=c%2520s%26"), r.target());
    }
}
