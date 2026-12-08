package io.github.b077as.endpointstudio.http.url;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UrlTest {

    @Test
    void aFullUrlIsSplitWithoutDecoding() {
        UrlParts u = UrlParts.parse("https://user:p%40ss@API.Example.com:8443/v1/a%2Fb/c?x=1&y=%20#frag");
        assertEquals("https", u.scheme());
        assertEquals("user:p%40ss", u.userInfo());
        assertEquals("API.Example.com", u.host());
        assertEquals("api.example.com", u.asciiHost());
        assertEquals(8443, u.port());
        assertEquals("/v1/a%2Fb/c", u.path());
        assertEquals("x=1&y=%20", u.query());
        assertEquals("frag", u.fragment());
        assertEquals("api.example.com:8443", u.hostHeader());
    }

    @Test
    void aMissingSchemeMeansHttpAndAMissingPathMeansSlash() {
        UrlParts u = UrlParts.parse("localhost:3000");
        assertEquals("http", u.scheme());
        assertEquals("localhost", u.host());
        assertEquals(3000, u.port());
        assertEquals("/", u.path());
        assertNull(u.query());
        assertEquals("/", UrlParts.parse("example.com?").path());
        assertEquals("", UrlParts.parse("example.com?").query());
    }

    @Test
    void defaultPortsAreLeftOutOfTheHostHeader() {
        assertEquals("example.com", UrlParts.parse("https://example.com:443/").hostHeader());
        assertEquals("example.com", UrlParts.parse("http://example.com:80/").hostHeader());
        assertEquals("example.com:80", UrlParts.parse("https://example.com:80/").hostHeader());
        assertEquals("example.com", UrlParts.parse("http://example.com:/x").hostHeader());
    }

    @Test
    void ipv6AndInternationalNames() {
        UrlParts v6 = UrlParts.parse("http://[::1]:8080/x");
        assertEquals("::1", v6.asciiHost());
        assertEquals("[::1]:8080", v6.hostHeader());
        UrlParts zone = UrlParts.parse("http://[fe80::1%25eth0]/");
        assertEquals("fe80::1%eth0", zone.asciiHost());
        assertEquals("[fe80::1%25eth0]", zone.hostHeader());
        assertEquals("xn--bcher-kva.example", UrlParts.parse("https://bücher.example/").asciiHost());
    }

    @Test
    void badUrlsHaveMessagesForTheUser() {
        assertThrows(UrlParts.BadUrlException.class, () -> UrlParts.parse(""));
        assertTrue(assertThrows(UrlParts.BadUrlException.class, () -> UrlParts.parse("ftp://x/")).getMessage().contains("ftp"));
        assertTrue(assertThrows(UrlParts.BadUrlException.class, () -> UrlParts.parse("http://x:99999/")).getMessage().contains("99999"));
        assertThrows(UrlParts.BadUrlException.class, () -> UrlParts.parse("http://[::1/"));
        assertThrows(UrlParts.BadUrlException.class, () -> UrlParts.parse("http:///path"));
        assertThrows(UrlParts.BadUrlException.class, () -> UrlParts.parse("http://x:abc/"));
    }

    @Test
    void queryPairsKeepTheDifferenceBetweenNoValueAndEmptyValue() {
        assertEquals(List.of(new UrlParts.QueryParam("a", "", false), new UrlParts.QueryParam("b", "", true),
                        new UrlParts.QueryParam("c", "1=2", true), new UrlParts.QueryParam("c", "3", true)),
                UrlParts.parseQuery("a&b=&c=1=2&&c=3"));
    }

    @Test
    void onlyIllegalCharactersAreEncodedInPaths() {
        assertEquals("/a%20b/%C3%A9/c%7Cd/%22q%22", UrlEncoder.path("/a b/é/c|d/\"q\""));
        assertEquals("/a%2Fb/%25/50%25off", UrlEncoder.path("/a%2Fb/%25/50%off"), "existing escapes stay, a lone % is encoded");
        assertEquals("/users/:id;v=1/@me/x+y/[0]", UrlEncoder.path("/users/:id;v=1/@me/x+y/[0]"), "reserved characters stay");
        assertEquals("/a%3Fb%23c", UrlEncoder.path("/a?b#c"));
    }

    @Test
    void queryComponentsProtectTheirPairs() {
        assertEquals("a%26b%3Dc", UrlEncoder.queryKey("a&b=c"));
        assertEquals("x%26y=z%23", UrlEncoder.queryValue("x&y=z#"));
        assertEquals("a+b%20c", UrlEncoder.queryValue("a+b c"));
        assertEquals("ids[]", UrlEncoder.queryKey("ids[]"));
        assertEquals("http://x/?a=1", UrlEncoder.queryValue("http://x/?a=1"));
        assertEquals("%E2%9C%93", UrlEncoder.queryValue("✓"));
        assertEquals("a=1&b=%20&c", UrlEncoder.query("a=1&b= &c"));
    }

    @Test
    void formAndStrictEncodings() {
        assertEquals("a+b%26c%3D%E2%82%AC", UrlEncoder.form("a b&c=€", true));
        assertEquals("a%20b", UrlEncoder.form("a b", false));
        assertEquals("a-b_c.d~e%2F%20%2B", UrlEncoder.strict("a-b_c.d~e/ +"));
    }

    @Test
    void decodingLeavesInvalidEscapesAlone() {
        assertEquals("a b/é%zz", UrlEncoder.decode("a%20b%2F%C3%A9%zz", false));
        assertEquals("a b", UrlEncoder.decode("a+b", true));
        assertEquals("a+b", UrlEncoder.decode("a+b", false));
    }
}
