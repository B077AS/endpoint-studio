package io.github.b077as.endpointstudio.http.wire;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Idle keep-alive connections by key (scheme, host, port, proxy, TLS configuration). A connection idle longer than {@link #idleTimeout}
 * is closed instead of reused, because servers drop idle connections on their own schedule (often 5–60 s).
 */
final class ConnectionPool {

    private final Duration idleTimeout;
    private final int maxPerKey;
    private final Map<String, Deque<Connection>> idle = new HashMap<>();

    ConnectionPool(Duration idleTimeout, int maxPerKey) {
        this.idleTimeout = idleTimeout;
        this.maxPerKey = maxPerKey;
    }

    /** An idle connection for the key, or null. */
    synchronized Connection take(String key) {
        Deque<Connection> queue = idle.get(key);
        if (queue == null) {
            return null;
        }
        long now = System.nanoTime();
        Connection found = null;
        while (!queue.isEmpty()) {
            Connection c = queue.pollLast(); // most recently used first: least likely to have been dropped
            if (c.isOpen() && now - c.lastUsedNanos < idleTimeout.toNanos()) {
                found = c;
                break;
            }
            c.close();
        }
        if (queue.isEmpty()) {
            idle.remove(key);
        }
        if (found != null) {
            found.reused = true;
        }
        return found;
    }

    synchronized void put(Connection connection) {
        connection.lastUsedNanos = System.nanoTime();
        Deque<Connection> queue = idle.computeIfAbsent(connection.key, k -> new ArrayDeque<>());
        queue.addLast(connection);
        while (queue.size() > maxPerKey) {
            queue.pollFirst().close();
        }
    }

    /** Closes every idle connection (settings changed, or the app is closing). */
    synchronized void clear() {
        for (Deque<Connection> queue : idle.values()) {
            queue.forEach(Connection::close);
        }
        idle.clear();
    }

    /** Closes connections that have been idle too long. */
    synchronized void evictExpired() {
        long now = System.nanoTime();
        for (Iterator<Deque<Connection>> it = idle.values().iterator(); it.hasNext(); ) {
            Deque<Connection> queue = it.next();
            queue.removeIf(c -> {
                boolean expired = !c.isOpen() || now - c.lastUsedNanos >= idleTimeout.toNanos();
                if (expired) {
                    c.close();
                }
                return expired;
            });
            if (queue.isEmpty()) {
                it.remove();
            }
        }
    }

    synchronized int idleCount() {
        return idle.values().stream().mapToInt(Deque::size).sum();
    }
}
