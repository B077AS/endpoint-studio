package io.github.b077as.endpointstudio.http.tls;

import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.http.wire.ProxyConfig;
import io.github.b077as.endpointstudio.http.wire.WireClient;
import io.github.b077as.endpointstudio.http.wire.WireException;
import io.github.b077as.endpointstudio.http.wire.WireOptions;
import io.github.b077as.endpointstudio.http.wire.WireRequest;
import io.github.b077as.endpointstudio.http.wire.WireResponse;
import io.github.b077as.endpointstudio.testing.TestCerts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TlsTest {

    @TempDir
    static Path dir;
    static TestCerts certs;
    static TestCerts.TlsServer server;
    static TestCerts.TlsServer other;
    static TestCerts.TlsServer mutual;
    static final WireClient client = new WireClient();
    static final TlsFactory factory = new TlsFactory();

    @BeforeAll
    static void setUp() throws Exception {
        certs = TestCerts.create(dir);
        server = new TestCerts.TlsServer(certs.serverStore, null);
        other = new TestCerts.TlsServer(certs.otherStore, null);
        mutual = new TestCerts.TlsServer(certs.serverStore, certs.clientPem);
    }

    @AfterAll
    static void tearDown() throws IOException {
        server.close();
        other.close();
        mutual.close();
        client.close();
    }

    private static WireResponse send(String host, int port, TlsConfig config) throws WireException {
        WireRequest request = new WireRequest("GET", true, host, port, "/", List.of(new Header("Host", host)), null);
        WireOptions options = WireOptions.defaults().withTls(factory.setup(config)).withReuseConnections(false);
        return client.execute(request, options, null);
    }

    @Test
    void anUnknownCertificateIsRefusedWithAClearPhase() {
        WireException e = assertThrows(WireException.class, () -> send("localhost", server.port(), TlsConfig.DEFAULT));
        assertEquals(WireException.Phase.TLS, e.phase());
        assertTrue(e.getMessage().contains("TLS handshake with localhost failed"), e.getMessage());
    }

    @Test
    void anExtraCaMakesItTrusted() throws Exception {
        TlsConfig config = new TlsConfig(true, List.of(certs.serverPem.toString()), null, null, null, true);
        WireResponse r = send("localhost", server.port(), config);
        assertEquals(200, r.status());
        WireResponse.TlsInfo tls = r.connection().tls();
        assertNotNull(tls);
        assertTrue(tls.protocol().startsWith("TLSv1."), tls.protocol());
        CertificateInfo info = CertificateInfo.of(tls.peerCertificates().getFirst());
        assertEquals("CN=localhost", info.subject());
        assertTrue(info.names().contains("localhost") && info.names().contains("127.0.0.1"), info.names().toString());
        assertEquals(95, info.sha256().length());
        r.body().close();
    }

    @Test
    void aHostNameMismatchIsRefusedEvenWhenTrusted() {
        TlsConfig config = new TlsConfig(true, List.of(certs.otherPem.toString()), null, null, null, true);
        WireException e = assertThrows(WireException.class, () -> send("localhost", other.port(), config));
        assertEquals(WireException.Phase.TLS, e.phase());
    }

    @Test
    void verificationOffAcceptsAnything() throws Exception {
        WireResponse r = send("localhost", other.port(), TlsConfig.DEFAULT.withVerify(false));
        assertEquals(200, r.status());
        assertEquals("CN=other.test", CertificateInfo.of(r.connection().tls().peerCertificates().getFirst()).subject());
        r.body().close();
    }

    @Test
    void ipAddressTargetsWork() throws Exception {
        TlsConfig config = new TlsConfig(true, List.of(certs.serverPem.toString()), null, null, null, true);
        WireResponse r = send("127.0.0.1", server.port(), config);
        assertEquals(200, r.status());
        r.body().close();
    }

    @Test
    void clientCertificatesFromPkcs12() throws Exception {
        TlsConfig without = new TlsConfig(false, List.of(), null, null, null, true);
        assertThrows(WireException.class, () -> send("localhost", mutual.port(), without));
        TlsConfig with = new TlsConfig(false, List.of(), new TlsConfig.ClientCert(certs.clientStore.toString(), null, TestCerts.PASSWORD),
                null, null, true);
        WireResponse r = send("localhost", mutual.port(), with);
        assertEquals(200, r.status());
        assertEquals("CN=Test Client", mutual.lastClientSubject);
        r.body().close();
    }

    @Test
    void aWrongPkcs12PassphraseIsAClearError() {
        TlsConfig bad = new TlsConfig(false, List.of(), new TlsConfig.ClientCert(certs.clientStore.toString(), null, "wrong"),
                null, null, true);
        TlsFactory.TlsConfigException e = assertThrows(TlsFactory.TlsConfigException.class, () -> factory.setup(bad));
        assertTrue(e.getMessage().contains("client certificate"), e.getMessage());
    }

    @Test
    void keyStoresWithoutAPassphrase() throws Exception {
        Path empty = rewrite("empty.p12", "", "");
        TlsFactory.check(new TlsConfig.ClientCert(empty.toString(), null, null));
        TlsFactory.check(new TlsConfig.ClientCert(empty.toString(), null, ""));
        assertThrows(TlsFactory.TlsConfigException.class, () -> TlsFactory.check(new TlsConfig.ClientCert(empty.toString(), null, "stale")));
    }

    @Test
    void aKeyWithItsOwnPassphraseIsAClearError() throws Exception {
        Path two = rewrite("two.p12", "storepass", "keypass");
        TlsFactory.TlsConfigException e = assertThrows(TlsFactory.TlsConfigException.class,
                () -> TlsFactory.check(new TlsConfig.ClientCert(two.toString(), null, "storepass")));
        assertTrue(e.getMessage().contains("could not be decrypted"), e.getMessage());
    }

    @Test
    void aStoreWithoutAKeyIsAClearError() throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        Path file = dir.resolve("nokey.p12");
        try (OutputStream out = Files.newOutputStream(file)) {
            store.store(out, "secret".toCharArray());
        }
        TlsFactory.TlsConfigException e = assertThrows(TlsFactory.TlsConfigException.class,
                () -> TlsFactory.check(new TlsConfig.ClientCert(file.toString(), null, "secret")));
        assertTrue(e.getMessage().contains("No private key"), e.getMessage());
    }

    /** The test client certificate saved again with other passphrases for the file and for its key. */
    private static Path rewrite(String name, String storePassword, String keyPassword) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(certs.clientStore)) {
            store.load(in, TestCerts.PASSWORD.toCharArray());
        }
        store.setKeyEntry("k", store.getKey("k", TestCerts.PASSWORD.toCharArray()), keyPassword.toCharArray(), store.getCertificateChain("k"));
        Path file = dir.resolve(name);
        try (OutputStream out = Files.newOutputStream(file)) {
            store.store(out, storePassword.toCharArray());
        }
        return file;
    }

    @Test
    void versionRanges() {
        assertEquals(List.of("TLSv1.2", "TLSv1.3"), TlsFactory.protocols(new TlsConfig(true, null, null, "TLSv1.2", null, true)));
        assertEquals(List.of("TLSv1.3"), TlsFactory.protocols(new TlsConfig(true, null, null, "TLSv1.3", "TLSv1.3", true)));
        assertThrows(TlsFactory.TlsConfigException.class, () -> TlsFactory.protocols(new TlsConfig(true, null, null, "TLSv1.3", "TLSv1.2", true)));
        assertEquals(null, TlsFactory.protocols(TlsConfig.DEFAULT));
    }

    @Test
    void httpsThroughAConnectTunnel() throws Exception {
        AtomicReference<String> connectLine = new AtomicReference<>();
        try (ServerSocket proxy = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> {
                try (Socket c = proxy.accept()) {
                    InputStream in = c.getInputStream();
                    StringBuilder head = new StringBuilder();
                    while (!head.toString().endsWith("\r\n\r\n")) {
                        head.append((char) in.read());
                    }
                    connectLine.set(head.toString());
                    try (Socket upstream = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                        OutputStream out = c.getOutputStream();
                        out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        Thread pump = Thread.ofVirtual().start(() -> {
                            try {
                                upstream.getInputStream().transferTo(out);
                            } catch (IOException ignored) {
                                // done
                            }
                        });
                        in.transferTo(upstream.getOutputStream());
                        pump.join(2000);
                    }
                } catch (Exception ignored) {
                    // test over
                }
            });
            TlsConfig config = new TlsConfig(true, List.of(certs.serverPem.toString()), null, null, null, true);
            WireRequest request = new WireRequest("GET", true, "localhost", server.port(), "/", List.of(new Header("Host", "localhost")), null);
            WireOptions options = WireOptions.defaults().withTls(factory.setup(config))
                    .withProxy(new ProxyConfig(ProxyConfig.Type.HTTP, "127.0.0.1", proxy.getLocalPort(), "u", "p", false));
            WireResponse r = client.execute(request, options, null);
            assertEquals(200, r.status());
            assertTrue(connectLine.get().startsWith("CONNECT localhost:" + server.port() + " HTTP/1.1\r\n"), connectLine.get());
            assertTrue(connectLine.get().contains("Proxy-Authorization: Basic dTpw"), connectLine.get());
            String sent = new String(r.requestHead(), StandardCharsets.UTF_8);
            assertTrue(sent.startsWith("CONNECT ") && sent.contains("\r\n\r\nGET / HTTP/1.1"), "the tunnel request is part of what was sent");
            r.body().close();
        }
    }

    @Test
    void cachedSetupsAreReused() {
        assertEquals(factory.setup(TlsConfig.DEFAULT), factory.setup(TlsConfig.DEFAULT));
        Map.of(); // keep imports tidy
    }
}
