package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.auth.AuthException;
import io.github.b077as.endpointstudio.auth.AwsSigV4;
import io.github.b077as.endpointstudio.auth.DigestAuth;
import io.github.b077as.endpointstudio.auth.OAuth1;
import io.github.b077as.endpointstudio.auth.OAuth2;
import io.github.b077as.endpointstudio.auth.SimpleAuth;
import io.github.b077as.endpointstudio.checks.CheckEvaluator;
import io.github.b077as.endpointstudio.checks.ResponseView;
import io.github.b077as.endpointstudio.cookies.CookieJar;
import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.body.BodyEncoder;
import io.github.b077as.endpointstudio.http.body.BodyStore;
import io.github.b077as.endpointstudio.http.body.Charsets;
import io.github.b077as.endpointstudio.http.body.ContentDecoder;
import io.github.b077as.endpointstudio.http.body.MediaType;
import io.github.b077as.endpointstudio.http.body.MimeTypes;
import io.github.b077as.endpointstudio.http.h2.Http2Client;
import io.github.b077as.endpointstudio.http.tls.CertificateInfo;
import io.github.b077as.endpointstudio.http.tls.TlsConfig;
import io.github.b077as.endpointstudio.http.tls.TlsFactory;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.http.wire.BodySource;
import io.github.b077as.endpointstudio.http.wire.CancelToken;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.http.wire.ProxyConfig;
import io.github.b077as.endpointstudio.http.wire.Timing;
import io.github.b077as.endpointstudio.http.wire.WireClient;
import io.github.b077as.endpointstudio.http.wire.WireException;
import io.github.b077as.endpointstudio.http.wire.WireOptions;
import io.github.b077as.endpointstudio.http.wire.WireResponse;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSettings;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.soap.SoapRequests;
import io.github.b077as.endpointstudio.vars.DynamicVariables;
import io.github.b077as.endpointstudio.vars.VariableResolver;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends one request the way docs/architecture.md describes ("The send pipeline"): inherit auth and headers from folders and the
 * collection, resolve variables, build the URL and body, add automatic headers and cookies, apply auth, send (HTTP/1.1 on our client,
 * HTTP/2 on the JDK's), follow redirects, answer Digest challenges, decode the body, store cookies, and run checks and captures.
 *
 * <p>Thread-safe; each call runs on the caller's (virtual) thread.
 */
public final class RequestExecutor implements AutoCloseable {

    /** Text bodies are sent to the page up to this many characters; the rest is fetched on demand. */
    public static final int TEXT_PREVIEW_CHARS = 2 * 1024 * 1024;
    /** Checks and captures read text bodies up to this many bytes. */
    private static final int CHECK_BYTES = 16 * 1024 * 1024;
    private static final Pattern PATH_VAR = Pattern.compile("(?<=/):([A-Za-z_][A-Za-z0-9_\\-]*)");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** One send. */
    public record Input(RequestSpec spec, List<ContainerSpec> parents, List<VariableResolver.Scope> scopes, CookieJar jar,
                        Defaults defaults, OAuth2.AuthorizationUi authUi, WireOptions.Progress progress) {
        public Input {
            parents = parents == null ? List.of() : List.copyOf(parents);
            scopes = scopes == null ? List.of() : List.copyOf(scopes);
            defaults = defaults == null ? Defaults.standard() : defaults;
        }
    }

    private final WireClient wire;
    private final Http2Client h2;
    private final TlsFactory tls;
    private final OAuth2 oauth2;
    private final ResponseStore responses;
    private final DynamicVariables dynamic = new DynamicVariables();

    public RequestExecutor(WireClient wire, Http2Client h2, TlsFactory tls, OAuth2 oauth2, ResponseStore responses) {
        this.wire = wire;
        this.h2 = h2;
        this.tls = tls;
        this.oauth2 = oauth2;
        this.responses = responses;
    }

    public ResponseStore responses() {
        return responses;
    }

    public OAuth2 oauth2() {
        return oauth2;
    }

    /** Closes idle connections and forgets cached TLS setups (after settings changed). */
    public void resetConnections() {
        wire.clearPool();
        tls.clear();
    }

    @Override
    public void close() {
        wire.close();
        h2.close();
        responses.clear();
    }

    // ------------------------------------------------------------------------------------------------------------ execute

    public ExecutionResult execute(Input in, CancelToken cancel) {
        long startedAt = System.currentTimeMillis();
        long startNanos = System.nanoTime();
        String id = newId();
        List<String> warnings = new ArrayList<>();
        List<ExecutionResult.Hop> hops = new ArrayList<>();
        VariableResolver vars = new VariableResolver(in.scopes(), dynamic);
        Prepared prepared;
        try {
            prepared = prepare(in, vars, warnings);
        } catch (VariableResolver.CycleException | AuthException | IllegalArgumentException e) {
            return failure(id, new ExecutionResult.Problem("prepare", e.getMessage(), null), null, hops, vars, warnings, startedAt, startNanos);
        }
        Set<String> secrets = vars.secretValues();

        PreparedRequest current = prepared.request;
        WireResponse response = null;
        CookieTracker cookies = new CookieTracker();
        int redirects = 0;
        int digestTries = 0;
        try {
            while (true) {
                applyCookies(current, in, prepared);
                try {
                    applyAuth(current, prepared, in, digestTries == 0 ? null : prepared.digestChallenge, digestTries);
                } catch (AuthException e) {
                    return failure(id, new ExecutionResult.Problem("auth", e.getMessage(), null), sent(current, secrets, null), hops, vars,
                            warnings, startedAt, startNanos);
                }
                WireOptions options = prepared.options(current);
                try {
                    response = prepared.http2 ? h2.execute(current.toWire(), options, cancel) : wire.execute(current.toWire(), options, cancel);
                } catch (WireException e) {
                    return failure(id, Problems.of(e), sent(current, secrets, null), hops, vars, warnings, startedAt, startNanos);
                }
                if (prepared.useCookies && in.jar() != null) {
                    List<String> setCookies = Header.all(response.headers(), "Set-Cookie");
                    if (!setCookies.isEmpty()) {
                        cookies.add(in.jar().store(setCookies, current.url.secure(), current.url.asciiHost(), current.path,
                                System.currentTimeMillis()));
                    }
                }

                // a Digest challenge: answer it once on the same request
                if (response.status() == 401 && "digest".equals(prepared.auth.type()) && digestTries == 0) {
                    Map<String, String> challenge = DigestAuth.challenge(Header.all(response.headers(), "WWW-Authenticate"));
                    if (challenge != null) {
                        hops.add(hop(current, response, "auth", "Digest challenge answered", secrets));
                        response.body().close();
                        prepared.digestChallenge = challenge;
                        digestTries++;
                        current = current.copy();
                        continue;
                    }
                }

                String location = Header.first(response.headers(), "Location").orElse(null);
                boolean redirect = location != null && isRedirect(response.status());
                if (redirect && prepared.followRedirects && redirects < prepared.maxRedirects) {
                    PreparedRequest next = redirectTo(current, response.status(), location, prepared, warnings);
                    if (next != null) {
                        hops.add(hop(current, response, "redirect", null, secrets));
                        response.body().close();
                        current = next;
                        redirects++;
                        digestTries = 0;
                        continue;
                    }
                } else if (redirect && prepared.followRedirects) {
                    warnings.add("Stopped after " + prepared.maxRedirects + " redirects (the limit in the request's settings)");
                }
                break;
            }
            hops.add(hop(current, response, "final", null, secrets));
            return success(id, response, current, prepared, in, vars, cookies, hops, warnings, secrets, startedAt, startNanos);
        } catch (IOException | RuntimeException e) {
            if (response != null) {
                response.body().close();
            }
            String message = e.getMessage() == null ? e.toString() : e.getMessage();
            return failure(id, new ExecutionResult.Problem("receive", message, null), sent(current, secrets, null), hops, vars, warnings,
                    startedAt, startNanos);
        }
    }

    // ------------------------------------------------------------------------------------------------------------ preparing

    /** The request built once, plus what every hop needs. */
    private final class Prepared {
        PreparedRequest request;
        Auth auth;
        boolean http2;
        boolean followRedirects;
        int maxRedirects;
        boolean keepMethodOnRedirect;
        boolean forwardAuth;
        boolean useCookies;
        boolean manualCookie;
        boolean verify;
        Duration timeout;
        Defaults defaults;
        String originalAuthority;
        Map<String, String> digestChallenge;
        Set<String> autoOff;

        WireOptions options(PreparedRequest r) {
            String host = r.url.asciiHost();
            TlsConfig.ClientCert cert = clientCert(defaults, host, r.url.effectivePort());
            TlsConfig config = new TlsConfig(verify, defaults.caFiles(), cert, defaults.tlsMin(), defaults.tlsMax(), true);
            WireOptions o = WireOptions.defaults()
                    .withConnectTimeout(Duration.ofMillis(Math.max(1, defaults.connectTimeoutMs())))
                    .withTotalTimeout(timeout)
                    .withTls(tls.setup(config))
                    .withProxy(bypassProxy(defaults, host) ? ProxyConfig.NONE : defaults.proxy())
                    .withResolve(defaults.resolve())
                    .withReuseConnections(defaults.reuseConnections())
                    .withLimits(defaults.memoryLimit(), defaults.maxBodyBytes());
            return o;
        }
    }

    private Prepared prepare(Input in, VariableResolver vars, List<String> warnings) {
        RequestSpec spec = in.spec();
        Defaults d = in.defaults();
        if (spec.isSoap()) {
            spec = SoapRequests.toHttp(spec, Instant.now());
        }
        // headers from the collection and folders, overridden by name further down
        List<KeyValue> headers = new ArrayList<>();
        for (ContainerSpec parent : in.parents()) {
            mergeHeaders(headers, parent.headers());
        }
        mergeHeaders(headers, spec.headers());
        spec = spec.withHeaders(headers);
        Auth auth = spec.auth();
        if (auth.isInherit()) {
            auth = Auth.NONE;
            for (int i = in.parents().size() - 1; i >= 0; i--) {
                Auth parent = in.parents().get(i).auth();
                if (!parent.isInherit()) {
                    auth = parent;
                    break;
                }
            }
        }
        RequestSpec resolved = SpecResolver.resolve(spec, vars);
        Auth resolvedAuth = SpecResolver.auth(auth, vars);
        RequestSettings s = spec.settings();

        Prepared p = new Prepared();
        p.defaults = d;
        p.auth = resolvedAuth;
        p.http2 = "2".equals(s.httpVersion() != null ? s.httpVersion() : d.httpVersion());
        p.followRedirects = s.followRedirects() != null ? s.followRedirects() : d.followRedirects();
        p.maxRedirects = s.maxRedirects() != null ? s.maxRedirects() : d.maxRedirects();
        p.keepMethodOnRedirect = s.keepMethodOnRedirect() != null ? s.keepMethodOnRedirect() : d.keepMethodOnRedirect();
        p.forwardAuth = s.forwardAuthOnRedirect() != null ? s.forwardAuthOnRedirect() : d.forwardAuthOnRedirect();
        p.useCookies = s.cookieJar() != null ? s.cookieJar() : d.cookieJar();
        p.verify = s.verifyTls() != null ? s.verifyTls() : d.verifyTls();
        int timeoutMs = s.timeoutMs() != null ? s.timeoutMs() : d.timeoutMs();
        p.timeout = timeoutMs > 0 ? Duration.ofMillis(timeoutMs) : null;
        boolean encode = s.encodeUrl() != null ? s.encodeUrl() : d.encodeUrl();
        p.autoOff = new HashSet<>();
        if (s.autoHeaders() != null) {
            for (String name : s.autoHeaders().split(",")) {
                if (!name.isBlank()) {
                    p.autoOff.add(name.strip().toLowerCase(Locale.ROOT));
                }
            }
        }

        // URL: path variables, then the query from the table
        UrlParts url = UrlParts.parse(resolved.url());
        String path = url.path();
        Map<String, String> pathValues = new LinkedHashMap<>();
        for (KeyValue kv : resolved.pathVars()) {
            pathValues.put(kv.key(), kv.value());
        }
        if (!pathValues.isEmpty()) {
            Matcher m = PATH_VAR.matcher(path);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String value = pathValues.get(m.group(1));
                m.appendReplacement(sb, Matcher.quoteReplacement(value == null ? m.group() : value));
            }
            m.appendTail(sb);
            path = sb.toString();
        }
        if (encode) {
            path = UrlEncoder.path(path);
        } else if (path.indexOf(' ') >= 0) {
            throw new IllegalArgumentException("The URL contains spaces; turn on \"Encode the URL\" in the request's settings");
        }
        PreparedRequest r = new PreparedRequest(resolved.method().strip(), url, path);
        for (UrlParts.QueryParam q : UrlParts.parseQuery(url.query())) {
            r.query.add(encode ? new PreparedRequest.QueryPair(UrlEncoder.query(q.key()), UrlEncoder.query(q.value()), q.hasEquals())
                    : new PreparedRequest.QueryPair(q.key(), q.value(), q.hasEquals()));
        }
        for (KeyValue kv : resolved.params()) {
            if (kv.isBlank()) {
                continue;
            }
            // a row without a value is sent as a bare key (?flag); one with "=" typed as the value field empty is "flag="
            boolean hasValue = !kv.value().isEmpty() || kv.key().endsWith("=");
            String key = kv.key().endsWith("=") ? kv.key().substring(0, kv.key().length() - 1) : kv.key();
            r.query.add(encode ? new PreparedRequest.QueryPair(UrlEncoder.queryKey(key), UrlEncoder.queryValue(kv.value()), hasValue)
                    : new PreparedRequest.QueryPair(key, kv.value(), hasValue));
        }
        if (url.userInfo() != null && !url.userInfo().isEmpty() && resolvedAuth.type().equals("none")) {
            int colon = url.userInfo().indexOf(':');
            String user = UrlEncoder.decode(colon < 0 ? url.userInfo() : url.userInfo().substring(0, colon), false);
            String pass = colon < 0 ? "" : UrlEncoder.decode(url.userInfo().substring(colon + 1), false);
            p.auth = new Auth("basic", Map.of("username", user, "password", pass));
            warnings.add("The username and password in the URL were sent as Basic auth");
        }

        // body
        BodyEncoder.Encoded body = BodyEncoder.encode(resolved.body());
        r.setBody(body.source());
        r.bodyPreview = body.preview();

        // headers: Host first, the user's in their order, then the automatic ones
        List<Header> user = new ArrayList<>();
        for (KeyValue kv : resolved.headers()) {
            if (!kv.key().isBlank()) {
                user.add(new Header(kv.key().strip(), kv.value()));
            }
        }
        if (!has(user, "Host") && !p.autoOff.contains("host")) {
            r.headers.add(new Header("Host", url.hostHeader()));
        }
        r.headers.addAll(user);
        auto(r, p, "User-Agent", d.userAgent());
        auto(r, p, "Accept", "*/*");
        auto(r, p, "Accept-Encoding", "gzip, deflate, br, zstd");
        if (!p.http2) {
            auto(r, p, "Connection", "keep-alive");
        }
        if (body.contentType() != null) {
            auto(r, p, "Content-Type", body.contentType());
        }
        boolean chunked = Header.hasToken(r.headers, "Transfer-Encoding", "chunked");
        if (!chunked) {
            if (body.source() != null && body.source().length() >= 0) {
                auto(r, p, "Content-Length", String.valueOf(body.source().length()));
            } else if (body.source() == null && Set.of("POST", "PUT", "PATCH").contains(r.method.toUpperCase(Locale.ROOT))) {
                auto(r, p, "Content-Length", "0");
            } else if (body.source() != null) {
                auto(r, p, "Transfer-Encoding", "chunked");
            }
        }
        p.manualCookie = has(user, "Cookie");
        if (p.http2) {
            List<String> dropped = Http2Client.droppedHeaders(r.headers);
            if (!dropped.isEmpty()) {
                warnings.add("Not allowed in HTTP/2 and left out: " + String.join(", ", dropped));
            }
        }
        if (!vars.unresolved().isEmpty()) {
            warnings.add("Not defined in any scope: " + String.join(", ", vars.unresolved().stream().map(n -> "{{" + n + "}}").toList()));
        }
        p.originalAuthority = url.asciiHost() + ":" + url.effectivePort();
        p.request = r;
        return p;
    }

    /** Adds a level's headers; a name defined here replaces the same name from the levels above (duplicates within a level stay). */
    private static void mergeHeaders(List<KeyValue> into, List<KeyValue> more) {
        Set<String> names = new HashSet<>();
        for (KeyValue kv : more) {
            if (kv.isEnabled() && !kv.key().isBlank()) {
                names.add(kv.key().strip().toLowerCase(Locale.ROOT));
            }
        }
        into.removeIf(e -> names.contains(e.key().strip().toLowerCase(Locale.ROOT)));
        for (KeyValue kv : more) {
            if (kv.isEnabled() && !kv.key().isBlank()) {
                into.add(kv);
            }
        }
    }

    private static boolean has(List<Header> headers, String name) {
        return Header.has(headers, name);
    }

    private static void auto(PreparedRequest r, Prepared p, String name, String value) {
        if (!r.hasHeader(name) && !p.autoOff.contains(name.toLowerCase(Locale.ROOT))) {
            r.headers.add(new Header(name, value));
        }
    }

    private static void applyCookies(PreparedRequest r, Input in, Prepared p) {
        if (!p.useCookies || in.jar() == null || p.manualCookie) {
            return;
        }
        r.removeHeader("Cookie");
        String cookie = in.jar().header(r.url.secure(), r.url.asciiHost(), r.path, System.currentTimeMillis());
        if (cookie != null) {
            r.headers.add(new Header("Cookie", cookie));
        }
    }

    private void applyAuth(PreparedRequest r, Prepared p, Input in, Map<String, String> digestChallenge, int digestTries) throws IOException {
        Auth auth = p.auth;
        boolean sameOrigin = (r.url.asciiHost() + ":" + r.url.effectivePort()).equals(p.originalAuthority);
        if (!sameOrigin && !p.forwardAuth) {
            r.removeHeader("Authorization");
            return;
        }
        switch (auth.type()) {
            case "none", "inherit" -> { }
            case "basic" -> SimpleAuth.basic(r, auth);
            case "bearer" -> SimpleAuth.bearer(r, auth);
            case "apikey" -> {
                if (r.query.stream().noneMatch(q -> q.key().equals(UrlEncoder.queryKey(auth.get("key"))))
                        || !"query".equals(auth.get("in"))) {
                    SimpleAuth.apiKey(r, auth);
                }
            }
            case "digest" -> {
                if (digestChallenge != null) {
                    DigestAuth.apply(r, auth, digestChallenge, digestTries);
                }
            }
            case "awsv4" -> AwsSigV4.apply(r, auth, Instant.now());
            case "oauth1" -> {
                r.removeHeader("Authorization");
                OAuth1.apply(r, auth, Instant.now().getEpochSecond(), null, key -> rsaKey(key));
            }
            case "oauth2" -> {
                OAuth2.Token token = oauth2.token(auth, tokenEndpoint(p, in), in.authUi(), false);
                OAuth2.apply(r, auth, token);
            }
            default -> throw new AuthException("Unknown authentication type \"" + auth.type() + "\"");
        }
    }

    private static java.security.PrivateKey rsaKey(String fileOrPem) {
        try {
            java.nio.file.Path file;
            if (fileOrPem.contains("-----BEGIN")) {
                file = java.nio.file.Files.createTempFile("oauth1-key", ".pem");
                java.nio.file.Files.writeString(file, fileOrPem);
                file.toFile().deleteOnExit();
            } else {
                file = java.nio.file.Path.of(fileOrPem);
            }
            return TlsFactory.readPrivateKey(file, new char[0]);
        } catch (IOException | TlsFactory.TlsConfigException e) {
            throw new AuthException("The RSA private key could not be read: " + e.getMessage(), e);
        }
    }

    /** Token requests go through the same engine and network settings as the request that needs the token. */
    private OAuth2.TokenEndpoint tokenEndpoint(Prepared p, Input in) {
        return (url, headers, form) -> {
            UrlParts u = UrlParts.parse(url);
            PreparedRequest t = new PreparedRequest("POST", u, UrlEncoder.path(u.path()));
            for (UrlParts.QueryParam q : UrlParts.parseQuery(u.query())) {
                t.query.add(new PreparedRequest.QueryPair(UrlEncoder.query(q.key()), UrlEncoder.query(q.value()), q.hasEquals()));
            }
            byte[] bytes = form.getBytes(StandardCharsets.UTF_8);
            t.headers.add(new Header("Host", u.hostHeader()));
            t.headers.addAll(headers);
            t.headers.add(new Header("User-Agent", p.defaults.userAgent()));
            t.headers.add(new Header("Content-Type", "application/x-www-form-urlencoded"));
            t.headers.add(new Header("Content-Length", String.valueOf(bytes.length)));
            t.setBody(BodySource.ofBytes(bytes));
            WireResponse resp = wire.execute(t.toWire(), p.options(t), null);
            try (BodyStore raw = resp.body()) {
                ContentDecoder.Result decoded = ContentDecoder.decode(raw, ContentDecoder.parse(Header.all(resp.headers(), "Content-Encoding")),
                        1 << 20);
                String text = new String(decoded.body().bytes(), StandardCharsets.UTF_8);
                if (decoded.body() != raw) {
                    decoded.body().close();
                }
                return new OAuth2.EndpointResponse(resp.status(), Header.first(resp.headers(), "Content-Type").orElse(""), text);
            }
        };
    }

    // ------------------------------------------------------------------------------------------------------------ redirects

    static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static PreparedRequest redirectTo(PreparedRequest from, int status, String location, Prepared p, List<String> warnings) {
        String target;
        try {
            URI base = new URI(from.fullUrl());
            String loc = UrlEncoder.path(location.strip()).replace("%3F", "?").replace("%23", "#");
            target = base.resolve(new URI(loc)).toString();
        } catch (URISyntaxException e) {
            warnings.add("The redirect to \"" + location + "\" could not be followed: it is not a valid URL");
            return null;
        }
        UrlParts next;
        try {
            next = UrlParts.parse(target);
        } catch (UrlParts.BadUrlException e) {
            warnings.add("The redirect to \"" + location + "\" could not be followed: " + e.getMessage());
            return null;
        }
        String method = from.method;
        boolean dropBody = false;
        if (status == 303 && !method.equalsIgnoreCase("HEAD")) {
            method = "GET";
            dropBody = true;
        } else if ((status == 301 || status == 302) && method.equalsIgnoreCase("POST") && !p.keepMethodOnRedirect) {
            method = "GET";
            dropBody = true;
        }
        PreparedRequest r = new PreparedRequest(method, next, UrlEncoder.path(next.path()));
        for (UrlParts.QueryParam q : UrlParts.parseQuery(next.query())) {
            r.query.add(new PreparedRequest.QueryPair(q.key(), q.value(), q.hasEquals()));
        }
        boolean hostChanged = !next.asciiHost().equals(from.url.asciiHost()) || next.effectivePort() != from.url.effectivePort();
        for (Header h : from.headers) {
            if (h.is("Host")) {
                r.headers.add(new Header("Host", next.hostHeader()));
            } else if (dropBody && (h.is("Content-Type") || h.is("Content-Length") || h.is("Transfer-Encoding"))) {
                continue;
            } else if (h.is("Cookie")) {
                continue; // recomputed for the new URL
            } else if (h.is("Authorization") && hostChanged && !p.forwardAuth) {
                continue;
            } else {
                r.headers.add(h);
            }
        }
        if (!dropBody) {
            r.setBody(from.body);
            r.bodyPreview = from.bodyPreview;
        }
        return r;
    }

    // ------------------------------------------------------------------------------------------------------------ results

    private ExecutionResult success(String id, WireResponse response, PreparedRequest sentRequest, Prepared prepared, Input in,
                                    VariableResolver vars, CookieTracker cookies, List<ExecutionResult.Hop> hops, List<String> warnings,
                                    Set<String> secrets, long startedAt, long startNanos) throws IOException {
        BodyStore raw = response.body();
        List<String> encodings = ContentDecoder.parse(Header.all(response.headers(), "Content-Encoding"));
        ContentDecoder.Result decoded = ContentDecoder.decode(raw, encodings, in.defaults().memoryLimit());
        if (decoded.warning() != null) {
            warnings.add(decoded.warning());
        }
        BodyStore body = decoded.body();
        String contentType = Header.first(response.headers(), "Content-Type").orElse(null);
        MediaType type = MediaType.parse(contentType);
        byte[] prefix = body.range(0, 4096);
        boolean text = body.size() == 0 ? false : type != null ? type.isText() || (type.essence().equals("application/octet-stream")
                && Charsets.looksLikeText(prefix)) : Charsets.looksLikeText(prefix);
        String format = format(type, prefix);
        String preview = preview(type);
        String fileName = suggestedName(response, sentRequest, type);
        ExecutionResult.BodyInfo info;
        String checkText = null;
        if (body.size() == 0) {
            info = new ExecutionResult.BodyInfo("empty", type == null ? null : type.essence(), null, null, "", false, 0, format, null,
                    response.bodyComplete(), response.bodyNote(), decoded.decoded(), fileName);
        } else if (text) {
            Charsets.Detected cs = Charsets.detect(type, prefix, body.size() > prefix.length);
            byte[] bytes = body.range(0, (int) Math.min(body.size(), CHECK_BYTES));
            String all = Charsets.decode(bytes, cs);
            checkText = all;
            boolean truncated = all.length() > TEXT_PREVIEW_CHARS || body.size() > CHECK_BYTES;
            String shown = all.length() > TEXT_PREVIEW_CHARS ? all.substring(0, TEXT_PREVIEW_CHARS) : all;
            info = new ExecutionResult.BodyInfo("text", type == null ? null : type.essence(), cs.charset().name(), cs.source(), shown,
                    truncated, body.size(), format, preview, response.bodyComplete(), response.bodyNote(), decoded.decoded(), fileName);
        } else {
            info = new ExecutionResult.BodyInfo("binary", type == null ? null : type.essence(), null, null, null, false, body.size(), format,
                    preview, response.bodyComplete(), response.bodyNote(), decoded.decoded(), fileName);
        }
        responses.put(id, new ResponseStore.Entry(raw, body, type == null ? null : type.essence(), fileName));

        double totalMs = (System.nanoTime() - startNanos) / 1_000_000.0;
        Map<String, String> setCookies = new LinkedHashMap<>();
        for (ExecutionResult.CookieChange c : cookies.changes) {
            if (!"refused".equals(c.action())) {
                setCookies.put(c.name(), c.value());
            }
        }
        ResponseView view = new ResponseView(response.status(), Math.round(totalMs), body.size(), response.headers(), setCookies, checkText);
        List<CheckEvaluator.CheckResult> checks = CheckEvaluator.evaluate(in.spec().checks(), view, vars::resolve);
        List<CheckEvaluator.CaptureResult> captures = CheckEvaluator.capture(in.spec().captures(), view);

        WireResponse.TlsInfo t = response.connection().tls();
        ExecutionResult.Tls tlsInfo = t == null ? null : new ExecutionResult.Tls(t.protocol(), t.cipherSuite(),
                t.peerCertificates().stream().map(CertificateInfo::of).toList());
        ExecutionResult.Sizes sizes = new ExecutionResult.Sizes(response.headBytes(), response.bodyWireBytes(), body.size(),
                response.requestHead().length, response.requestBodyBytes());
        List<ExecutionResult.Interim> interim = response.interim().stream()
                .map(i -> new ExecutionResult.Interim(i.status(), i.reason(), i.headers())).toList();
        return new ExecutionResult(id, null, response.status(), response.reason(), response.version(), response.headers(), response.trailers(),
                interim, response.timing(), totalMs, sizes, response.connection().remoteAddress(), response.connection().proxy(), tlsInfo,
                info, List.copyOf(hops), sent(sentRequest, secrets, response), List.copyOf(cookies.changes), checks, captures,
                List.copyOf(vars.unresolved()), List.copyOf(warnings), startedAt);
    }

    private static ExecutionResult failure(String id, ExecutionResult.Problem problem, ExecutionResult.Sent sent, List<ExecutionResult.Hop> hops,
                                           VariableResolver vars, List<String> warnings, long startedAt, long startNanos) {
        double totalMs = (System.nanoTime() - startNanos) / 1_000_000.0;
        return new ExecutionResult(id, problem, 0, "", "", List.of(), List.of(), List.of(), Timing.ZERO, totalMs,
                new ExecutionResult.Sizes(0, 0, 0, 0, 0), null, null, null, null, List.copyOf(hops), sent, List.of(), List.of(), List.of(),
                List.copyOf(vars.unresolved()), List.copyOf(warnings), startedAt);
    }

    private static ExecutionResult.Hop hop(PreparedRequest r, WireResponse response, String kind, String note, Set<String> secrets) {
        return new ExecutionResult.Hop(r.method, VariableResolver.mask(r.fullUrl(), secrets), response.status(), response.reason(),
                response.headers(), response.timing(), kind, note);
    }

    /** What was sent, secrets masked. The head is the exact bytes when a response came back, else rebuilt from the request. */
    private static ExecutionResult.Sent sent(PreparedRequest r, Set<String> secrets, WireResponse response) {
        String head;
        if (response != null) {
            head = new String(response.requestHead(), StandardCharsets.UTF_8);
        } else {
            StringBuilder sb = new StringBuilder(r.method).append(' ').append(r.target()).append(" HTTP/1.1\r\n");
            for (Header h : r.headers) {
                sb.append(h.name()).append(": ").append(h.value()).append("\r\n");
            }
            head = sb.append("\r\n").toString();
        }
        head = VariableResolver.mask(head, secrets);
        String bodyText = null;
        boolean isText = false;
        long length = 0;
        if (r.bodyPreview != null) {
            bodyText = r.bodyPreview;
            isText = true;
            length = r.body == null ? 0 : Math.max(0, r.body.length());
        } else if (r.body != null) {
            length = r.body.length();
            try {
                byte[] bytes = r.body.bytesIfSmall(256 * 1024);
                if (bytes != null && Charsets.looksLikeText(bytes)) {
                    bodyText = new String(bytes, StandardCharsets.UTF_8);
                    isText = true;
                } else {
                    bodyText = "<" + length + " bytes>";
                }
            } catch (IOException e) {
                bodyText = "<" + length + " bytes>";
            }
        }
        return new ExecutionResult.Sent(r.method, VariableResolver.mask(r.fullUrl(), secrets), head,
                bodyText == null ? null : VariableResolver.mask(bodyText, secrets), length, isText);
    }

    private static String format(MediaType type, byte[] prefix) {
        if (type != null) {
            if (type.isJson()) {
                return "json";
            }
            if (type.isHtml()) {
                return "html";
            }
            if (type.isXml() || type.subtype().equals("svg+xml")) {
                return "xml";
            }
            String s = type.subtype();
            if (s.contains("javascript") || s.equals("ecmascript")) {
                return "javascript";
            }
            if (s.equals("css")) {
                return "css";
            }
            if (s.contains("yaml")) {
                return "yaml";
            }
            if (s.equals("csv")) {
                return "csv";
            }
            if (s.equals("event-stream")) {
                return "sse";
            }
        }
        String start = new String(prefix, 0, Math.min(prefix.length, 64), StandardCharsets.ISO_8859_1).stripLeading();
        if (start.startsWith("{") || start.startsWith("[")) {
            return "json";
        }
        if (start.startsWith("<?xml") || start.startsWith("<soap") || start.startsWith("<SOAP")) {
            return "xml";
        }
        if (start.toLowerCase(Locale.ROOT).startsWith("<!doctype html") || start.toLowerCase(Locale.ROOT).startsWith("<html")) {
            return "html";
        }
        return "text";
    }

    private static String preview(MediaType type) {
        if (type == null) {
            return null;
        }
        if (type.subtype().equals("svg+xml")) {
            return "svg";
        }
        if (type.isImage()) {
            return "image";
        }
        if (type.essence().equals("application/pdf")) {
            return "pdf";
        }
        if (type.type().equals("audio")) {
            return "audio";
        }
        if (type.type().equals("video")) {
            return "video";
        }
        if (type.isHtml()) {
            return "html";
        }
        return null;
    }

    /** From Content-Disposition's filename, else the last path segment, else "response" with an extension for the type. */
    private static String suggestedName(WireResponse response, PreparedRequest r, MediaType type) {
        String disposition = Header.first(response.headers(), "Content-Disposition").orElse("");
        Matcher star = Pattern.compile("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)").matcher(disposition);
        if (star.find()) {
            return safeName(UrlEncoder.decode(star.group(1).strip(), false));
        }
        Matcher plain = Pattern.compile("filename\\s*=\\s*\"?([^\";]+)\"?").matcher(disposition);
        if (plain.find()) {
            return safeName(plain.group(1).strip());
        }
        String path = r.path;
        int slash = path.lastIndexOf('/');
        String last = UrlEncoder.decode(slash >= 0 ? path.substring(slash + 1) : path, false);
        if (last.contains(".") && last.length() < 100) {
            return safeName(last);
        }
        return "response." + MimeTypes.extensionFor(type);
    }

    private static String safeName(String name) {
        String n = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        return n.isBlank() ? "response.bin" : n;
    }

    private static TlsConfig.ClientCert clientCert(Defaults d, String host, int port) {
        for (Defaults.ClientCertRule rule : d.clientCerts()) {
            String pattern = rule.hostPattern() == null ? "" : rule.hostPattern().strip().toLowerCase(Locale.ROOT);
            String patternHost = pattern;
            Integer patternPort = null;
            int colon = pattern.lastIndexOf(':');
            if (colon > 0 && pattern.substring(colon + 1).matches("\\d+")) {
                patternHost = pattern.substring(0, colon);
                patternPort = Integer.parseInt(pattern.substring(colon + 1));
            }
            boolean hostOk = patternHost.equals("*") || patternHost.equals(host)
                    || (patternHost.startsWith("*.") && host.endsWith(patternHost.substring(1)));
            if (hostOk && (patternPort == null || patternPort == port)) {
                return new TlsConfig.ClientCert(rule.certFile(), rule.keyFile(), rule.passphrase());
            }
        }
        return null;
    }

    static boolean bypassProxy(Defaults d, String host) {
        if (d.proxy().type() == ProxyConfig.Type.NONE) {
            return true;
        }
        String h = host.toLowerCase(Locale.ROOT);
        for (String entry : d.noProxy()) {
            String e = entry.strip().toLowerCase(Locale.ROOT);
            if (e.isEmpty()) {
                continue;
            }
            if (e.equals("*") || e.equals(h)) {
                return true;
            }
            if ((e.startsWith("*.") && h.endsWith(e.substring(1))) || (e.startsWith(".") && (h.endsWith(e) || h.equals(e.substring(1))))) {
                return true;
            }
            if (e.equals("<local>") && !h.contains(".")) {
                return true;
            }
            if (e.contains("/") && h.matches("\\d+\\.\\d+\\.\\d+\\.\\d+") && inCidr(h, e)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inCidr(String ip, String cidr) {
        try {
            String[] parts = cidr.split("/");
            int bits = Integer.parseInt(parts[1]);
            long a = ipv4(ip);
            long b = ipv4(parts[0]);
            long mask = bits == 0 ? 0 : (0xFFFFFFFFL << (32 - bits)) & 0xFFFFFFFFL;
            return (a & mask) == (b & mask);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static long ipv4(String ip) {
        long v = 0;
        for (String part : ip.split("\\.")) {
            v = (v << 8) | Integer.parseInt(part);
        }
        return v;
    }

    private static String newId() {
        byte[] b = new byte[10];
        RANDOM.nextBytes(b);
        return java.util.HexFormat.of().formatHex(b);
    }

    /** Collects what happened to cookies across hops. */
    private static final class CookieTracker {
        final List<ExecutionResult.CookieChange> changes = new ArrayList<>();

        void add(List<CookieJar.Stored> stored) {
            for (CookieJar.Stored s : stored) {
                if (s.cookie() == null) {
                    String name = s.header().contains("=") ? s.header().substring(0, s.header().indexOf('=')).strip() : s.header();
                    changes.add(new ExecutionResult.CookieChange(name, "", "", "", "refused", s.rejected()));
                } else {
                    changes.add(new ExecutionResult.CookieChange(s.cookie().name(), s.cookie().value(), s.cookie().domain(), s.cookie().path(),
                            s.deleted() ? "deleted" : "stored", null));
                }
            }
        }
    }

    /** Runs an OAuth 2 grant now ("Get new token"), with the same network settings a request would use. */
    public OAuth2.Token oauth2Token(Auth auth, Defaults defaults, OAuth2.AuthorizationUi ui, boolean force) {
        Prepared p = new Prepared();
        p.defaults = defaults;
        p.verify = defaults.verifyTls();
        p.timeout = defaults.timeoutMs() > 0 ? Duration.ofMillis(defaults.timeoutMs()) : Duration.ofSeconds(60);
        if (force) {
            oauth2.forget(auth);
        }
        return oauth2.token(auth, tokenEndpoint(p, null), ui, force);
    }

    /** What would be sent and the resolved body (for code generation), without sending. OAuth 2 and Digest are left out. */
    public record Preview(PreparedRequest request, io.github.b077as.endpointstudio.model.Body body) {}

    public Preview preview(Input in) {
        PreparedRequest request = prepareOnly(in);
        RequestSpec spec = in.spec().isSoap() ? SoapRequests.toHttp(in.spec(), Instant.now()) : in.spec();
        VariableResolver vars = new VariableResolver(in.scopes(), dynamic);
        return new Preview(request, SpecResolver.resolve(spec, vars).body());
    }

    /** For tests and the code generator: what would be sent, without sending. */
    public PreparedRequest prepareOnly(Input in) {
        VariableResolver vars = new VariableResolver(in.scopes(), dynamic);
        Prepared p = prepare(in, vars, new ArrayList<>());
        try {
            applyCookies(p.request, in, p);
            if (!"oauth2".equals(p.auth.type()) && !"digest".equals(p.auth.type())) {
                applyAuth(p.request, p, in, null, 0);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return p.request;
    }

}
