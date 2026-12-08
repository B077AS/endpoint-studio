package io.github.b077as.endpointstudio.http.h2;

import io.github.b077as.endpointstudio.http.body.BodyStore;
import io.github.b077as.endpointstudio.http.wire.BodySource;
import io.github.b077as.endpointstudio.http.wire.CancelToken;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.http.wire.ProxyConfig;
import io.github.b077as.endpointstudio.http.wire.Timing;
import io.github.b077as.endpointstudio.http.wire.WireException;
import io.github.b077as.endpointstudio.http.wire.WireOptions;
import io.github.b077as.endpointstudio.http.wire.WireRequest;
import io.github.b077as.endpointstudio.http.wire.WireResponse;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.Authenticator;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

/**
 * HTTP/2 through the JDK's {@code HttpClient} (ALPN over TLS, h2c upgrade over plain http). It gives fewer guarantees than our own
 * HTTP/1.1 client: headers are lower case (an HTTP/2 rule), connection-specific headers are dropped (also a rule), and only total time,
 * time to first byte and download are measured. The server may still answer with HTTP/1.1; the response says which version was used.
 *
 * <p>Restricted headers (Host, Content-Length, Expect…) need {@code -Djdk.httpclient.allowRestrictedHeaders} at start-up, which
 * {@code App.main} sets before anything loads the HTTP client.
 */
public final class Http2Client implements AutoCloseable {

    /** Not allowed in HTTP/2 (RFC 9113 §8.2.2) or computed by the client itself. */
    private static final Set<String> DROPPED = Set.of("connection", "keep-alive", "proxy-connection", "transfer-encoding", "upgrade",
            "host", "content-length", "te");

    private final Map<String, HttpClient> clients = new ConcurrentHashMap<>();

    /** Headers that were left out of an HTTP/2 request, for a warning. */
    public static List<String> droppedHeaders(List<Header> headers) {
        List<String> list = new ArrayList<>();
        for (Header h : headers) {
            String name = h.name().toLowerCase(Locale.ROOT);
            if (DROPPED.contains(name) && !name.equals("host") && !name.equals("content-length")
                    && !(name.equals("te") && h.value().trim().equalsIgnoreCase("trailers"))) {
                list.add(h.name());
            }
        }
        return list;
    }

