package io.github.b077as.endpointstudio.testing;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

/**
 * Certificates for TLS tests, made with the JDK's keytool into a temporary folder: a server certificate for localhost/127.0.0.1, one for
 * another name, and a client certificate. Also a small HTTPS server.
 */
public final class TestCerts {

    public static final String PASSWORD = "changeit";

    public final Path dir;
    /** PKCS#12 with the server key, certificate for localhost and 127.0.0.1. */
    public final Path serverStore;
    /** PEM of the server certificate (to trust it as an extra CA). */
    public final Path serverPem;
    /** PKCS#12 for a server certificate issued to other.test (host name mismatch). */
    public final Path otherStore;
    public final Path otherPem;
    /** PKCS#12 with a client key and certificate. */
    public final Path clientStore;
    public final Path clientPem;

    private TestCerts(Path dir) throws IOException, InterruptedException {
        this.dir = dir;
        serverStore = dir.resolve("server.p12");
        serverPem = dir.resolve("server.pem");
        otherStore = dir.resolve("other.p12");
        otherPem = dir.resolve("other.pem");
        clientStore = dir.resolve("client.p12");
        clientPem = dir.resolve("client.pem");
        keypair(serverStore, "CN=localhost", "SAN=dns:localhost,ip:127.0.0.1");
        export(serverStore, serverPem);
        keypair(otherStore, "CN=other.test", "SAN=dns:other.test");
        export(otherStore, otherPem);
        keypair(clientStore, "CN=Test Client", null);
        export(clientStore, clientPem);
    }

    public static TestCerts create(Path dir) throws IOException, InterruptedException {
        return new TestCerts(dir);
    }

    private static void keypair(Path store, String dname, String san) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of(keytool(), "-genkeypair", "-alias", "k", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", dname, "-validity", "30", "-storetype", "PKCS12", "-keystore", store.toString(),
                "-storepass", PASSWORD, "-keypass", PASSWORD));
        if (san != null) {
            cmd.add("-ext");
            cmd.add(san);
        }
        run(cmd);
    }

    private static void export(Path store, Path pem) throws IOException, InterruptedException {
        run(List.of(keytool(), "-exportcert", "-rfc", "-alias", "k", "-keystore", store.toString(), "-storepass", PASSWORD,
                "-file", pem.toString()));
    }

    private static String keytool() {
        Path home = Path.of(System.getProperty("java.home"));
        Path exe = home.resolve("bin").resolve(System.getProperty("os.name").toLowerCase().contains("win") ? "keytool.exe" : "keytool");
        return exe.toString();
    }

    private static void run(List<String> cmd) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0) {
            throw new IOException("keytool failed: " + out);
        }
    }

    /** An HTTPS server answering every request with 200 and a fixed body. */
    public static final class TlsServer implements AutoCloseable {
        private final SSLServerSocket server;
        public volatile String lastClientSubject;

        public TlsServer(Path keyStore, Path trustClientsFrom) throws Exception {
            KeyStore ks = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(keyStore)) {
                ks.load(in, PASSWORD.toCharArray());
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, PASSWORD.toCharArray());
            SSLContext context = SSLContext.getInstance("TLS");
            javax.net.ssl.TrustManager[] trust = null;
            if (trustClientsFrom != null) {
                KeyStore ts = KeyStore.getInstance("PKCS12");
                ts.load(null, null);
                try (InputStream in = Files.newInputStream(trustClientsFrom)) {
                    ts.setCertificateEntry("client", java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(in));
                }
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init(ts);
                trust = tmf.getTrustManagers();
            }
            context.init(kmf.getKeyManagers(), trust, null);
            server = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(0, 10, InetAddress.getLoopbackAddress());
            server.setNeedClientAuth(trustClientsFrom != null);
            Thread.ofVirtual().start(this::loop);
        }

        public int port() {
            return server.getLocalPort();
        }

        private void loop() {
            while (!server.isClosed()) {
                try {
                    SSLSocket s = (SSLSocket) server.accept();
                    Thread.ofVirtual().start(() -> serve(s));
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void serve(SSLSocket s) {
            try (s) {
                s.startHandshake();
                try {
                    lastClientSubject = ((java.security.cert.X509Certificate) s.getSession().getPeerCertificates()[0])
                            .getSubjectX500Principal().getName();
                } catch (javax.net.ssl.SSLPeerUnverifiedException none) {
                    lastClientSubject = null;
                }
                InputStream in = s.getInputStream();
                // read until the end of the request head
                int state = 0;
                int b;
                while (state < 4 && (b = in.read()) != -1) {
                    state = (b == '\r' && (state == 0 || state == 2)) || (b == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
                }
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 6\r\nConnection: close\r\n\r\nsecure".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException ignored) {
                // handshake failures are what some tests want
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }
}
