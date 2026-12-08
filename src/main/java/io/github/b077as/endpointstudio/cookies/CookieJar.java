package io.github.b077as.endpointstudio.cookies;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The cookies of one workspace (RFC 6265 storage model). Sending picks the cookies whose domain, path and Secure flag match the request,
 * longest path first. Every change is reported to a listener so the store can persist it.
 */
public final class CookieJar {

    /** What happened to one Set-Cookie header. */
    public record Stored(String header, Cookie cookie, String rejected, boolean deleted) {}

    private final List<Cookie> cookies = new ArrayList<>();
    /** Creation times are kept strictly increasing, so cookies set in one response keep their header order. */
    private long lastCreated;
    private Consumer<List<Cookie>> onChange = c -> {};

    public CookieJar() {}

    public CookieJar(List<Cookie> initial) {
        cookies.addAll(initial);
        lastCreated = initial.stream().mapToLong(Cookie::created).max().orElse(0);
    }

    /** Called with the whole list after every change. */
    public synchronized void onChange(Consumer<List<Cookie>> listener) {
        this.onChange = listener;
    }

    /** Whether a request to this host counts as secure for cookies (https, or localhost / loopback which browsers trust too). */
    public static boolean secureContext(boolean https, String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return https || h.equals("localhost") || h.endsWith(".localhost") || h.equals("127.0.0.1") || h.equals("::1");
    }

    /** Stores the cookies of a response's Set-Cookie headers. */
    public List<Stored> store(List<String> setCookieHeaders, boolean https, String host, String path, long now) {
        List<Stored> results = new ArrayList<>();
        boolean secure = secureContext(https, host);
        synchronized (this) {
            for (String header : setCookieHeaders) {
                SetCookieParser.Outcome outcome = SetCookieParser.parse(header, secure, host, path, now);
                if (outcome.cookie() == null) {
                    results.add(new Stored(header, null, outcome.rejected(), false));
                    continue;
                }
                Cookie cookie = outcome.cookie();
                Cookie existing = cookies.stream().filter(c -> c.sameAs(cookie)).findFirst().orElse(null);
                if (existing != null) {
                    cookies.remove(existing);
                }
                if (cookie.expired(now)) {
                    results.add(new Stored(header, cookie, null, true));
                } else {
                    long created = existing != null ? existing.created() : Math.max(now, lastCreated + 1);
                    lastCreated = Math.max(lastCreated, created);
                    cookies.add(cookie.withCreated(created));
                    results.add(new Stored(header, cookie, null, false));
                }
            }
        }
        if (!setCookieHeaders.isEmpty()) {
            fireChange();
        }
        return results;
    }

    /** The cookies to send, in RFC order: longer paths first, then older first. Expired ones are dropped from the jar on the way. */
    public List<Cookie> forRequest(boolean https, String host, String path, long now) {
        String h = host.toLowerCase(Locale.ROOT);
        boolean secure = secureContext(https, host);
        String p = path == null || path.isEmpty() ? "/" : path;
        int q = p.indexOf('?');
        if (q >= 0) {
            p = p.substring(0, q);
        }
        List<Cookie> matching = new ArrayList<>();
        boolean removed;
        synchronized (this) {
            removed = cookies.removeIf(c -> c.expired(now));
            for (Cookie c : cookies) {
                boolean domainOk = c.hostOnly() ? h.equals(c.domain()) : domainMatches(h, c.domain());
                if (domainOk && pathMatches(p, c.path()) && (!c.secure() || secure)) {
                    matching.add(c);
                }
            }
        }
        if (removed) {
            fireChange();
        }
        matching.sort(Comparator.comparingInt((Cookie c) -> -c.path().length()).thenComparingLong(Cookie::created));
        return matching;
    }

    /** The Cookie header value for a request, or null when no cookie matches. */
    public String header(boolean https, String host, String path, long now) {
        List<Cookie> list = forRequest(https, host, path, now);
        if (list.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Cookie c : list) {
            if (!sb.isEmpty()) {
                sb.append("; ");
            }
            sb.append(c.name().isEmpty() ? c.value() : c.name() + "=" + c.value());
        }
        return sb.toString();
    }

    public synchronized List<Cookie> all() {
        return List.copyOf(cookies);
    }

    /** Adds or replaces a cookie by hand (the cookie manager). */
    public void put(Cookie cookie) {
        synchronized (this) {
            cookies.removeIf(c -> c.sameAs(cookie));
            cookies.add(cookie);
        }
        fireChange();
    }

    public void remove(String domain, String path, String name) {
        boolean changed;
        synchronized (this) {
            changed = cookies.removeIf(c -> c.domain().equals(domain) && c.path().equals(path) && c.name().equals(name));
        }
        if (changed) {
            fireChange();
        }
    }

    /** Removes every cookie of a domain, or all of them when domain is null. */
    public void clear(String domain) {
        synchronized (this) {
            if (domain == null) {
                cookies.clear();
            } else {
                cookies.removeIf(c -> c.domain().equals(domain));
            }
        }
        fireChange();
    }

    private void fireChange() {
        List<Cookie> snapshot;
        Consumer<List<Cookie>> listener;
        synchronized (this) {
            snapshot = List.copyOf(cookies);
            listener = onChange;
        }
        listener.accept(snapshot);
    }

    /** RFC 6265 §5.1.3. */
    static boolean domainMatches(String host, String domain) {
        if (host.equals(domain)) {
            return true;
        }
        return host.endsWith("." + domain) && !isIp(host);
    }

    /** RFC 6265 §5.1.4. */
    static boolean pathMatches(String requestPath, String cookiePath) {
        if (requestPath.equals(cookiePath)) {
            return true;
        }
        if (requestPath.startsWith(cookiePath)) {
            return cookiePath.endsWith("/") || requestPath.charAt(cookiePath.length()) == '/';
        }
        return false;
    }

    private static boolean isIp(String host) {
        return host.indexOf(':') >= 0 || host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }
}