    public WireResponse execute(WireRequest request, WireOptions options, CancelToken cancel) throws WireException {
        if (options.proxy().type() == ProxyConfig.Type.SOCKS4 || options.proxy().type() == ProxyConfig.Type.SOCKS5) {
            throw new WireException(WireException.Phase.PROXY, request.host(), request.port(),
                    "HTTP/2 cannot go through a SOCKS proxy here; switch the request to HTTP/1.1", null);
        }
        HttpClient client = client(options);
        URI uri;
        try {
            String host = options.resolve().getOrDefault(request.host().toLowerCase(Locale.ROOT), request.host());
            String h = host.indexOf(':') >= 0 ? "[" + host + "]" : host;
            uri = new URI(request.scheme() + "://" + h + ":" + request.port() + request.target());
        } catch (Exception e) {
            throw new WireException(WireException.Phase.SEND, request.host(), request.port(), "The URL cannot be used with HTTP/2: " + e.getMessage(), e);
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).version(HttpClient.Version.HTTP_2);
        if (options.totalTimeout() != null && !options.totalTimeout().isZero()) {
            builder.timeout(options.totalTimeout());
        }
        StringBuilder sent = new StringBuilder();
        sent.append(":method: ").append(request.method()).append("\r\n");
        sent.append(":scheme: ").append(request.scheme()).append("\r\n");
        sent.append(":authority: ").append(Header.first(request.headers(), "Host").orElse(request.authority())).append("\r\n");
        sent.append(":path: ").append(request.target()).append("\r\n");
        for (Header header : request.headers()) {
            String name = header.name().toLowerCase(Locale.ROOT);
            if (DROPPED.contains(name) && !(name.equals("te") && header.value().trim().equalsIgnoreCase("trailers"))) {
                continue;
            }
            try {
                builder.header(header.name(), header.value());
            } catch (IllegalArgumentException e) {
                throw new WireException(WireException.Phase.SEND, request.host(), request.port(),
                        "The header " + header.name() + " cannot be sent over HTTP/2: " + e.getMessage(), e);
            }
            sent.append(name).append(": ").append(header.value()).append("\r\n");
        }
        sent.append("\r\n");
        BodySource body = request.body();
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody() : publisher(body);
        builder.method(request.method(), publisher);

        long start = System.nanoTime();
        CompletableFuture<HttpResponse<InputStream>> future = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> response;
        AutoCloseableHandle handle = new AutoCloseableHandle(future);
        try {
            cancelRegister(cancel, handle);
            response = future.get();
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new WireException(WireException.Phase.CANCELLED, request.host(), request.port(), "Cancelled", e);
        } catch (CancellationException e) {
            throw new WireException(WireException.Phase.CANCELLED, request.host(), request.port(), cancel.reason(), e);
        } catch (ExecutionException e) {
            throw translate(e.getCause(), request, cancel);
        }
        long headersAt = System.nanoTime();

        BodyStore store = new BodyStore(options.memoryLimit());
        boolean complete = true;
        String note = null;
        long received = 0;
        try (InputStream in = response.body()) {
            handle.stream = in;
            byte[] buf = new byte[32 * 1024];
            int n;
            long limit = options.maxBodyBytes();
            while ((n = in.read(buf)) >= 0) {
                if (limit > 0 && received + n > limit) {
                    store.write(buf, 0, (int) (limit - received));
                    complete = false;
                    note = "The body was cut at " + limit + " bytes (the limit in Settings → Requests)";
                    break;
                }
                store.write(buf, 0, n);
                received += n;
                if (options.progress() != null) {
                    options.progress().bytes(received, response.headers().firstValueAsLong("content-length").orElse(-1));
                }
            }
        } catch (IOException e) {
            if (cancel.isCancelled()) {
                store.close();
                throw translate(e, request, cancel);
            }
            complete = false;
            note = "The connection failed while reading the body: " + e.getMessage();
        } finally {
            cancel.unregisterQuietly(handle);
        }
        store.finish();
        long end = System.nanoTime();

        List<Header> headers = new ArrayList<>();
        response.headers().map().forEach((name, values) -> {
            if (!name.startsWith(":")) {
                values.forEach(v -> headers.add(new Header(name, v)));
            }
        });
        String version = response.version() == HttpClient.Version.HTTP_2 ? "HTTP/2" : "HTTP/1.1";
        Timing timing = new Timing(0, 0, 0, 0, (headersAt - start) / 1000, (end - headersAt) / 1000, (end - start) / 1000);
        WireResponse.TlsInfo tls = response.sslSession().map(Http2Client::tlsInfo).orElse(null);
        WireResponse.ConnectionInfo info = new WireResponse.ConnectionInfo(uri.getHost() + ":" + uri.getPort(), "", false,
                options.proxy().type() == ProxyConfig.Type.NONE ? null : options.proxy().toString(), tls);
        long bodyBytes = 0;
        try {
            bodyBytes = body == null ? 0 : Math.max(0, body.length());
        } catch (RuntimeException ignored) {
            // unknown
        }
        return new WireResponse(version, response.statusCode(), "", List.copyOf(headers), List.of(), List.of(), store, complete, note,
                0, store.size(), timing, info, sent.toString().getBytes(StandardCharsets.UTF_8), bodyBytes);
    }

    private static void cancelRegister(CancelToken cancel, AutoCloseableHandle handle) {
        cancel.registerQuietly(handle);
    }

    /** Lets a CancelToken stop the exchange: cancels the future and closes the body stream. */
    private static final class AutoCloseableHandle implements java.io.Closeable {
        private final CompletableFuture<?> future;
        volatile InputStream stream;

        AutoCloseableHandle(CompletableFuture<?> future) {
            this.future = future;
        }

        @Override
        public void close() throws IOException {
            future.cancel(true);
            InputStream s = stream;
            if (s != null) {
                s.close();
            }
        }
    }

