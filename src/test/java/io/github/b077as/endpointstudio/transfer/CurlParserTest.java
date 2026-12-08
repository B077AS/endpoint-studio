package io.github.b077as.endpointstudio.transfer;

import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CurlParserTest {

    private static String header(RequestSpec r, String name) {
        return r.headers().stream().filter(h -> h.key().equalsIgnoreCase(name)).map(KeyValue::value).findFirst().orElse(null);
    }

    @Test
    void chromeCopyAsCurlBash() {
        String cmd = """
                curl 'https://api.example.com/v1/users?limit=2&q=a%20b' \\
                  -H 'accept: application/json' \\
                  -H 'authorization: Bearer abc.def' \\
                  -H 'user-agent: Mozilla/5.0' \\
                  --compressed""";
        CurlParser.Result r = CurlParser.parse(cmd);
        assertEquals("GET", r.request().method());
        assertEquals("https://api.example.com/v1/users", r.request().url());
        assertEquals(List.of(KeyValue.of("limit", "2"), KeyValue.of("q", "a%20b")), r.request().params());
        assertEquals("Bearer abc.def", header(r.request(), "authorization"));
        assertEquals("GET users", r.name());
        assertTrue(r.warnings().isEmpty(), r.warnings().toString());
    }

    @Test
    void jsonPostWithDoubleQuotes() {
        CurlParser.Result r = CurlParser.parse("curl -X POST https://x.test/y -H \"Content-Type: application/json\" -d \"{\\\"a\\\":1,\\\"b\\\":\\\"$HOME\\\"}\"");
        assertEquals("POST", r.request().method());
        assertEquals("json", r.request().body().mode());
        assertEquals("{\"a\":1,\"b\":\"$HOME\"}", r.request().body().text());
    }

    @Test
    void urlEncodedFormsBecomeFields() {
        RequestSpec r = CurlParser.parse("curl https://x.test/login -d 'user=ana' -d 'pass=two%20words' --data-urlencode 'note=a&b'").request();
        assertEquals("POST", r.method(), "data implies POST");
        assertEquals("form", r.body().mode());
        assertEquals(List.of(KeyValue.of("user", "ana"), KeyValue.of("pass", "two words"), KeyValue.of("note", "a&b")), r.body().form());
    }

    @Test
    void multipartFilesAndFields() {
        RequestSpec r = CurlParser.parse("curl -F 'avatar=@/tmp/a b.png;type=image/png' -F 'name=Ana' -F 'meta={\"x\":1};type=application/json' https://x.test/up").request();
        assertEquals("multipart", r.body().mode());
        assertEquals(3, r.body().multipart().size());
        assertTrue(r.body().multipart().get(0).isFile());
        assertEquals("/tmp/a b.png", r.body().multipart().get(0).files().getFirst().path());
        assertEquals("image/png", r.body().multipart().get(0).contentType());
        assertEquals("Ana", r.body().multipart().get(1).value());
        assertEquals("application/json", r.body().multipart().get(2).contentType());
    }

    @Test
    void authCookiesAndFlags() {
        RequestSpec r = CurlParser.parse("curl -sSLk -u 'ana:p:w' -b 'a=1; b=2' --max-redirs 3 -m 2.5 --http2 https://x.test/").request();
        assertEquals("basic", r.auth().type());
        assertEquals("ana", r.auth().get("username"));
        assertEquals("p:w", r.auth().get("password"));
        assertEquals("a=1; b=2", header(r, "Cookie"));
        assertEquals(false, r.settings().verifyTls());
        assertEquals(true, r.settings().followRedirects());
        assertEquals(3, r.settings().maxRedirects());
        assertEquals(2500, r.settings().timeoutMs());
        assertEquals("2", r.settings().httpVersion());
        RequestSpec digest = CurlParser.parse("curl --digest -u u:p https://x.test/").request();
        assertEquals("digest", digest.auth().type());
    }

    @Test
    void getWithDataMovesItToTheQuery() {
        RequestSpec r = CurlParser.parse("curl -G https://x.test/search -d q=rust -d page=2").request();
        assertEquals("GET", r.method());
        assertEquals(List.of(KeyValue.of("q", "rust"), KeyValue.of("page", "2")), r.params());
        assertEquals("none", r.body().mode());
    }

    @Test
    void windowsCmdCopy() {
        String cmd = "curl \"https://api.example.com/v1/items\" ^\n  -H \"accept: */*\" ^\n  -H \"content-type: application/json\" ^\n"
                + "  --data-raw \"^{^\\^\"name^\\^\":^\\^\"Ana^\\^\"^}\"";
        RequestSpec r = CurlParser.parse(cmd).request();
        assertEquals("https://api.example.com/v1/items", r.url());
        assertEquals("*/*", header(r, "accept"));
        assertEquals("POST", r.method());
    }

    @Test
    void ansiCQuotingAndCombinedOptions() {
        RequestSpec r = CurlParser.parse("curl -XPUT 'https://x.test/a' -H'X-A: 1' --data-raw $'{\"t\":\"line\\nbreak\"}' -H 'Content-Type: application/json'").request();
        assertEquals("PUT", r.method());
        assertEquals("1", header(r, "X-A"));
        assertEquals("{\"t\":\"line\nbreak\"}", r.body().text());
    }

    @Test
    void headAndEmptyHeaders() {
        RequestSpec r = CurlParser.parse("curl -I https://x.test -H 'X-Empty;' --url https://other.test/path").request();
        assertEquals("HEAD", r.method());
        assertEquals("", header(r, "X-Empty"));
        assertEquals("https://other.test/path", r.url(), "--url wins over a later bare word");
    }

    @Test
    void notCurlIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> CurlParser.parse("wget https://x"));
        assertThrows(IllegalArgumentException.class, () -> CurlParser.parse("curl -H 'a: b'"));
        assertTrue(CurlParser.looksLikeCurl("  curl https://x"));
        assertFalse(CurlParser.looksLikeCurl("curling"));
    }

    @Test
    void ignoredOptionsAreReported() {
        CurlParser.Result r = CurlParser.parse("curl -x http://proxy:8080 --cacert ca.pem https://x.test");
        assertEquals(2, r.warnings().size());
    }
}
