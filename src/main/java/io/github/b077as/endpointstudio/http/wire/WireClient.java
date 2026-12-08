package io.github.b077as.endpointstudio.http.wire;

import io.github.b077as.endpointstudio.http.body.BodyStore;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Endpoint Studio's HTTP/1.1 client. It writes exactly the {@link WireRequest} it is given (no header is added, changed or reordered;
 * any method may carry a body) and reads the response the way RFC 9112 says, forgiving the quirks real servers have: bare LF line
 * endings, folded headers, missing reason phrases, chunk extensions and trailers, bodies delimited by the connection closing, 1xx
 * interim responses. Every phase is timed. Connections are kept alive and reused unless told otherwise.
 *
 * <p>Blocking I/O, meant to run on a virtual thread per request. Cancel from another thread with a {@link CancelToken}.
 */
public final class WireClient implements AutoCloseable {

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final int MAX_HEADERS = 1000;
    private static final int MAX_HEAD_BYTES = 1024 * 1024;

    private final ConnectionPool pool;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "wire-timeouts");
        t.setDaemon(true);
        return t;
    });

    public WireClient() {
        this(Duration.ofSeconds(30), 6);
    }

    public WireClient(Duration idleTimeout, int maxIdlePerHost) {
        this.pool = new ConnectionPool(idleTimeout, maxIdlePerHost);
        timer.scheduleWithFixedDelay(pool::evictExpired, 10, 10, TimeUnit.SECONDS);
    }

    /** Closes idle connections, e.g. after TLS or proxy settings changed. */
    public void clearPool() {
        pool.clear();
    }

    int idleConnections() {
        return pool.idleCount();
    }

    @Override
    public void close() {
        pool.clear();
        timer.shutdownNow();
    }

    /**
     * Sends a request and reads the whole response.
     *
     * @throws WireException with the phase that failed; the request may or may not have reached the server
     */
    public WireResponse execute(WireRequest request, WireOptions options, CancelToken cancel) throws WireException {
        CancelToken token = cancel == null ? CancelToken.none() : cancel;
        ScheduledFuture<?> deadline = null;
        if (options.totalTimeout() != null && !options.totalTimeout().isZero()) {
            long ms = options.totalTimeout().toMillis();
            deadline = timer.schedule(() -> token.cancel("timeout:" + ms), ms, TimeUnit.MILLISECONDS);
        }
        try {
            return executeWithRetry(request, options, token);
        } finally {
            if (deadline != null) {
                deadline.cancel(false);
            }
        }
    }

    private WireResponse executeWithRetry(WireRequest request, WireOptions options, CancelToken cancel) throws WireException {
        String key = poolKey(request, options);
        Connection pooled = options.reuseConnections() ? pool.take(key) : null;
        if (pooled != null) {
            Exchange first = new Exchange(request, options, cancel, new Timing.Recorder());
            try {
                return first.run(pooled);
            } catch (StaleConnection stale) {
                // The server had closed the idle connection: nothing of the response arrived, so try once on a new connection.
                pooled.close();
            }
        }
        Timing.Recorder recorder = new Timing.Recorder();
        Connection fresh = connect(request, options, cancel, recorder, key);
        try {
            return new Exchange(request, options, cancel, recorder).run(fresh);
        } catch (StaleConnection stale) {
            fresh.close();
            throw failure(WireException.Phase.RECEIVE, request, cancel, "The server closed the connection without sending a response",
                    stale.getCause());
        }
    }

    /** Thrown when a reused connection turns out to be dead before any response byte arrived. */
    private static final class StaleConnection extends Exception {
        StaleConnection(Throwable cause) {
            super(cause);
        }
    }

    private static String poolKey(WireRequest request, WireOptions options) {
        return request.scheme() + "://" + request.host().toLowerCase(Locale.ROOT) + ":" + request.port()
                + "|" + options.proxy().poolKey()
                + "|" + (request.secure() ? options.tls().key() : "")
                + "|" + options.resolve().getOrDefault(request.host().toLowerCase(Locale.ROOT), "");
    }

    // ------------------------------------------------------------------------------------------------------------ connecting

    private Connection connect(WireRequest request, WireOptions options, CancelToken cancel, Timing.Recorder recorder, String key)
            throws WireException {
        ProxyConfig proxy = options.proxy();
        int timeout = (int) Math.min(Integer.MAX_VALUE, options.connectTimeout().toMillis());
        Socket socket = null;
        byte[] tunnel = null;
        boolean absoluteForm = false;
        String proxyDescription = proxy.type() == ProxyConfig.Type.NONE ? null : proxy.toString();
        try {
            if (proxy.type() == ProxyConfig.Type.NONE) {
                List<InetAddress> addresses = resolve(request.host(), options, recorder, request, cancel);
                socket = connectAny(addresses, request.port(), timeout, recorder, request, cancel, WireException.Phase.CONNECT);
            } else {
                List<InetAddress> proxyAddresses = resolve(proxy.host(), options, recorder, request, cancel);
                socket = connectAny(proxyAddresses, proxy.port(), timeout, recorder, request, cancel, WireException.Phase.PROXY);
                long start = System.nanoTime();
                socket.setSoTimeout(timeout);
                try {
                    switch (proxy.type()) {
                        case HTTP -> {
                            if (request.secure()) {
                                tunnel = Tunnels.httpConnect(socket, proxy, request.host().indexOf(':') >= 0
                                        ? "[" + request.host() + "]:" + request.port() : request.host() + ":" + request.port());
                            } else {
                                absoluteForm = true;
                            }
                        }
                        case SOCKS5 -> {
                            InetAddress target = proxy.remoteDns() && !isIpLiteral(request.host()) ? null
                                    : resolve(request.host(), options, recorder, request, cancel).getFirst();
                            Tunnels.socks5(socket, proxy, request.host(), target, request.port());
                        }
                        case SOCKS4 -> {
                            InetAddress target = proxy.remoteDns() && !isIpLiteral(request.host()) ? null
                                    : resolve(request.host(), options, recorder, request, cancel).getFirst();
                            Tunnels.socks4(socket, proxy, request.host(), target, request.port());
                        }
                        case NONE -> { }
                    }
                } finally {
                    recorder.connect(System.nanoTime() - start);
                }
                socket.setSoTimeout(0);
            }

            WireResponse.TlsInfo tlsInfo = null;
            if (request.secure()) {
                long start = System.nanoTime();
                SSLSocket ssl = handshake(socket, request, options.tls(), timeout);
                recorder.tls(System.nanoTime() - start);
                socket = ssl;
                cancel.register(ssl);
                tlsInfo = tlsInfo(ssl.getSession());
            }
            return new Connection(key, socket, absoluteForm, tlsInfo, proxyDescription, tunnel);
        } catch (WireException e) {
            closeQuietly(socket);
            throw e;
        } catch (Tunnels.ProxyRefused e) {
            closeQuietly(socket);
            throw new WireException(WireException.Phase.PROXY, request.host(), request.port(), e.getMessage(), e);
        } catch (SSLException e) {
            closeQuietly(socket);
            throw failure(WireException.Phase.TLS, request, cancel, "TLS handshake with " + request.host() + " failed: " + rootMessage(e), e);
        } catch (IOException e) {
            closeQuietly(socket);
            WireException.Phase phase = proxy.type() == ProxyConfig.Type.NONE ? WireException.Phase.CONNECT : WireException.Phase.PROXY;
            throw failure(phase, request, cancel, e.getMessage(), e);
        }
    }

    private static List<InetAddress> resolve(String host, WireOptions options, Timing.Recorder recorder, WireRequest request,
                                             CancelToken cancel) throws WireException {
        String override = options.resolve().get(host.toLowerCase(Locale.ROOT));
        String name = override != null ? override : host;
        if (isIpLiteral(name)) {
            try {
                return List.of(InetAddress.getByName(name));
            } catch (UnknownHostException e) {
                throw new WireException(WireException.Phase.DNS, host, request.port(), "\"" + name + "\" is not a valid address", e);
            }
        }
        long start = System.nanoTime();
        try {
            InetAddress[] all = InetAddress.getAllByName(name);
            return List.of(all);
        } catch (UnknownHostException e) {
            throw failure(WireException.Phase.DNS, request, cancel, "Could not find the address of " + name, e);
        } finally {
            recorder.dns(System.nanoTime() - start);
        }
    }

    static boolean isIpLiteral(String host) {
        return host.indexOf(':') >= 0 || IPV4.matcher(host).matches();
    }

    private static Socket connectAny(List<InetAddress> addresses, int port, int timeout, Timing.Recorder recorder, WireRequest request,
                                     CancelToken cancel, WireException.Phase phase) throws WireException {
        IOException last = null;
        long start = System.nanoTime();
        try {
            for (InetAddress address : addresses) {
                Socket socket = new Socket();
                try {
                    cancel.register(socket);
                    socket.setTcpNoDelay(true);
                    socket.setKeepAlive(true);
                    socket.connect(new InetSocketAddress(address, port), timeout);
                    return socket;
                } catch (IOException e) {
                    closeQuietly(socket);
                    cancel.unregister(socket);
                    last = e;
                    if (cancel.isCancelled()) {
                        break;
                    }
                }
            }
        } finally {
            recorder.connect(System.nanoTime() - start);
        }
        String target = (phase == WireException.Phase.PROXY ? "the proxy at " : "") + addresses.getFirst().getHostAddress() + ":" + port;
        String why = last instanceof SocketTimeoutException ? "no answer within " + timeout + " ms"
                : last instanceof java.net.ConnectException ? "the connection was refused"
                : last == null ? "no address" : rootMessage(last);
        throw failure(phase, request, cancel, "Could not connect to " + target + ": " + why, last);
    }

    private static SSLSocket handshake(Socket socket, WireRequest request, TlsSetup tls, int timeout) throws IOException {
        SSLSocket ssl = (SSLSocket) tls.factory().createSocket(socket, request.host(), request.port(), true);
        SSLParameters params = ssl.getSSLParameters();
        List<SNIServerName> names = new ArrayList<>();
        if (tls.sni() && !isIpLiteral(request.host())) {
            try {
                names.add(new SNIHostName(request.host()));
            } catch (IllegalArgumentException notAValidSniName) {
                // e.g. a name with an underscore: send no SNI rather than fail
            }
        }
        params.setServerNames(names);
        if (tls.verifyHostname()) {
            params.setEndpointIdentificationAlgorithm("HTTPS");
        }
        params.setApplicationProtocols(new String[] {"http/1.1"});
        if (tls.protocols() != null && !tls.protocols().isEmpty()) {
            params.setProtocols(tls.protocols().toArray(String[]::new));
        }
        ssl.setSSLParameters(params);
        ssl.setSoTimeout(timeout);
        ssl.startHandshake();
        ssl.setSoTimeout(0);
        return ssl;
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
            // anonymous cipher: no chain
        }
        return new WireResponse.TlsInfo(session.getProtocol(), session.getCipherSuite(), List.copyOf(chain));
    }

    // ------------------------------------------------------------------------------------------------------------ one exchange

    /** One request and its response on one connection. */
    private final class Exchange {
        private final WireRequest request;
        private final WireOptions options;
        private final CancelToken cancel;
        private final Timing.Recorder recorder;
        private final List<WireResponse.Interim> interim = new ArrayList<>();
        private boolean responseStarted;

        Exchange(WireRequest request, WireOptions options, CancelToken cancel, Timing.Recorder recorder) {
            this.request = request;
            this.options = options;
            this.cancel = cancel;
            this.recorder = recorder;
        }

        WireResponse run(Connection connection) throws WireException, StaleConnection {
            try {
                cancel.register(connection.socket);
            } catch (IOException e) {
                throw failure(WireException.Phase.CANCELLED, request, cancel, "Cancelled", e);
            }
            boolean keep = false;
            BodyStore body = null;
            try {
                connection.in.onFirstByte(() -> {
                    responseStarted = true;
                    recorder.firstByte();
                });
                List<Header> headers = request.headers();
                String target = request.target();
                if (connection.absoluteForm) {
                    target = request.scheme() + "://" + request.authority() + (target.startsWith("/") ? target : "/" + target);
                    if (options.proxy().hasCredentials() && !Header.has(headers, "Proxy-Authorization")) {
                        headers = new ArrayList<>(headers);
                        headers.add(new Header("Proxy-Authorization", Tunnels.basic(options.proxy())));
                    }
                }
                byte[] head = head(request.method(), target, headers);
                BodySource source = request.body();
                long declared = contentLength(headers);
                boolean chunked = Header.hasToken(headers, "Transfer-Encoding", "chunked");
                boolean expectContinue = source != null && source.length() != 0 && Header.hasToken(headers, "Expect", "100-continue");

                recorder.sendStarted();
                Status finalStatus = null;
                long bodyWritten = 0;
                boolean bodySkipped = false;
                try {
                    connection.out.write(head);
                    if (expectContinue) {
                        connection.out.flush();
                        finalStatus = awaitContinue(connection);
                        bodySkipped = finalStatus != null;
                    }
                    if (source != null && !bodySkipped) {
                        bodyWritten = writeBody(connection.out, source, chunked);
                    }
                    connection.out.flush();
                } catch (IOException e) {
                    if (connection.reused && !responseStarted && !cancel.isCancelled()) {
                        throw new StaleConnection(e);
                    }
                    throw failure(WireException.Phase.SEND, request, cancel, "Sending the request failed: " + rootMessage(e), e);
                }
                recorder.sendFinished();
                // A declared length that does not match what was written leaves the connection in an unknown state.
                boolean lengthMismatch = !chunked && declared >= 0 && declared != bodyWritten;

                Status status;
                try {
                    status = finalStatus != null ? finalStatus : readFinalStatus(connection);
                } catch (EOFException e) {
                    if (connection.reused && !responseStarted && !cancel.isCancelled()) {
                        throw new StaleConnection(e);
                    }
                    throw failure(WireException.Phase.RECEIVE, request, cancel,
                            responseStarted ? "The connection closed in the middle of the response headers"
                                    : "The server closed the connection without sending a response", e);
                } catch (IOException e) {
                    if (connection.reused && !responseStarted && !cancel.isCancelled() && !(e instanceof InterruptedIOException)) {
                        throw new StaleConnection(e);
                    }
                    throw failure(WireException.Phase.RECEIVE, request, cancel, "Reading the response failed: " + rootMessage(e), e);
                }

                body = new BodyStore(options.memoryLimit());
                BodyResult result;
                List<Header> trailers = new ArrayList<>();
                long bodyStartCount = connection.in.count();
                try {
                    result = readBody(connection, status, body, trailers);
                } catch (IOException e) {
                    // what arrived so far is kept and shown, with the reason it is incomplete
                    if (cancel.isCancelled()) {
                        throw failure(WireException.Phase.RECEIVE, request, cancel, "Cancelled while reading the body", e);
                    }
                    result = new BodyResult(false, false, "The connection failed while reading the body: " + rootMessage(e));
                }
                long bodyWire = connection.in.count() - bodyStartCount;
                body.finish();
                recorder.finished();

                keep = options.reuseConnections() && result.reusable && !lengthMismatch && !bodySkipped
                        && persistent(status, headers) && !connection.in.hasBuffered();
                WireResponse.ConnectionInfo info = new WireResponse.ConnectionInfo(connection.remoteAddress(), connection.localAddress(),
                        connection.reused, connection.proxyDescription, connection.tls);
                byte[] sentHead = connection.tunnelRequest != null && !connection.reused ? concat(connection.tunnelRequest, head) : head;
                WireResponse response = new WireResponse(status.version, status.code, status.reason, status.headers, List.copyOf(interim),
                        List.copyOf(trailers), body, result.complete, result.note, status.headBytes, bodyWire, recorder.snapshot(), info,
                        sentHead, bodyWritten);
                body = null; // owned by the response now
                return response;
            } finally {
                cancel.unregister(connection.socket);
                if (body != null) {
                    body.close();
                }
                if (keep && !cancel.isCancelled()) {
                    pool.put(connection);
                } else {
                    connection.close();
                }
            }
        }

        /** Waits for 100 Continue. Returns null to go on sending the body, or the final status the server answered instead. */
        private Status awaitContinue(Connection connection) throws IOException {
            int wait = (int) Math.max(1, options.expectContinueTimeout().toMillis());
            connection.socket.setSoTimeout(wait);
            try {
                while (true) {
                    Status status = readStatus(connection);
                    if (status.code == 100) {
                        interim.add(new WireResponse.Interim(status.code, status.reason, status.headers));
                        return null;
                    }
                    if (status.code > 100 && status.code < 200 && status.code != 101) {
                        interim.add(new WireResponse.Interim(status.code, status.reason, status.headers));
                        continue;
                    }
                    return status;
                }
            } catch (SocketTimeoutException noAnswer) {
                return null; // RFC 9110 §10.1.1: send the body anyway after a while
            } finally {
                connection.socket.setSoTimeout(0);
            }
        }

        private Status readFinalStatus(Connection connection) throws IOException {
            while (true) {
                Status status = readStatus(connection);
                if (status.code >= 100 && status.code < 200 && status.code != 101) {
                    interim.add(new WireResponse.Interim(status.code, status.reason, status.headers));
                    continue;
                }
                return status;
            }
        }

        private Status readStatus(Connection connection) throws IOException {
            HttpInput in = connection.in;
            long startCount = in.count();
            String line = in.readLine();
            // tolerate empty lines before the status line (some servers send an extra CRLF after a body)
            int blanks = 0;
            while (line != null && line.isEmpty() && blanks++ < 8) {
                line = in.readLine();
            }
            if (line == null) {
                throw new EOFException("No response");
            }
            Status status = parseStatusLine(line);
            List<Header> headers = new ArrayList<>();
            String header;
            while ((header = in.readLine()) != null && !header.isEmpty()) {
                if ((header.charAt(0) == ' ' || header.charAt(0) == '\t') && !headers.isEmpty()) {
                    // obs-fold: a continuation of the previous header's value
                    Header last = headers.removeLast();
                    headers.add(new Header(last.name(), (last.value() + " " + header.strip()).strip()));
                    continue;
                }
                int colon = header.indexOf(':');
                if (colon <= 0) {
                    continue; // not a header; ignored like browsers do
                }
                headers.add(new Header(header.substring(0, colon).strip(), header.substring(colon + 1).strip()));
                if (headers.size() > MAX_HEADERS || in.count() - startCount > MAX_HEAD_BYTES) {
                    throw new IOException("The response headers are larger than " + MAX_HEAD_BYTES + " bytes");
                }
            }
            if (header == null) {
                throw new EOFException("The connection closed in the middle of the response headers");
            }
            return new Status(status.version, status.code, status.reason, List.copyOf(headers), in.count() - startCount);
        }

        private record BodyResult(boolean complete, boolean reusable, String note) {}

        private BodyResult readBody(Connection connection, Status status, BodyStore body, List<Header> trailers) throws IOException {
            if (request.isHead() || status.code == 204 || status.code == 304 || status.code == 101 || (status.code >= 100 && status.code < 200)) {
                return new BodyResult(true, status.code != 101, null);
            }
            if (request.method().equalsIgnoreCase("CONNECT") && status.code / 100 == 2) {
                return new BodyResult(true, false, null);
            }
            List<Header> headers = status.headers;
            if (Header.has(headers, "Transfer-Encoding")) {
                List<String> codings = new ArrayList<>();
                for (String v : Header.all(headers, "Transfer-Encoding")) {
                    for (String part : v.split(",")) {
                        if (!part.isBlank()) {
                            codings.add(part.trim().toLowerCase(Locale.ROOT));
                        }
                    }
                }
                if (!codings.isEmpty() && codings.getLast().equals("chunked")) {
                    return readChunked(connection.in, body, trailers);
                }
                return readUntilClose(connection.in, body, "The server used Transfer-Encoding " + String.join(", ", codings)
                        + " without chunked, so the body ends when the connection closes");
            }
            long length;
            try {
                length = parseContentLength(headers);
            } catch (IOException invalid) {
                return readUntilClose(connection.in, body, invalid.getMessage());
            }
            if (length >= 0) {
                return readFixed(connection.in, body, length);
            }
            return readUntilClose(connection.in, body, null);
        }

        private BodyResult readFixed(HttpInput in, BodyStore body, long length) throws IOException {
            byte[] buf = new byte[32 * 1024];
            long remaining = length;
            long limit = options.maxBodyBytes();
            long received = 0;
            ProgressTicker ticker = new ProgressTicker(length);
            while (remaining > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) {
                    return new BodyResult(false, false, "The connection closed after " + received + " of " + length + " bytes");
                }
                if (limit > 0 && received + n > limit) {
                    body.write(buf, 0, (int) (limit - received));
                    return new BodyResult(false, false, "The body was cut at " + limit + " bytes (the limit in Settings → Requests)");
                }
                body.write(buf, 0, n);
                received += n;
                remaining -= n;
                ticker.tick(received);
            }
            return new BodyResult(true, true, null);
        }

        private BodyResult readUntilClose(HttpInput in, BodyStore body, String note) throws IOException {
            byte[] buf = new byte[32 * 1024];
            long limit = options.maxBodyBytes();
            long received = 0;
            ProgressTicker ticker = new ProgressTicker(-1);
            int n;
            while ((n = in.read(buf, 0, buf.length)) >= 0) {
                if (limit > 0 && received + n > limit) {
                    body.write(buf, 0, (int) (limit - received));
                    return new BodyResult(false, false, "The body was cut at " + limit + " bytes (the limit in Settings → Requests)");
                }
                body.write(buf, 0, n);
                received += n;
                ticker.tick(received);
            }
            return new BodyResult(true, false, note);
        }

        private BodyResult readChunked(HttpInput in, BodyStore body, List<Header> trailers) throws IOException {
            byte[] buf = new byte[32 * 1024];
            long limit = options.maxBodyBytes();
            long received = 0;
            ProgressTicker ticker = new ProgressTicker(-1);
            while (true) {
                String line = in.readLine();
                if (line == null) {
                    return new BodyResult(false, false, "The connection closed before the last chunk (after " + received + " bytes)");
                }
                if (line.isBlank()) {
                    line = in.readLine(); // a stray empty line before a chunk size
                    if (line == null) {
                        return new BodyResult(false, false, "The connection closed before the last chunk (after " + received + " bytes)");
                    }
                }
                int semicolon = line.indexOf(';');
                String hex = (semicolon >= 0 ? line.substring(0, semicolon) : line).trim();
                long size;
                try {
                    size = Long.parseLong(hex, 16);
                    if (size < 0) {
                        throw new NumberFormatException();
                    }
                } catch (NumberFormatException e) {
                    return new BodyResult(false, false, "The server sent an invalid chunk size \"" + abbreviate(line) + "\" after "
                            + received + " bytes");
                }
                if (size == 0) {
                    String trailer;
                    while ((trailer = in.readLine()) != null && !trailer.isEmpty()) {
                        int colon = trailer.indexOf(':');
                        if (colon > 0) {
                            trailers.add(new Header(trailer.substring(0, colon).strip(), trailer.substring(colon + 1).strip()));
                        }
                    }
                    return new BodyResult(true, trailer != null, null);
                }
                long remaining = size;
                while (remaining > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                    if (n < 0) {
                        return new BodyResult(false, false, "The connection closed in the middle of a chunk (after " + received + " bytes)");
                    }
                    if (limit > 0 && received + n > limit) {
                        body.write(buf, 0, (int) (limit - received));
                        return new BodyResult(false, false, "The body was cut at " + limit + " bytes (the limit in Settings → Requests)");
                    }
                    body.write(buf, 0, n);
                    received += n;
                    remaining -= n;
                    ticker.tick(received);
                }
                String end = in.readLine(); // CRLF after the chunk data
                if (end == null) {
                    return new BodyResult(false, false, "The connection closed after a chunk (after " + received + " bytes)");
                }
                if (!end.isEmpty()) {
                    return new BodyResult(false, false, "A chunk was longer than its declared size " + size + " (after " + received + " bytes)");
                }
            }
        }

        /** Reports progress at most every 100 ms. */
        private final class ProgressTicker {
            private final long expected;
            private long lastNanos;

            ProgressTicker(long expected) {
                this.expected = expected;
            }

            void tick(long received) {
                if (options.progress() == null) {
                    return;
                }
                long now = System.nanoTime();
                if (now - lastNanos > 100_000_000L || received == expected) {
                    lastNanos = now;
                    options.progress().bytes(received, expected);
                }
            }
        }
    }

    /** The status line and headers of a response. */
    private record Status(String version, int code, String reason, List<Header> headers, long headBytes) {}

    static Status parseStatusLine(String line) throws IOException {
        // "HTTP/1.1 200 OK", "HTTP/1.1 200", "HTTP/1.0 404 Not Found", "HTTP/1.1 999 Custom"
        if (!line.startsWith("HTTP/")) {
            throw new IOException("The server did not answer with HTTP: \"" + abbreviate(line) + "\"");
        }
        int space = line.indexOf(' ');
        if (space < 0) {
            throw new IOException("Invalid status line: \"" + abbreviate(line) + "\"");
        }
        String version = line.substring(0, space);
        String rest = line.substring(space + 1).stripLeading();
        int space2 = rest.indexOf(' ');
        String codeText = space2 < 0 ? rest.strip() : rest.substring(0, space2);
        String reason = space2 < 0 ? "" : rest.substring(space2 + 1);
        int code;
        try {
            code = Integer.parseInt(codeText);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid status code in \"" + abbreviate(line) + "\"", e);
        }
        if (code < 100 || code > 999) {
            throw new IOException("Status code out of range in \"" + abbreviate(line) + "\"");
        }
        return new Status(version, code, reason, List.of(), 0);
    }

    // ------------------------------------------------------------------------------------------------------------ writing

    static byte[] head(String method, String target, List<Header> headers) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(method).append(' ').append(target).append(" HTTP/1.1\r\n");
        for (Header h : headers) {
            sb.append(h.name()).append(": ").append(h.value()).append("\r\n");
        }
        sb.append("\r\n");
        // header values may hold non-ASCII text: sent as UTF-8, which is what servers that accept it expect
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static long writeBody(OutputStream out, BodySource source, boolean chunked) throws IOException {
        long written = 0;
        try (InputStream in = source.open()) {
            byte[] buf = new byte[32 * 1024];
            OutputStream target = chunked ? new ChunkedOutputStream(out) : out;
            int n;
            while ((n = in.read(buf)) >= 0) {
                target.write(buf, 0, n);
                written += n;
            }
            if (target instanceof ChunkedOutputStream c) {
                c.finish();
            }
        }
        return written;
    }

    private static long contentLength(List<Header> headers) {
        try {
            return parseContentLength(headers);
        } catch (IOException e) {
            return -1;
        }
    }

    /** -1 when absent. Several equal values ("5, 5" or two headers) count as one; different ones are an error (RFC 9112 §6.3). */
    static long parseContentLength(List<Header> headers) throws IOException {
        long value = -1;
        for (String v : Header.all(headers, "Content-Length")) {
            for (String part : v.split(",")) {
                String p = part.trim();
                if (p.isEmpty()) {
                    continue;
                }
                long n;
                try {
                    n = Long.parseLong(p);
                } catch (NumberFormatException e) {
                    throw new IOException("The server sent an invalid Content-Length \"" + abbreviate(v) + "\"; the body was read until the connection closed");
                }
                if (n < 0 || (value >= 0 && n != value)) {
                    throw new IOException("The server sent conflicting Content-Length values; the body was read until the connection closed");
                }
                value = n;
            }
        }
        return value;
    }

    private static boolean persistent(Status status, List<Header> requestHeaders) {
        if (Header.hasToken(requestHeaders, "Connection", "close") || Header.hasToken(status.headers, "Connection", "close")) {
            return false;
        }
        if (status.version.equals("HTTP/1.0")) {
            return Header.hasToken(status.headers, "Connection", "keep-alive");
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------------------ helpers

    private static WireException failure(WireException.Phase phase, WireRequest request, CancelToken cancel, String message, Throwable cause) {
        if (cancel.isCancelled()) {
            String reason = cancel.reason();
            if (reason.startsWith("timeout:")) {
                return new WireException(WireException.Phase.TIMEOUT, request.host(), request.port(),
                        "No complete response within " + reason.substring(8) + " ms (the request timeout)", cause);
            }
            return new WireException(WireException.Phase.CANCELLED, request.host(), request.port(), reason, cause);
        }
        return new WireException(phase, request.host(), request.port(), message == null ? String.valueOf(cause) : message, cause);
    }

    static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String m = t.getMessage();
        return m == null || m.isBlank() ? t.getClass().getSimpleName() : m;
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // nothing to do
            }
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(a.length + b.length);
        out.writeBytes(a);
        out.writeBytes(b);
        return out.toByteArray();
    }

    private static String abbreviate(String s) {
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }
}
