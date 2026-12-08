package io.github.b077as.endpointstudio.http.wire;

/**
 * How long each phase of one exchange took, in microseconds. A phase that did not happen (DNS for an IP address, TLS for http, all
 * of them on a reused connection) is 0.
 *
 * @param dns      name resolution
 * @param connect  TCP connect, plus the proxy handshake (SOCKS or CONNECT) when there is one
 * @param tls      TLS handshake
 * @param send     writing the request head and body
 * @param waiting  from the end of sending to the first byte of the response (time to first byte)
 * @param download from the first byte to the last byte of the body
 * @param total    start to end
 */
public record Timing(long dns, long connect, long tls, long send, long waiting, long download, long total) {

    public static final Timing ZERO = new Timing(0, 0, 0, 0, 0, 0, 0);

    /** Collects instants (from {@link System#nanoTime()}) while an exchange runs. Not thread-safe: one exchange, one thread. */
    static final class Recorder {
        private final long start = System.nanoTime();
        private long dnsNanos;
        private long connectNanos;
        private long tlsNanos;
        private long sendStart;
        private long sendEnd;
        private long firstByte;
        private long end;

        void dns(long nanos) {
            dnsNanos += nanos;
        }

        void connect(long nanos) {
            connectNanos += nanos;
        }

        void tls(long nanos) {
            tlsNanos += nanos;
        }

        void sendStarted() {
            sendStart = System.nanoTime();
        }

        void sendFinished() {
            sendEnd = System.nanoTime();
        }

        void firstByte() {
            if (firstByte == 0) {
                firstByte = System.nanoTime();
            }
        }

        void finished() {
            end = System.nanoTime();
        }

        Timing snapshot() {
            long now = end != 0 ? end : System.nanoTime();
            long sent = sendEnd != 0 ? sendEnd : (sendStart != 0 ? now : 0);
            long send = sendStart == 0 ? 0 : sent - sendStart;
            long wait = sendEnd == 0 || firstByte == 0 ? 0 : Math.max(0, firstByte - sendEnd);
            long download = firstByte == 0 ? 0 : now - firstByte;
            return new Timing(micros(dnsNanos), micros(connectNanos), micros(tlsNanos), micros(send), micros(wait), micros(download),
                    micros(now - start));
        }

        private static long micros(long nanos) {
            return Math.max(0, nanos / 1_000);
        }
    }
}