    private static HttpRequest.BodyPublisher publisher(BodySource body) {
        long length = body.length();
        if (length == 0) {
            return HttpRequest.BodyPublishers.noBody();
        }
        HttpRequest.BodyPublisher stream = HttpRequest.BodyPublishers.ofInputStream(() -> {
            try {
                return body.open();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        return length > 0 ? HttpRequest.BodyPublishers.fromPublisher(stream, length) : stream;
    }

    private HttpClient client(WireOptions options) {
        String key = options.tls().key() + "|" + options.proxy() + "|" + java.util.Objects.hashCode(options.proxy().password())
                + "|" + options.connectTimeout().toMillis();
        return clients.computeIfAbsent(key, k -> {
            SSLParameters params = options.tls().context().getDefaultSSLParameters();
            if (options.tls().protocols() != null) {
                params.setProtocols(options.tls().protocols().toArray(String[]::new));
            }
            HttpClient.Builder b = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_2)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(options.connectTimeout())
                    .sslContext(options.tls().context())
                    .sslParameters(params);
            ProxyConfig proxy = options.proxy();
            if (proxy.type() == ProxyConfig.Type.HTTP) {
                b.proxy(ProxySelector.of(new InetSocketAddress(proxy.host(), proxy.port())));
                if (proxy.hasCredentials()) {
                    b.authenticator(new Authenticator() {
                        @Override
                        protected PasswordAuthentication getPasswordAuthentication() {
                            return getRequestorType() == RequestorType.PROXY
                                    ? new PasswordAuthentication(proxy.username(), (proxy.password() == null ? "" : proxy.password()).toCharArray())
                                    : null;
                        }
                    });
                }
            } else {
                b.proxy(HttpClient.Builder.NO_PROXY);
            }
            return b.build();
        });
    }

    private static WireException translate(Throwable e, WireRequest request, CancelToken cancel) {
        if (cancel.isCancelled()) {
            return new WireException(cancel.reason().startsWith("timeout:") ? WireException.Phase.TIMEOUT : WireException.Phase.CANCELLED,
                    request.host(), request.port(), cancel.reason(), e);
        }
        if (e instanceof HttpConnectTimeoutException) {
            return new WireException(WireException.Phase.CONNECT, request.host(), request.port(), "Could not connect to " + request.host()
                    + ":" + request.port() + ": no answer in time", e);
        }
        if (e instanceof HttpTimeoutException) {
            return new WireException(WireException.Phase.TIMEOUT, request.host(), request.port(), "No complete response within the request timeout", e);
        }
        if (e instanceof ConnectException) {
            return new WireException(WireException.Phase.CONNECT, request.host(), request.port(), "Could not connect to " + request.host()
                    + ":" + request.port() + ": " + (e.getMessage() == null ? "the connection was refused" : e.getMessage()), e);
        }
        if (e instanceof SSLHandshakeException) {
            return new WireException(WireException.Phase.TLS, request.host(), request.port(), "TLS handshake with " + request.host()
                    + " failed: " + e.getMessage(), e);
        }
        if (e instanceof java.nio.channels.UnresolvedAddressException || e instanceof java.net.UnknownHostException) {
            return new WireException(WireException.Phase.DNS, request.host(), request.port(), "Could not find the address of " + request.host(), e);
        }
        return new WireException(WireException.Phase.RECEIVE, request.host(), request.port(), String.valueOf(e.getMessage()), e);
    }

    private static WireResponse.TlsInfo tlsInfo(SSLSession session) {
        List<X509Certificate> chain = new ArrayList<>();
        try {
            for (Certificate c : session.getPeerCertificates()) {
                if (c instanceof X509Certificate x) {
                    chain.add(x);
                }
            }
        } catch (javax.net.ssl.SSLPeerUnverifiedException ignored) {
            // no chain
        }
        return new WireResponse.TlsInfo(session.getProtocol(), session.getCipherSuite(), List.copyOf(chain));
    }

    @Override
    public void close() {
        clients.values().forEach(HttpClient::close);
        clients.clear();
    }

}
