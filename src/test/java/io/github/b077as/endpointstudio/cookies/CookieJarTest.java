package io.github.b077as.endpointstudio.cookies;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CookieJarTest {

    private static final long NOW = Instant.parse("2026-12-08T12:00:00Z").toEpochMilli();

    private static SetCookieParser.Outcome parse(String header, boolean https, String host, String path) {
        return SetCookieParser.parse(header, https, host, path, NOW);
    }

    @Test
    void sessionCookieOfAnHttpServiceComesBackOnItsOtherEndpoints() {
        CookieJar jar = new CookieJar();
        jar.store(List.of("JSESSIONID=ABC123; Path=/hub; HttpOnly"), false, "localhost", "/hub/services/svc", NOW);
        assertEquals("JSESSIONID=ABC123", jar.header(false, "localhost", "/hub/services/svc", NOW));
        assertEquals("JSESSIONID=ABC123", jar.header(false, "localhost", "/hub/services/other", NOW));
        assertNull(jar.header(false, "localhost", "/elsewhere", NOW));
    }

    @Test
    void datesInTheFormatsSeenInTheWild() {
        long expected = Instant.parse("2037-10-21T07:28:00Z").toEpochMilli();
        assertEquals(expected, SetCookieParser.parseDate("Wed, 21 Oct 2037 07:28:00 GMT"));
        assertEquals(expected, SetCookieParser.parseDate("Wednesday, 21-Oct-37 07:28:00 GMT"));
        assertEquals(expected, SetCookieParser.parseDate("Wed Oct 21 07:28:00 2037"));
        assertEquals(Instant.parse("1999-01-02T03:04:05Z").toEpochMilli(), SetCookieParser.parseDate("2-Jan-99 3:4:5"));
        assertNull(SetCookieParser.parseDate("not a date"));
        assertNull(SetCookieParser.parseDate("31 Feb 2030 00:00:00"));
    }

    @Test
    void maxAgeWinsOverExpiresAndZeroDeletes() {
        Cookie c = parse("a=1; Expires=Wed, 21 Oct 2037 07:28:00 GMT; Max-Age=60", true, "x.com", "/").cookie();
        assertEquals(NOW + 60_000, c.expires());
        assertTrue(parse("a=1; Max-Age=0", true, "x.com", "/").cookie().expired(NOW));
        assertTrue(parse("a=1; Max-Age=-5", true, "x.com", "/").cookie().expired(NOW));
        assertNull(parse("a=1", true, "x.com", "/").cookie().expires(), "a session cookie");
    }

    @Test
    void domainRules() {
        Cookie hostOnly = parse("a=1", true, "api.example.com", "/").cookie();
        assertTrue(hostOnly.hostOnly());
        assertEquals("api.example.com", hostOnly.domain());
        Cookie parent = parse("a=1; Domain=.Example.COM", true, "api.example.com", "/").cookie();
        assertFalse(parent.hostOnly());
        assertEquals("example.com", parent.domain());
        assertNotNull(parse("a=1; Domain=other.com", true, "api.example.com", "/").rejected());
        assertNotNull(parse("a=1; Domain=com", true, "example.com", "/").rejected(), "a public suffix");
        assertNotNull(parse("a=1; Domain=co.uk", true, "shop.co.uk", "/").rejected(), "a two-label public suffix");
        assertTrue(parse("a=1; Domain=github.io", true, "github.io", "/").cookie().hostOnly(),
                "a suffix may be set for the host itself, as host-only");
    }

    @Test
    void secureAndPrefixRules() {
        assertNotNull(parse("a=1; Secure", false, "example.com", "/").rejected());
        assertNull(parse("a=1; Secure", true, "example.com", "/").rejected());
        CookieJar jar = new CookieJar();
        jar.store(List.of("a=1; Secure"), false, "localhost", "/", NOW);
        assertEquals(1, jar.all().size(), "localhost counts as a secure context");
        assertNotNull(parse("__Secure-a=1", true, "example.com", "/").rejected());
        assertNotNull(parse("__Host-a=1; Secure; Domain=example.com; Path=/", true, "example.com", "/").rejected());
        assertNotNull(parse("__Host-a=1; Secure; Path=/app", true, "example.com", "/").rejected());
        assertNull(parse("__Host-a=1; Secure; Path=/", true, "example.com", "/").rejected());
    }

    @Test
    void defaultPathAndPathMatching() {
        assertEquals("/a/b", SetCookieParser.defaultPath("/a/b/c?x=1"));
        assertEquals("/", SetCookieParser.defaultPath("/a"));
        assertEquals("/", SetCookieParser.defaultPath(""));
        assertTrue(CookieJar.pathMatches("/docs/web", "/docs"));
        assertTrue(CookieJar.pathMatches("/docs/", "/docs/"));
        assertFalse(CookieJar.pathMatches("/docsets", "/docs"));
        assertFalse(CookieJar.pathMatches("/", "/docs"));
    }

    @Test
    void sendingPicksMatchingCookiesLongestPathFirst() {
        CookieJar jar = new CookieJar();
        jar.store(List.of("root=1; Path=/", "deep=2; Path=/api/v1", "other=3; Path=/admin", "sec=4; Secure"), true, "example.com", "/", NOW);
        jar.store(List.of("parent=5; Domain=example.com"), true, "www.example.com", "/", NOW + 1);
        assertEquals("deep=2; root=1; sec=4; parent=5", jar.header(true, "example.com", "/api/v1/users", NOW));
        assertEquals("root=1; parent=5", jar.header(false, "example.com", "/", NOW), "no Secure cookie over http");
        assertEquals("parent=5", jar.header(true, "api.example.com", "/", NOW), "host-only cookies stay on their host");
        assertNull(jar.header(true, "example.org", "/", NOW));
    }

    @Test
    void replacingKeepsTheCreationTimeAndExpiryDeletes() {
        CookieJar jar = new CookieJar();
        AtomicInteger changes = new AtomicInteger();
        jar.onChange(list -> changes.incrementAndGet());
        jar.store(List.of("a=1"), true, "x.com", "/", NOW);
        jar.store(List.of("a=2"), true, "x.com", "/", NOW + 5000);
        assertEquals(1, jar.all().size());
        assertEquals("2", jar.all().getFirst().value());
        assertEquals(NOW, jar.all().getFirst().created());
        List<CookieJar.Stored> result = jar.store(List.of("a=gone; Max-Age=0"), true, "x.com", "/", NOW + 6000);
        assertTrue(result.getFirst().deleted());
        assertTrue(jar.all().isEmpty());
        assertEquals(3, changes.get());
    }

    @Test
    void expiredCookiesAreNotSent() {
        CookieJar jar = new CookieJar();
        jar.store(List.of("a=1; Max-Age=10"), true, "x.com", "/", NOW);
        assertEquals("a=1", jar.header(true, "x.com", "/", NOW + 9_000));
        assertNull(jar.header(true, "x.com", "/", NOW + 11_000));
        assertTrue(jar.all().isEmpty());
    }

    @Test
    void oddButValidCookies() {
        Cookie quoted = parse("q=\"a b\"; Path=/", true, "x.com", "/").cookie();
        assertEquals("\"a b\"", quoted.value(), "quotes are part of the value, as in browsers");
        Cookie nameless = parse("justavalue", true, "x.com", "/").cookie();
        assertEquals("", nameless.name());
        CookieJar jar = new CookieJar();
        jar.put(nameless);
        assertEquals("justavalue", jar.header(true, "x.com", "/", NOW));
        assertEquals("Lax", parse("a=1; SameSite=lax; HttpOnly", true, "x.com", "/").cookie().sameSite());
        assertNotNull(parse("=", true, "x.com", "/").rejected());
    }
}
