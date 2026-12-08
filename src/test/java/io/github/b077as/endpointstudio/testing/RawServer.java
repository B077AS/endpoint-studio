package io.github.b077as.endpointstudio.testing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A tiny HTTP server for tests that answers with exactly the bytes a test gives it, so malformed and unusual responses can be produced
 * (bare LF, folded headers, wrong lengths, chunk extensions…). It parses each request well enough to hand it to the test (request line,
 * headers, body by Content-Length or chunked) and records the raw bytes it received.
 */
public final class RawServer implements AutoCloseable {

    /** A request as received. {@code raw} is every byte of it, head and body. */
    public record Request(String method, String target, String version, List<String[]> headers, byte[] body, byte[] raw, int connection) {

        public String header(String name) {
            for (String[] h : headers) {
                if (h[0].equalsIgnoreCase(name)) {
                    return h[1];
                }
            }
            return null;
        }

        public List<String> headerNames() {
            return headers.stream().map(h -> h[0]).toList();
        }

        public String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }

        public String rawText() {
            return new String(raw, StandardCharsets.UTF_8);
        }
    }

    /** Answers one request by writing to the socket; returns false to close the connection afterwards. */
    @FunctionalInterface
    public interface Handler {
        boolean handle(Request request, OutputStream out) throws IOException;
    }

    private final ServerSocket server;
    private final Thread acceptor;
    private final AtomicInteger connections = new AtomicInteger();
    private final BlockingQueue<Request> received = new LinkedBlockingQueue<>();
    private final List<Socket> open = Collections.synchronizedList(new ArrayList<>());
    private volatile Handler handler;

    public RawServer(Handler handler) throws IOException {
        this.handler = handler;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.acceptor = Thread.ofVirtual().start(this::acceptLoop);
    }

    /** Answers every request with this status, headers and body (keep-alive, Content-Length added). */
    public static RawServer simple(int status, String body, String... headers) throws IOException {
        return new RawServer((req, out) -> {
            StringBuilder sb = new StringBuilder("HTTP/1.1 " + status + " OK\r\n");
            for (int i = 0; i + 1 < headers.length; i += 2) {
                sb.append(headers[i]).append(": ").append(headers[i + 1]).append("\r\n");
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            sb.append("Content-Length: ").append(bytes.length).append("\r\n\r\n");
            out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.write(bytes);
            out.flush();
            return true;
        });
    }

    public void setHandler(Handler handler) {
        this.handler = handler;
    }

    public int port() {
        return server.getLocalPort();
    }

    public String url() {
        return "http://127.0.0.1:" + port();
    }

    public int connectionCount() {
        return connections.get();
    }

    /** The next request received, waiting up to 5 s. */
    public Request take() throws InterruptedException {
        Request r = received.poll(5, TimeUnit.SECONDS);
        if (r == null) {
            throw new AssertionError("No request arrived at the test server");
        }
        return r;
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                open.add(socket);
                int id = connections.incrementAndGet();
                Thread.ofVirtual().start(() -> serve(socket, id));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket socket, int id) {
        try (socket) {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (true) {
                Request request = read(in, id, out);
                if (request == null) {
                    return;
                }
                received.add(request);
                if (!handler.handle(request, out)) {
                    return;
                }
            }
        } catch (IOException ignored) {
            // the client went away
        }
    }

    private static Request read(InputStream in, int id, OutputStream out) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        String requestLine = line(in, raw);
        if (requestLine == null) {
            return null;
        }
        String[] parts = requestLine.split(" ", 3);
        List<String[]> headers = new ArrayList<>();
        String h;
        while ((h = line(in, raw)) != null && !h.isEmpty()) {
            int colon = h.indexOf(':');
            headers.add(new String[] {h.substring(0, colon), h.substring(colon + 1).trim()});
        }
        Map<String, String> lower = new LinkedHashMap<>();
        for (String[] header : headers) {
            lower.putIfAbsent(header[0].toLowerCase(Locale.ROOT), header[1]);
        }
        if ("100-continue".equalsIgnoreCase(lower.get("expect")) && lower.containsKey("x-test-no-continue")) {
            // the test wants to answer without letting the body come
            return new Request(parts[0], parts.length > 1 ? parts[1] : "", parts.length > 2 ? parts[2] : "", headers, new byte[0],
                    raw.toByteArray(), id);
        }
        if ("100-continue".equalsIgnoreCase(lower.get("expect")) && !lower.containsKey("x-test-silent")) {
            out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }
        byte[] body = new byte[0];
        if (lower.containsKey("transfer-encoding") && lower.get("transfer-encoding").toLowerCase(Locale.ROOT).contains("chunked")) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            while (true) {
                String size = line(in, raw);
                int n = Integer.parseInt(size.split(";")[0].trim(), 16);
                if (n == 0) {
                    while (true) {
                        String t = line(in, raw);
                        if (t == null || t.isEmpty()) {
                            break;
                        }
                    }
                    break;
                }
                byte[] chunk = in.readNBytes(n);
                raw.writeBytes(chunk);
                b.writeBytes(chunk);
                line(in, raw);
            }
            body = b.toByteArray();
        } else if (lower.containsKey("content-length")) {
            int n = Integer.parseInt(lower.get("content-length"));
            body = in.readNBytes(n);
            raw.writeBytes(body);
        }
        return new Request(parts[0], parts.length > 1 ? parts[1] : "", parts.length > 2 ? parts[2] : "", headers, body,
                raw.toByteArray(), id);
    }

    private static String line(InputStream in, ByteArrayOutputStream raw) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            raw.write(b);
            if (b == '\n') {
                int end = sb.length();
                if (end > 0 && sb.charAt(end - 1) == '\r') {
                    sb.setLength(end - 1);
                }
                return sb.toString();
            }
            sb.append((char) b);
        }
        return any ? sb.toString() : null;
    }

    /** Closes every open connection without closing the server (simulates a server dropping idle keep-alive connections). */
    public void dropConnections() {
        synchronized (open) {
            for (Socket s : open) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // fine
                }
            }
            open.clear();
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        dropConnections();
        acceptor.interrupt();
    }

    public static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }
}
