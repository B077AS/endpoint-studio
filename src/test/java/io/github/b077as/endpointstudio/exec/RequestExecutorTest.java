package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.auth.OAuth2;
import io.github.b077as.endpointstudio.cookies.CookieJar;
import io.github.b077as.endpointstudio.http.h2.Http2Client;
import io.github.b077as.endpointstudio.http.tls.TlsFactory;
import io.github.b077as.endpointstudio.http.wire.CancelToken;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.http.wire.ProxyConfig;
import io.github.b077as.endpointstudio.http.wire.WireClient;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.Capture;
import io.github.b077as.endpointstudio.model.Check;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSettings;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.SoapSpec;
import io.github.b077as.endpointstudio.model.WsSecurity;
import io.github.b077as.endpointstudio.testing.RawServer;
import io.github.b077as.endpointstudio.vars.VariableResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestExecutorTest {

    private final RequestExecutor executor = new RequestExecutor(new WireClient(), new Http2Client(), new TlsFactory(), new OAuth2(null),
            new ResponseStore(10));
    private final List<RawServer> servers = new ArrayList<>();

    @AfterEach
    void tearDown() throws IOException {
        executor.close();
        for (RawServer s : servers) {
            s.close();
        }
    }

    private RawServer server(RawServer.Handler h) throws IOException {
        RawServer s = new RawServer(h);
        servers.add(s);
        return s;
    }

    private RawServer ok(String body, String... headers) throws IOException {
        RawServer s = RawServer.simple(200, body, headers);
        servers.add(s);
        return s;
    }

    private ExecutionResult run(RequestSpec spec) {
        return run(spec, List.of(), List.of(), null);
    }

    private ExecutionResult run(RequestSpec spec, List<ContainerSpec> parents, List<VariableResolver.Scope> scopes, CookieJar jar) {
        return executor.execute(new RequestExecutor.Input(spec, parents, scopes, jar, Defaults.standard(), null, null), new CancelToken());
    }

    private static RequestSpec get(String url) {
        return RequestSpec.http("GET", url);
    }

    @Test
    void automaticHeadersInOrderAndTheyCanBeTurnedOff() throws Exception {
        RawServer s = ok("hi");
        ExecutionResult r = run(get(s.url() + "/x").withHeaders(List.of(KeyValue.of("X-First", "1"))));
        assertNull(r.error());
        assertEquals(List.of("Host", "X-First", "User-Agent", "Accept", "Accept-Encoding", "Connection"), s.take().headerNames());
        RequestSpec noUa = get(s.url()).withSettings(new RequestSettings(null, null, null, null, null, null, null, null, null, "User-Agent, Accept"));
        run(noUa);
        assertEquals(List.of("Host", "Accept-Encoding", "Connection"), s.take().headerNames());
    }

    @Test
    void postWithoutABodySendsContentLengthZeroAndBodiesGetTheirType() throws Exception {
        RawServer s = ok("");
        run(RequestSpec.http("POST", s.url()));
        assertEquals("0", s.take().header("Content-Length"));
        run(RequestSpec.http("PUT", s.url()).withBody(Body.raw("json", "{\"a\":\"é\"}")));
        RawServer.Request put = s.take();
        assertEquals("application/json", put.header("Content-Type"));
        assertEquals("10", put.header("Content-Length"));
        assertEquals("{\"a\":\"é\"}", put.bodyText());
    }

    @Test
    void variablesEverywhereAndUnresolvedOnesWarn() throws Exception {
        RawServer s = ok("ok");
        RequestSpec spec = new RequestSpec(1, "POST", "{{base}}/users/:id", List.of(KeyValue.of("q", "{{term}}"), KeyValue.of("flag", "")),
                List.of(KeyValue.of("id", "{{userId}}")), List.of(KeyValue.of("X-Token", "{{token}}"), KeyValue.of("X-Missing", "{{nope}}")),
                Body.raw("text", "hello {{name}}"), null, null, null, null, null, null, null, null);
        List<VariableResolver.Scope> scopes = List.of(new VariableResolver.Scope("staging", Map.of("base", s.url(), "userId", "42",
                "term", "a b&c", "token", "s3cr3t", "name", "Ana"), Set.of("token")));
        ExecutionResult r = run(spec, List.of(), scopes, null);
        RawServer.Request got = s.take();
        assertEquals("/users/42?q=a%20b%26c&flag", got.target());
        assertEquals("s3cr3t", got.header("X-Token"));
        assertEquals("{{nope}}", got.header("X-Missing"));
        assertEquals("hello Ana", got.bodyText());
        assertEquals(List.of("nope"), r.unresolved());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("{{nope}}")));
        assertFalse(r.sent().head().contains("s3cr3t"), "secret values are masked in what was sent");
        assertTrue(r.sent().head().contains("X-Token: •••"));
    }

    @Test
    void headersAndAuthAreInheritedFromFoldersAndTheCollection() throws Exception {
        RawServer s = ok("ok");
        ContainerSpec collection = new ContainerSpec(new Auth("bearer", Map.of("token", "coll-token")),
                List.of(KeyValue.of("X-Tenant", "acme"), KeyValue.of("X-Shared", "from-collection")), null, null, null);
        ContainerSpec folder = new ContainerSpec(new Auth("basic", Map.of("username", "u", "password", "p")),
                List.of(KeyValue.of("X-Shared", "from-folder")), null, null, null);
        RequestSpec request = get(s.url()).withHeaders(List.of(KeyValue.of("x-shared", "from-request")));
        run(request, List.of(collection, folder), List.of(), null);
        RawServer.Request got = s.take();
        assertEquals("acme", got.header("X-Tenant"));
        assertEquals("from-request", got.header("X-Shared"));
        assertEquals(1, got.headers().stream().filter(h -> h[0].equalsIgnoreCase("x-shared")).count());
        assertEquals("Basic dTpw", got.header("Authorization"), "the nearest parent's auth wins");
        run(request.withAuth(Auth.NONE), List.of(collection, folder), List.of(), null);
        assertNull(s.take().header("Authorization"));
    }

    @Test
    void redirectsFollowTheMethodRulesAndKeepTheChain() throws Exception {
        RawServer s = server((req, out) -> {
            switch (req.target()) {
                case "/post302" -> RawServer.write(out, "HTTP/1.1 302 Found\r\nLocation: /landing\r\nContent-Length: 0\r\n\r\n");
                case "/post307" -> RawServer.write(out, "HTTP/1.1 307 Temporary Redirect\r\nLocation: landing?x=1\r\nContent-Length: 0\r\n\r\n");
                case "/loop" -> RawServer.write(out, "HTTP/1.1 301 Moved\r\nLocation: /loop\r\nContent-Length: 0\r\n\r\n");
                default -> RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: " + (req.method() + " " + req.bodyText()).length()
                        + "\r\n\r\n" + req.method() + " " + req.bodyText());
            }
            return true;
        });
        ExecutionResult r302 = run(RequestSpec.http("POST", s.url() + "/post302").withBody(Body.raw("text", "data")));
        assertEquals(200, r302.status());
        assertEquals("GET ", r302.body().text(), "302 turns POST into GET without a body");
        assertEquals(List.of("redirect", "final"), r302.hops().stream().map(ExecutionResult.Hop::kind).toList());
        ExecutionResult r307 = run(RequestSpec.http("POST", s.url() + "/post307").withBody(Body.raw("text", "data")));
        assertEquals("POST data", r307.body().text(), "307 keeps the method and body");
        assertTrue(r307.hops().get(1).url().endsWith("/landing?x=1"), "relative Location");
        ExecutionResult loop = run(get(s.url() + "/loop"));
        assertEquals(301, loop.status());
        assertEquals(11, loop.hops().size());
        assertTrue(loop.warnings().stream().anyMatch(w -> w.contains("Stopped after 10 redirects")));
        ExecutionResult manual = run(get(s.url() + "/loop").withSettings(new RequestSettings(null, false, null, null, null, null, null, null, null, null)));
        assertEquals(301, manual.status());
        assertEquals(1, manual.hops().size());
    }

    @Test
    void authorizationIsDroppedOnACrossHostRedirect() throws Exception {
        RawServer target = ok("landed");
        RawServer origin = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 302 Found\r\nLocation: " + target.url() + "/x\r\nContent-Length: 0\r\n\r\n");
            return true;
        });
        run(get(origin.url()).withAuth(new Auth("bearer", Map.of("token", "t"))));
        assertEquals("Bearer t", origin.take().header("Authorization"));
        assertNull(target.take().header("Authorization"));
    }

    @Test
    void digestChallengesAreAnswered() throws Exception {
        RawServer s = server((req, out) -> {
            String auth = req.header("Authorization");
            if (auth == null) {
                RawServer.write(out, "HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Digest realm=\"test\", nonce=\"abc\", qop=\"auth\", "
                        + "algorithm=MD5\r\nContent-Length: 0\r\n\r\n");
            } else {
                RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nin");
            }
            return true;
        });
        ExecutionResult r = run(get(s.url() + "/secret").withAuth(new Auth("digest", Map.of("username", "u", "password", "p"))));
        assertEquals(200, r.status());
        assertEquals(List.of("auth", "final"), r.hops().stream().map(ExecutionResult.Hop::kind).toList());
        s.take();
        String answer = s.take().header("Authorization");
        assertTrue(answer.startsWith("Digest username=\"u\", realm=\"test\", nonce=\"abc\", uri=\"/secret\""), answer);
    }

    @Test
    void cookiesAreStoredAndSentBack() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nSet-Cookie: session=xyz; Path=/\r\nSet-Cookie: bad=1; Domain=evil.com\r\nContent-Length: 0\r\n\r\n");
            return true;
        });
        CookieJar jar = new CookieJar();
        ExecutionResult first = run(get(s.url() + "/login"), List.of(), List.of(), jar);
        assertEquals(List.of("stored", "refused"), first.cookies().stream().map(ExecutionResult.CookieChange::action).toList());
        s.take();
        run(get(s.url() + "/me"), List.of(), List.of(), jar);
        assertEquals("session=xyz", s.take().header("Cookie"));
        run(get(s.url() + "/me").withHeaders(List.of(KeyValue.of("Cookie", "mine=1"))), List.of(), List.of(), jar);
        assertEquals("mine=1", s.take().header("Cookie"), "a typed Cookie header wins over the jar");
    }

    @Test
    void gzipBodiesAreDecodedAndChecksAndCapturesRun() throws Exception {
        byte[] json = "{\"id\":\"ch_1\",\"status\":\"succeeded\",\"name\":\"Grüße\"}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(gz)) {
            z.write(json);
        }
        byte[] body = gz.toByteArray();
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nContent-Encoding: gzip\r\nContent-Length: "
                    + body.length + "\r\n\r\n");
            out.write(body);
            out.flush();
            return true;
        });
        RequestSpec spec = get(s.url()).withChecks(
                List.of(new Check("a", true, "status", "", "equals", "201"), new Check("b", true, "jsonBody", "$.status", "equals", "failed")),
                List.of(new Capture("c", true, "jsonBody", "$.id", "chargeId", "environment")));
        ExecutionResult r = run(spec);
        assertEquals("json", r.body().format());
        assertEquals("UTF-8", r.body().charset());
        assertEquals("{\"id\":\"ch_1\",\"status\":\"succeeded\",\"name\":\"Grüße\"}", r.body().text());
        assertEquals(List.of("gzip"), r.body().encodings());
        assertEquals(body.length, r.sizes().bodyWire());
        assertEquals(json.length, r.sizes().bodyDecoded());
        assertTrue(r.checks().get(0).passed());
        assertFalse(r.checks().get(1).passed());
        assertEquals("succeeded", r.checks().get(1).actual());
        assertEquals("ch_1", r.captures().getFirst().value());
        assertNotNull(executor.responses().get(r.id()));
    }

    @Test
    void binaryBodiesAreNotTurnedIntoText() throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0};
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Disposition: attachment; filename*=UTF-8''gr%C3%BC%C3%9Fe.png\r\n"
                    + "Content-Length: " + png.length + "\r\n\r\n");
            out.write(png);
            out.flush();
            return true;
        });
        ExecutionResult r = run(get(s.url() + "/img"));
        assertEquals("binary", r.body().kind());
        assertEquals("image", r.body().preview());
        assertNull(r.body().text());
        assertEquals("grüße.png", r.body().fileName());
    }

    @Test
    void failuresExplainThemselves() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        ExecutionResult refused = run(get("http://127.0.0.1:" + port + "/"));
        assertEquals("connect", refused.error().phase());
        assertTrue(refused.error().hint().contains("Nothing is listening"));
        assertNotNull(refused.sent());
        ExecutionResult bad = run(get("ftp://x/"));
        assertEquals("prepare", bad.error().phase());
        ExecutionResult cycle = run(get("{{a}}"), List.of(), List.of(VariableResolver.Scope.of("env", Map.of("a", "{{b}}", "b", "{{a}}"))), null);
        assertTrue(cycle.error().message().contains("circle"));
        ExecutionResult proxyDown = executor.execute(new RequestExecutor.Input(get("http://example.test/"), null, null, null,
                Defaults.standard().withProxy(new ProxyConfig(ProxyConfig.Type.HTTP, "127.0.0.1", port, null, null, false), List.of()),
                null, null), new CancelToken());
        assertEquals("proxy", proxyDown.error().phase());
    }

    @Test
    void noProxyRules() {
        Defaults d = Defaults.standard().withProxy(new ProxyConfig(ProxyConfig.Type.HTTP, "p", 8080, null, null, false),
                List.of("localhost", "*.internal", ".corp.example", "10.0.0.0/8", "<local>"));
        assertTrue(RequestExecutor.bypassProxy(d, "localhost"));
        assertTrue(RequestExecutor.bypassProxy(d, "api.internal"));
        assertTrue(RequestExecutor.bypassProxy(d, "corp.example"));
        assertTrue(RequestExecutor.bypassProxy(d, "x.corp.example"));
        assertTrue(RequestExecutor.bypassProxy(d, "10.1.2.3"));
        assertTrue(RequestExecutor.bypassProxy(d, "intranet"));
        assertFalse(RequestExecutor.bypassProxy(d, "11.1.2.3"));
        assertFalse(RequestExecutor.bypassProxy(d, "example.com"));
    }

    @Test
    void soapRequestsGetTheirHeadersAndWsSecurity() throws Exception {
        RawServer s = ok("<ok/>", "Content-Type", "text/xml");
        String envelope = "<soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\"><soapenv:Body><a/></soapenv:Body></soapenv:Envelope>";
        RequestSpec spec = RequestSpec.http("GET", s.url() + "/soap").withBody(Body.raw("xml", envelope))
                .withSoap(new SoapSpec("1.1", "urn:Do", null, null, null, null),
                        new WsSecurity("usernameToken", "alice", "pw", true, true, true, 300, true));
        run(spec);
        RawServer.Request got = s.take();
        assertEquals("POST", got.method());
        assertEquals("text/xml; charset=utf-8", got.header("Content-Type"));
        assertEquals("\"urn:Do\"", got.header("SOAPAction"));
        String body = got.bodyText();
        assertTrue(body.contains("<soapenv:Header><wsse:Security"), body);
        assertTrue(body.contains("soapenv:mustUnderstand=\"1\""), body);
        assertTrue(body.contains("#PasswordDigest\">"), body);
        assertTrue(body.contains("<wsu:Timestamp"), body);

        RequestSpec v12 = spec.withSoap(new SoapSpec("1.2", "urn:Do", null, null, null, null), null)
                .withBody(Body.raw("xml", envelope.replace("http://schemas.xmlsoap.org/soap/envelope/", "http://www.w3.org/2003/05/soap-envelope")));
        run(v12);
        RawServer.Request got12 = s.take();
        assertEquals("application/soap+xml; charset=utf-8; action=\"urn:Do\"", got12.header("Content-Type"));
        assertNull(got12.header("SOAPAction"));
    }

    @Test
    void basicAuthFromTheUrl() throws Exception {
        RawServer s = ok("x");
        ExecutionResult r = run(get("http://user:p%40ss@127.0.0.1:" + s.port() + "/"));
        assertEquals("Basic dXNlcjpwQHNz", s.take().header("Authorization"));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Basic auth")));
    }

    @Test
    void responseHeadersAndVersionAreReported() throws Exception {
        RawServer s = ok("x", "X-Custom", "1", "Set-Cookie", "a=1");
        ExecutionResult r = run(get(s.url()));
        assertEquals("HTTP/1.1", r.version());
        assertEquals("1", Header.first(r.headers(), "X-Custom").orElseThrow());
        assertTrue(r.sizes().headers() > 0);
        assertTrue(r.totalMs() > 0);
        assertEquals("127.0.0.1:" + s.port(), r.remoteAddress());
    }
}
