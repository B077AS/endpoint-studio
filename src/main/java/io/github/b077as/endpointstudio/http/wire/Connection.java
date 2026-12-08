package io.github.b077as.endpointstudio.http.wire;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

/** One open connection to a target (directly, through a tunnel, or to a plain-HTTP proxy), with its buffered streams. */
final class Connection implements Closeable {

    final String key;
    final Socket socket;
    final HttpInput in;
    final OutputStream out;
    /** Plain HTTP through an HTTP proxy: requests use the absolute-form target and carry Proxy-Authorization. */
    final boolean absoluteForm;
    final WireResponse.TlsInfo tls;
    final String proxyDescription;
    /** The CONNECT request that opened the tunnel, shown in "what was sent"; null without a tunnel. */
    final byte[] tunnelRequest;
    long lastUsedNanos = System.nanoTime();
    boolean reused;

    Connection(String key, Socket socket, boolean absoluteForm, WireResponse.TlsInfo tls, String proxyDescription, byte[] tunnelRequest)
            throws IOException {
        this.key = key;
        this.socket = socket;
        this.in = new HttpInput(socket.getInputStream());
        this.out = new BufferedOutputStream(socket.getOutputStream(), 16 * 1024);
        this.absoluteForm = absoluteForm;
        this.tls = tls;
        this.proxyDescription = proxyDescription;
        this.tunnelRequest = tunnelRequest;
    }

    String remoteAddress() {
        var address = socket.getRemoteSocketAddress();
        return address == null ? "" : address.toString().replaceFirst("^[^/]*/", "");
    }

    String localAddress() {
        var address = socket.getLocalSocketAddress();
        return address == null ? "" : address.toString().replaceFirst("^[^/]*/", "");
    }

    boolean isOpen() {
        return !socket.isClosed() && !socket.isInputShutdown() && !socket.isOutputShutdown();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // already gone
        }
    }
}
