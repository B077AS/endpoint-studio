package io.github.b077as.endpointstudio.http.wire;

import io.github.b077as.endpointstudio.testing.RawServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WireClientTest {

    private final WireClient client = new WireClient();
    private final List<AutoCloseable> closeables = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        for (AutoCloseable c : closeables) {
            c.close();
        }
    }

    private RawServer server(RawServer.Handler handler) throws IOException {
        RawServer s = new RawServer(handler);
        closeables.add(s);
        return s;
    }

    private static WireRequest get(RawServer server, String target, Header... headers) {
        List<Header> list = new ArrayList<>(List.of(new Header("Host", "127.0.0.1:" + server.port())));
        list.addAll(List.of(headers));
        return new WireRequest("GET", false, "127.0.0.1", server.port(), target, list, null);
    }

    private WireResponse send(WireRequest request) throws WireException {
        return client.execute(request, WireOptions.defaults(), null);
    }

    private static String body(WireResponse response) throws IOException {
        try (var b = response.body()) {
            return new String(b.bytes(), StandardCharsets.UTF_8);
        }
    }

    // ---------------------------------------------------------------------------------------------- what is sent

    @Test
    void aGetRequestCarriesItsBodyUnchanged() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok");
            return true;
        });
        byte[] payload = "{\"query\":{\"match_all\":{}}}".getBytes(StandardCharsets.UTF_8);
        WireRequest request = new WireRequest("GET", false, "127.0.0.1", s.port(), "/_search",
                List.of(new Header("Host", "x"), new Header("Content-Length", String.valueOf(payload.length))), BodySource.ofBytes(payload));
        WireResponse response = send(request);
        RawServer.Request got = s.take();
        assertEquals("GET", got.method());
        assertArrayEquals(payload, got.body());
        assertEquals(200, response.status());
        assertEquals("ok", body(response));
    }

    @Test
    void headersKeepTheirCaseOrderAndDuplicates() throws Exception {
        RawServer s = RawServer.simple(200, "");
        closeables.add(s);
        WireRequest request = get(s, "/a?b=1", new Header("x-lower", "1"), new Header("X-UPPER", "2"), new Header("X-Dup", "a"),
                new Header("X-Dup", "b"), new Header("aCcEpT", "*/*"));
        WireResponse response = send(request);
        body(response);
        RawServer.Request got = s.take();
        assertEquals("GET /a?b=1 HTTP/1.1\r\nHost: 127.0.0.1:" + s.port() + "\r\nx-lower: 1\r\nX-UPPER: 2\r\nX-Dup: a\r\nX-Dup: b\r\naCcEpT: */*\r\n\r\n",
                got.rawText());
        assertEquals(got.rawText(), new String(response.requestHead(), StandardCharsets.UTF_8));
    }

    @Test
    void anyMethodTokenIsSent() throws Exception {
        RawServer s = RawServer.simple(207, "<multistatus/>");
        closeables.add(s);
        WireRequest request = new WireRequest("PROPFIND", false, "127.0.0.1", s.port(), "/dav/", List.of(new Header("Depth", "1")), null);
        WireResponse response = send(request);
        assertEquals(207, response.status());
        assertEquals("PROPFIND", s.take().method());
        body(response);
    }

    @Test
    void invalidMethodsAndHeaderInjectionAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new WireRequest("GE T", false, "h", 80, "/", List.of(), null));
        assertThrows(IllegalArgumentException.class,
                () -> new WireRequest("GET", false, "h", 80, "/", List.of(new Header("X", "a\r\nInjected: yes")), null));
        assertThrows(IllegalArgumentException.class,
                () -> new WireRequest("GET", false, "h", 80, "/", List.of(new Header("Bad Name", "a")), null));
        assertThrows(IllegalArgumentException.class, () -> new WireRequest("GET", false, "h", 80, "/a b", List.of(), null));
    }

    @Test
    void aChunkedRequestBodyIsEncodedWhenTheHeaderSaysSo() throws Exception {
        RawServer s = RawServer.simple(200, "");
        closeables.add(s);
        WireRequest request = new WireRequest("POST", false, "127.0.0.1", s.port(), "/up",
                List.of(new Header("Transfer-Encoding", "chunked")), BodySource.ofBytes("hello chunked world".getBytes(StandardCharsets.UTF_8)));
        body(send(request));
        RawServer.Request got = s.take();
        assertEquals("hello chunked world", got.bodyText());
        assertTrue(got.rawText().contains("13\r\nhello chunked world\r\n0\r\n\r\n"), got.rawText());
    }

    // ---------------------------------------------------------------------------------------------- reading responses

    @Test
    void chunkedResponsesWithExtensionsTrailersAndUpperCaseHex() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nTrailer: X-Checksum\r\n\r\n"
                    + "5;name=value\r\nhello\r\n"
                    + "0000A\r\n0123456789\r\n"
                    + "0\r\nX-Checksum: abc\r\n\r\n");
            return true;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals("hello0123456789", body(response));
        assertTrue(response.bodyComplete());
        assertEquals(List.of(new Header("X-Checksum", "abc")), response.trailers());
    }

    @Test
    void bareLineFeedsFoldedHeadersAndAMissingReason() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 299\nX-Folded: first\n  second\n\tthird\nContent-Length: 3\n\nabc");
            return true;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals(299, response.status());
        assertEquals("", response.reason());
        assertEquals("first second third", Header.first(response.headers(), "x-folded").orElseThrow());
        assertEquals("abc", body(response));
    }

    @Test
    void nonStandardStatusAndReasonAreKeptVerbatim() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 799 Totally  Custom   Reason\r\nContent-Length: 0\r\n\r\n");
            return true;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals(799, response.status());
        assertEquals("Totally  Custom   Reason", response.reason());
    }

    @Test
    void aBodyWithoutLengthIsReadUntilTheConnectionCloses() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.0 200 OK\r\nContent-Type: text/plain\r\n\r\nall of this until close");
            return false;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals("all of this until close", body(response));
        assertTrue(response.bodyComplete());
        assertEquals("HTTP/1.0", response.version());
    }

    @Test
    void headAndNoContentResponsesHaveNoBodyEvenWithALength() throws Exception {
        RawServer s = server((req, out) -> {
            int status = req.target().equals("/204") ? 204 : req.target().equals("/304") ? 304 : 200;
            RawServer.write(out, "HTTP/1.1 " + status + " X\r\nContent-Length: 1234\r\n\r\n");
            return true;
        });
        WireRequest head = new WireRequest("HEAD", false, "127.0.0.1", s.port(), "/", List.of(), null);
        WireResponse r1 = send(head);
        assertEquals(0, r1.body().size());
        assertEquals("1234", Header.first(r1.headers(), "Content-Length").orElseThrow());
        WireResponse r2 = send(get(s, "/204"));
        assertEquals(0, r2.body().size());
        WireResponse r3 = send(get(s, "/304"));
        assertEquals(0, r3.body().size());
        // all three on one kept-alive connection: no body bytes were waited for
        assertEquals(1, s.connectionCount());
    }

    @Test
    void interimResponsesAreRecordedAndSkipped() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 102 Processing\r\n\r\nHTTP/1.1 103 Early Hints\r\nLink: </style.css>; rel=preload\r\n\r\n"
                    + "HTTP/1.1 201 Created\r\nContent-Length: 4\r\n\r\ndone");
            return true;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals(201, response.status());
        assertEquals("done", body(response));
        assertEquals(2, response.interim().size());
        assertEquals(103, response.interim().get(1).status());
        assertEquals("</style.css>; rel=preload", Header.first(response.interim().get(1).headers(), "Link").orElseThrow());
    }

    @Test
    void multipleSetCookieHeadersStaySeparate() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nSet-Cookie: a=1; Expires=Wed, 21 Oct 2037 07:28:00 GMT\r\nSet-Cookie: b=2\r\nContent-Length: 0\r\n\r\n");
            return true;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals(List.of("a=1; Expires=Wed, 21 Oct 2037 07:28:00 GMT", "b=2"), Header.all(response.headers(), "set-cookie"));
    }

    @Test
    void aShortBodyIsKeptAndMarkedIncomplete() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nabcd");
            return false;
        });
        WireResponse response = send(get(s, "/"));
        assertFalse(response.bodyComplete());
        assertEquals("abcd", body(response));
        assertTrue(response.bodyNote().contains("4 of 10"), response.bodyNote());
    }

    @Test
    void conflictingContentLengthsFallBackToReadingUntilClose() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: 3\r\nContent-Length: 5\r\n\r\nhello");
            return false;
        });
        WireResponse response = send(get(s, "/"));
        assertEquals("hello", body(response));
        assertNotNull(response.bodyNote());
    }

    @Test
    void anInvalidChunkSizeKeepsWhatArrived() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\nZZ\r\n");
            return false;
        });
        WireResponse response = send(get(s, "/"));
        assertFalse(response.bodyComplete());
        assertEquals("abc", body(response));
        assertTrue(response.bodyNote().contains("invalid chunk size"), response.bodyNote());
    }

    @Test
    void notHttpIsAClearError() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "SSH-2.0-OpenSSH_9.6\r\n");
            return false;
        });
        WireException e = assertThrows(WireException.class, () -> send(get(s, "/")));
        assertEquals(WireException.Phase.RECEIVE, e.phase());
        assertTrue(e.getMessage().contains("did not answer with HTTP"), e.getMessage());
    }

    @Test
    void bodiesOverTheMemoryLimitMoveToDiskAndCanBeCut() throws Exception {
        byte[] big = new byte[300_000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) ('a' + i % 26);
        }
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: " + big.length + "\r\n\r\n");
            out.write(big);
            out.flush();
            return true;
        });
        WireResponse spooled = client.execute(get(s, "/"), WireOptions.defaults().withLimits(1024, 0), null);
        assertTrue(spooled.body().onDisk());
        assertArrayEquals(big, spooled.body().bytes());
        spooled.body().close();

        WireResponse cut = client.execute(get(s, "/"), WireOptions.defaults().withLimits(1024, 1000), null);
        assertEquals(1000, cut.body().size());
        assertFalse(cut.bodyComplete());
        cut.body().close();
    }

    // ---------------------------------------------------------------------------------------------- Expect: 100-continue

    @Test
    void expectContinueSendsTheBodyAfter100() throws Exception {
        RawServer s = RawServer.simple(200, "got it");
        closeables.add(s);
        WireRequest request = new WireRequest("PUT", false, "127.0.0.1", s.port(), "/f",
                List.of(new Header("Content-Length", "5"), new Header("Expect", "100-continue")), BodySource.ofBytes("12345".getBytes()));
        WireResponse response = send(request);
        assertEquals(200, response.status());
        assertEquals(100, response.interim().getFirst().status());
        assertEquals("12345", s.take().bodyText());
        assertEquals(5, response.requestBodyBytes());
    }

    @Test
    void expectContinueDoesNotSendTheBodyWhenTheServerAnswersFirst() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 417 Expectation Failed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            return false;
        });
        WireRequest request = new WireRequest("PUT", false, "127.0.0.1", s.port(), "/f",
                List.of(new Header("Content-Length", "5"), new Header("Expect", "100-continue"), new Header("X-Test-No-Continue", "1")),
                BodySource.ofBytes("12345".getBytes()));
        WireResponse response = send(request);
        assertEquals(417, response.status());
        assertEquals(0, response.requestBodyBytes());
    }

    @Test
    void expectContinueSendsTheBodyAnywayWhenTheServerStaysSilent() throws Exception {
        RawServer s = RawServer.simple(200, "ok");
        closeables.add(s);
        WireRequest request = new WireRequest("PUT", false, "127.0.0.1", s.port(), "/f",
                List.of(new Header("Content-Length", "3"), new Header("Expect", "100-continue"), new Header("X-Test-Silent", "1")),
                BodySource.ofBytes("abc".getBytes()));
        WireResponse response = client.execute(request, WireOptions.defaults().withExpectContinueTimeout(Duration.ofMillis(150)), null);
        assertEquals(200, response.status());
        assertEquals("abc", s.take().bodyText());
    }

    // ---------------------------------------------------------------------------------------------- connections

    @Test
    void keepAliveConnectionsAreReusedAndTimedAsSuch() throws Exception {
        RawServer s = RawServer.simple(200, "x");
        closeables.add(s);
        WireResponse first = send(get(s, "/1"));
        WireResponse second = send(get(s, "/2"));
        body(first);
        body(second);
        assertEquals(1, s.connectionCount());
        assertFalse(first.connection().reused());
        assertTrue(second.connection().reused());
        assertEquals(0, second.timing().connect());
        assertTrue(second.timing().total() > 0);
    }

    @Test
    void aStalePooledConnectionIsRetriedOnceOnANewOne() throws Exception {
        RawServer s = RawServer.simple(200, "x");
        closeables.add(s);
        body(send(get(s, "/1")));
        s.dropConnections(); // the server closes the idle connection
        Thread.sleep(50);
        WireResponse response = send(get(s, "/2"));
        assertEquals(200, response.status());
        assertEquals(2, s.connectionCount());
        body(response);
    }

    @Test
    void connectionCloseAndHttp10AreNotReused() throws Exception {
        RawServer s = server((req, out) -> {
            if (req.target().equals("/close")) {
                RawServer.write(out, "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
                return false;
            }
            RawServer.write(out, "HTTP/1.0 200 OK\r\nContent-Length: 0\r\n\r\n");
            return true;
        });
        send(get(s, "/close"));
        send(get(s, "/10"));
        send(get(s, "/10"));
        assertEquals(3, s.connectionCount());
    }

    @Test
    void reuseCanBeTurnedOff() throws Exception {
        RawServer s = RawServer.simple(200, "x");
        closeables.add(s);
        WireOptions fresh = WireOptions.defaults().withReuseConnections(false);
        body(client.execute(get(s, "/"), fresh, null));
        body(client.execute(get(s, "/"), fresh, null));
        assertEquals(2, s.connectionCount());
    }

    @Test
    void aWrongDeclaredLengthIsSentAsTypedAndTheConnectionIsNotReused() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n");
            return true;
        });
        WireRequest request = new WireRequest("POST", false, "127.0.0.1", s.port(), "/",
                List.of(new Header("Content-Length", "2")), BodySource.ofBytes("ab".getBytes()));
        send(request);
        WireRequest wrong = new WireRequest("POST", false, "127.0.0.1", s.port(), "/",
                List.of(new Header("Content-Length", "1")), BodySource.ofBytes("ab".getBytes()));
        WireResponse r = send(wrong);
        assertEquals(200, r.status());
        assertEquals(0, client.idleConnections(), "a mismatched length must not leave the connection in the pool");
    }

    // ---------------------------------------------------------------------------------------------- failures

    @Test
    void refusedConnectionsSaySo() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        WireRequest request = new WireRequest("GET", false, "127.0.0.1", port, "/", List.of(), null);
        WireException e = assertThrows(WireException.class, () -> send(request));
        assertEquals(WireException.Phase.CONNECT, e.phase());
        assertTrue(e.getMessage().contains("refused"), e.getMessage());
    }

    @Test
    void unknownHostsFailInDns() {
        WireRequest request = new WireRequest("GET", false, "no-such-host.invalid", 80, "/", List.of(), null);
        WireException e = assertThrows(WireException.class, () -> send(request));
        assertEquals(WireException.Phase.DNS, e.phase());
    }

    @Test
    void theTotalTimeoutStopsAHangingServer() throws Exception {
        RawServer s = server((req, out) -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return false;
        });
        long start = System.nanoTime();
        WireException e = assertThrows(WireException.class,
                () -> client.execute(get(s, "/"), WireOptions.defaults().withTotalTimeout(Duration.ofMillis(300)), null));
        assertEquals(WireException.Phase.TIMEOUT, e.phase());
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000);
    }

    @Test
    void cancellingFromAnotherThreadStopsAtOnce() throws Exception {
        RawServer s = server((req, out) -> {
            RawServer.write(out, "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\npartial");
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return false;
        });
        CancelToken token = new CancelToken();
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                // ignore
            }
            token.cancel("Cancelled by the user");
        });
        WireException e = assertThrows(WireException.class, () -> client.execute(get(s, "/"), WireOptions.defaults(), token));
        assertEquals(WireException.Phase.CANCELLED, e.phase());
        assertEquals("Cancelled by the user", e.getMessage());
    }

    // ---------------------------------------------------------------------------------------------- routing

    @Test
    void resolveOverridesSendANameToAnotherAddress() throws Exception {
        RawServer s = RawServer.simple(200, "local");
        closeables.add(s);
        WireRequest request = new WireRequest("GET", false, "api.example.test", s.port(), "/",
                List.of(new Header("Host", "api.example.test")), null);
        WireResponse response = client.execute(request, WireOptions.defaults().withResolve(Map.of("api.example.test", "127.0.0.1")), null);
        assertEquals("local", body(response));
        assertEquals("api.example.test", s.take().header("Host"));
    }

    @Test
    void plainHttpThroughAnHttpProxyUsesTheAbsoluteFormAndProxyAuth() throws Exception {
        RawServer proxy = RawServer.simple(200, "via proxy");
        closeables.add(proxy);
        WireRequest request = new WireRequest("GET", false, "example.test", 8080, "/path?q=1", List.of(new Header("Host", "example.test:8080")), null);
        WireOptions options = WireOptions.defaults().withProxy(new ProxyConfig(ProxyConfig.Type.HTTP, "127.0.0.1", proxy.port(), "user", "pä:ss", false));
        WireResponse response = client.execute(request, options, null);
        assertEquals("via proxy", body(response));
        RawServer.Request got = proxy.take();
        assertEquals("http://example.test:8080/path?q=1", got.target());
        assertEquals("Basic dXNlcjpww6Q6c3M=", got.header("Proxy-Authorization"));
        assertEquals(got.rawText(), new String(response.requestHead(), StandardCharsets.UTF_8));
    }

    @Test
    void aSocks5ProxyWithPasswordAndRemoteDns() throws Exception {
        RawServer target = RawServer.simple(200, "through socks");
        closeables.add(target);
        AtomicReference<String> askedFor = new AtomicReference<>();
        MiniSocks5 socks = new MiniSocks5(target.port(), askedFor);
        closeables.add(socks);
        WireRequest request = new WireRequest("GET", false, "service.internal", 9999, "/", List.of(new Header("Host", "service.internal:9999")), null);
        WireOptions options = WireOptions.defaults().withProxy(new ProxyConfig(ProxyConfig.Type.SOCKS5, "127.0.0.1", socks.port(), "u", "p", true));
        WireResponse response = client.execute(request, options, null);
        assertEquals("through socks", body(response));
        assertEquals("u:p@service.internal:9999", askedFor.get());
        assertNull(response.connection().tls());
    }

    /** A SOCKS5 server that accepts username/password and forwards every connection to one local port. */
    private static final class MiniSocks5 implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());

        MiniSocks5(int forwardTo, AtomicReference<String> askedFor) throws IOException {
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket client = server.accept();
                        Thread.ofVirtual().start(() -> handle(client, forwardTo, askedFor));
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        private static void handle(Socket client, int forwardTo, AtomicReference<String> askedFor) {
            try (client; Socket upstream = new Socket(InetAddress.getLoopbackAddress(), forwardTo)) {
                InputStream in = client.getInputStream();
                OutputStream out = client.getOutputStream();
                in.read(); // version
                int methods = in.read();
                in.readNBytes(methods);
                out.write(new byte[] {5, 2});
                in.read(); // auth version
                String user = new String(in.readNBytes(in.read()), StandardCharsets.UTF_8);
                String pass = new String(in.readNBytes(in.read()), StandardCharsets.UTF_8);
                out.write(new byte[] {1, 0});
                in.readNBytes(3);
                int type = in.read();
                String host = type == 3 ? new String(in.readNBytes(in.read()), StandardCharsets.US_ASCII) : "ip";
                int port = (in.read() << 8) | in.read();
                askedFor.set(user + ":" + pass + "@" + host + ":" + port);
                out.write(new byte[] {5, 0, 0, 1, 127, 0, 0, 1, 0, 0});
                out.flush();
                Thread pump = Thread.ofVirtual().start(() -> {
                    try {
                        upstream.getInputStream().transferTo(out);
                    } catch (IOException ignored) {
                        // closed
                    }
                });
                in.transferTo(upstream.getOutputStream());
                pump.join(1000);
            } catch (IOException | InterruptedException ignored) {
                // test ended
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }
}
