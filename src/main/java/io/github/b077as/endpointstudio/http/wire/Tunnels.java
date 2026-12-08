package io.github.b077as.endpointstudio.http.wire;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Proxy handshakes on an already connected socket: SOCKS5 (RFC 1928, username/password RFC 1929), SOCKS4/4a, and the HTTP CONNECT
 * tunnel (RFC 9110 §9.3.6). After a handshake the socket carries the target's bytes, so TLS can start on top of it.
 */
final class Tunnels {

    private Tunnels() {}

    /** What a CONNECT returned when the proxy refused, for the error message. */
    static final class ProxyRefused extends IOException {
        final int status;

        ProxyRefused(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // ---------------------------------------------------------------------------------------------------------- SOCKS5

    /**
     * @param name    the target host name, sent to the proxy when {@code address} is null (remote DNS)
     * @param address the resolved target, or null to let the proxy resolve {@code name}
     */
    static void socks5(Socket socket, ProxyConfig proxy, String name, InetAddress address, int port) throws IOException {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        boolean auth = proxy.hasCredentials();
        out.write(auth ? new byte[] {5, 2, 0, 2} : new byte[] {5, 1, 0});
        out.flush();
        int version = readByte(in);
        int method = readByte(in);
        if (version != 5) {
            throw new IOException("The proxy did not answer as a SOCKS5 proxy (version byte " + version + ")");
        }
        if (method == 0xFF) {
            throw new IOException("The SOCKS5 proxy accepts none of our authentication methods"
                    + (auth ? "" : " (it probably wants a username and password)"));
        }
        if (method == 2) {
            if (!auth) {
                throw new IOException("The SOCKS5 proxy asks for a username and password, but none are set");
            }
            byte[] user = proxy.username().getBytes(StandardCharsets.UTF_8);
            byte[] pass = (proxy.password() == null ? "" : proxy.password()).getBytes(StandardCharsets.UTF_8);
            if (user.length > 255 || pass.length > 255) {
                throw new IOException("SOCKS5 usernames and passwords are limited to 255 bytes");
            }
            byte[] msg = new byte[3 + user.length + pass.length];
            msg[0] = 1;
            msg[1] = (byte) user.length;
            System.arraycopy(user, 0, msg, 2, user.length);
            msg[2 + user.length] = (byte) pass.length;
            System.arraycopy(pass, 0, msg, 3 + user.length, pass.length);
            out.write(msg);
            out.flush();
            readByte(in);
            if (readByte(in) != 0) {
                throw new IOException("The SOCKS5 proxy refused the username or password");
            }
        } else if (method != 0) {
            throw new IOException("The SOCKS5 proxy chose an authentication method we do not support (" + method + ")");
        }

        List<Byte> req = new ArrayList<>(List.of((byte) 5, (byte) 1, (byte) 0));
        if (address == null) {
            byte[] host = name.getBytes(StandardCharsets.US_ASCII);
            if (host.length > 255) {
                throw new IOException("The host name is too long for SOCKS5");
            }
            req.add((byte) 3);
            req.add((byte) host.length);
            for (byte b : host) {
                req.add(b);
            }
        } else if (address instanceof Inet4Address) {
            req.add((byte) 1);
            for (byte b : address.getAddress()) {
                req.add(b);
            }
        } else {
            req.add((byte) 4);
            for (byte b : address.getAddress()) {
                req.add(b);
            }
        }
        req.add((byte) (port >> 8));
        req.add((byte) port);
        byte[] bytes = new byte[req.size()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = req.get(i);
        }
        out.write(bytes);
        out.flush();

        readByte(in); // version
        int reply = readByte(in);
        readByte(in); // reserved
        int type = readByte(in);
        int skip = switch (type) {
            case 1 -> 4;
            case 4 -> 16;
            case 3 -> readByte(in);
            default -> throw new IOException("The SOCKS5 proxy sent an address of unknown type " + type);
        };
        in.readNBytes(skip + 2);
        if (reply != 0) {
            throw new IOException("The SOCKS5 proxy could not connect to " + name + ":" + port + ": " + socks5Reply(reply));
        }
    }

    private static String socks5Reply(int code) {
        return switch (code) {
            case 1 -> "general failure";
            case 2 -> "connection not allowed by the proxy's rules";
            case 3 -> "network unreachable";
            case 4 -> "host unreachable";
            case 5 -> "connection refused";
            case 6 -> "TTL expired";
            case 7 -> "command not supported";
            case 8 -> "address type not supported";
            default -> "reply code " + code;
        };
    }

    // ---------------------------------------------------------------------------------------------------------- SOCKS4

    static void socks4(Socket socket, ProxyConfig proxy, String name, InetAddress address, int port) throws IOException {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        if (address != null && address instanceof Inet6Address) {
            throw new IOException("SOCKS4 cannot reach IPv6 addresses; use SOCKS5");
        }
        byte[] user = (proxy.hasCredentials() ? proxy.username() : "").getBytes(StandardCharsets.UTF_8);
        byte[] ip = address == null ? new byte[] {0, 0, 0, 1} : address.getAddress(); // 0.0.0.x asks for SOCKS4a
        byte[] host = address == null ? name.getBytes(StandardCharsets.US_ASCII) : new byte[0];
        byte[] msg = new byte[8 + user.length + 1 + (host.length > 0 ? host.length + 1 : 0)];
        msg[0] = 4;
        msg[1] = 1;
        msg[2] = (byte) (port >> 8);
        msg[3] = (byte) port;
        System.arraycopy(ip, 0, msg, 4, 4);
        System.arraycopy(user, 0, msg, 8, user.length);
        int at = 8 + user.length + 1;
        if (host.length > 0) {
            System.arraycopy(host, 0, msg, at, host.length);
        }
        out.write(msg);
        out.flush();
        readByte(in);
        int reply = readByte(in);
        in.readNBytes(6);
        if (reply != 90) {
            throw new IOException("The SOCKS4 proxy refused the connection to " + name + ":" + port + " (code " + reply + ")");
        }
    }

    // ---------------------------------------------------------------------------------------------------------- CONNECT

    /** Opens a tunnel through an HTTP proxy. Returns the exact bytes of the CONNECT request (for the "what was sent" view). */
    static byte[] httpConnect(Socket socket, ProxyConfig proxy, String authority) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("CONNECT ").append(authority).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(authority).append("\r\n");
        if (proxy.hasCredentials()) {
            head.append("Proxy-Authorization: ").append(basic(proxy)).append("\r\n");
        }
        head.append("\r\n");
        byte[] bytes = head.toString().getBytes(StandardCharsets.ISO_8859_1);
        OutputStream out = socket.getOutputStream();
        out.write(bytes);
        out.flush();

        // Read the proxy's answer byte by byte: nothing after the blank line may be consumed, it belongs to the TLS handshake.
        InputStream in = socket.getInputStream();
        String status = readLineUnbuffered(in);
        if (status == null) {
            throw new IOException("The proxy closed the connection without answering CONNECT");
        }
        int code = parseStatus(status);
        int contentLength = 0;
        String line;
        while ((line = readLineUnbuffered(in)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                try {
                    contentLength = Integer.parseInt(line.substring(colon + 1).trim());
                } catch (NumberFormatException ignored) {
                    // the answer is an error anyway
                }
            }
        }
        if (code / 100 != 2) {
            String body = contentLength > 0 && contentLength < 8192 ? new String(in.readNBytes(contentLength), StandardCharsets.UTF_8).trim() : "";
            String hint = code == 407 ? (proxy.hasCredentials() ? " (the proxy refused the username or password)" : " (the proxy wants a username and password)") : "";
            throw new ProxyRefused(code, "The proxy refused to open a tunnel to " + authority + ": " + status.trim() + hint
                    + (body.isEmpty() ? "" : " — " + abbreviate(body)));
        }
        return bytes;
    }

    static String basic(ProxyConfig proxy) {
        String pair = proxy.username() + ":" + (proxy.password() == null ? "" : proxy.password());
        return "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8));
    }

    private static int parseStatus(String line) throws IOException {
        String[] parts = line.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
            throw new IOException("The proxy did not answer CONNECT with HTTP: " + abbreviate(line));
        }
        try {
            return Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException e) {
            throw new IOException("The proxy sent an invalid status line: " + abbreviate(line), e);
        }
    }

    private static String readLineUnbuffered(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                int end = sb.length();
                if (end > 0 && sb.charAt(end - 1) == '\r') {
                    sb.setLength(end - 1);
                }
                return sb.toString();
            }
            sb.append((char) b);
            if (sb.length() > 16 * 1024) {
                throw new IOException("The proxy sent a line that is too long");
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) {
            throw new IOException("The proxy closed the connection during the handshake");
        }
        return b;
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
