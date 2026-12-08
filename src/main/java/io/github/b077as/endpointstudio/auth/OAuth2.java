package io.github.b077as.endpointstudio.auth;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * OAuth 2.0 (RFC 6749) for a request: gets a token with the configured grant, caches it per configuration, refreshes it before it
 * expires, and adds it to the request. Grants: client credentials, password, authorization code with PKCE (RFC 7636), and a refresh
 * token typed by hand. Token requests go through {@link TokenEndpoint}, which the executor implements with the same TLS and proxy
 * settings as the request itself.
 */
public final class OAuth2 {

    /** A token. {@code expiresAt} is epoch milliseconds or null when the server did not say. */
    public record Token(String accessToken, String tokenType, Long expiresAt, String refreshToken, String scope, String idToken,
                        Map<String, String> extra) {

        public boolean expired(long now) {
            return expiresAt != null && now >= expiresAt - 30_000; // refresh 30 s early
        }
    }

    /** The answer of a token endpoint. */
    public record EndpointResponse(int status, String contentType, String body) {}

    /** Sends a POST with a form body to the token URL. */
    @FunctionalInterface
    public interface TokenEndpoint {
        EndpointResponse post(String url, List<Header> headers, String formBody) throws Exception;
    }

    /**
     * Shows the provider's login page and returns the full URL it redirected to (holding {@code code} and {@code state}), or throws
     * when the user gave up. Implemented by the app (system browser + loopback listener, or a window of its own).
     */
    @FunctionalInterface
    public interface AuthorizationUi {
        String authorize(String authorizationUrl, String redirectUri) throws Exception;
    }

    /** Where tokens are remembered between runs (the OS keystore in the app); may be null for memory only. */
    public interface TokenStore {
        Token load(String key);

        void save(String key, Token token);

        void delete(String key);
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, Token> cache = new ConcurrentHashMap<>();
    private final TokenStore store;
    private final LongSupplier clock;

    public OAuth2(TokenStore store) {
        this(store, System::currentTimeMillis);
    }

    OAuth2(TokenStore store, LongSupplier clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Identifies a configuration: tokens are shared by requests with the same provider, client, grant, user and scope. */
    public static String cacheKey(Auth auth) {
        return "oauth2|" + auth.get("grantType", "client_credentials") + "|" + auth.get("tokenUrl") + "|" + auth.get("clientId") + "|"
                + auth.get("username") + "|" + auth.get("scope") + "|" + auth.get("audience") + "|" + auth.get("resource");
    }

    /** The cached token for a configuration, if any (expired or not). */
    public Token cached(Auth auth) {
        String key = cacheKey(auth);
        Token t = cache.get(key);
        if (t == null && store != null) {
            t = store.load(key);
            if (t != null) {
                cache.put(key, t);
            }
        }
        return t;
    }

    public void forget(Auth auth) {
        String key = cacheKey(auth);
        cache.remove(key);
        if (store != null) {
            store.delete(key);
        }
    }

    /** A valid token: the cached one, a refreshed one, or a new one from the grant. */
    public Token token(Auth auth, TokenEndpoint endpoint, AuthorizationUi ui, boolean forceNew) {
        String key = cacheKey(auth);
        long now = clock.getAsLong();
        if (!forceNew) {
            Token cached = cached(auth);
            if (cached != null && !cached.expired(now)) {
                return cached;
            }
            if (cached != null && cached.refreshToken() != null && !cached.refreshToken().isBlank()) {
                try {
                    return remember(key, refresh(auth, cached.refreshToken(), endpoint), cached.refreshToken());
                } catch (AuthException refreshFailed) {
                    // the refresh token may have expired or been revoked: fall back to the grant
                }
            }
        }
        Token fresh = switch (auth.get("grantType", "client_credentials")) {
            case "client_credentials" -> request(auth, endpoint, form("grant_type", "client_credentials", auth, true));
            case "password" -> {
                Map<String, String> f = form("grant_type", "password", auth, true);
                f.put("username", auth.get("username"));
                f.put("password", auth.get("password"));
                yield request(auth, endpoint, f);
            }
            case "refresh_token" -> refresh(auth, auth.get("refreshToken"), endpoint);
            case "authorization_code" -> authorizationCode(auth, endpoint, ui);
            default -> throw new AuthException("The OAuth 2 grant type \"" + auth.get("grantType") + "\" is not supported");
        };
        return remember(key, fresh, null);
    }

    private Token remember(String key, Token token, String previousRefresh) {
        Token t = token;
        if ((t.refreshToken() == null || t.refreshToken().isBlank()) && previousRefresh != null) {
            // many servers return no new refresh token on refresh: keep the old one
            t = new Token(t.accessToken(), t.tokenType(), t.expiresAt(), previousRefresh, t.scope(), t.idToken(), t.extra());
        }
        cache.put(key, t);
        if (store != null) {
            store.save(key, t);
        }
        return t;
    }

    /** Adds the token to the request: Authorization header (default) or {@code access_token} query parameter. */
    public static void apply(PreparedRequest request, Auth auth, Token token) {
        if ("query".equals(auth.get("addTo"))) {
            request.query.add(new PreparedRequest.QueryPair("access_token", UrlEncoder.queryValue(token.accessToken()), true));
            return;
        }
        String prefix = auth.get("headerPrefix", "Bearer");
        request.setHeader("Authorization", prefix.isBlank() ? token.accessToken() : prefix.strip() + " " + token.accessToken());
    }

    // ------------------------------------------------------------------------------------------------------------ grants

    private Token refresh(Auth auth, String refreshToken, TokenEndpoint endpoint) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new AuthException("There is no refresh token");
        }
        Map<String, String> f = form("grant_type", "refresh_token", auth, false);
        f.put("refresh_token", refreshToken);
        if (!auth.get("scope").isBlank()) {
            f.put("scope", auth.get("scope"));
        }
        return request(auth, endpoint, f);
    }

    private Token authorizationCode(Auth auth, TokenEndpoint endpoint, AuthorizationUi ui) {
        if (ui == null) {
            throw new AuthException("Signing in with the authorization code grant needs a window, which is not available here");
        }
        String authUrl = auth.get("authUrl").strip();
        String redirectUri = auth.get("redirectUri", "http://127.0.0.1:53682/callback").strip();
        if (authUrl.isEmpty()) {
            throw new AuthException("The authorization URL is empty");
        }
        boolean pkce = !"false".equalsIgnoreCase(auth.get("pkce"));
        String verifier = pkce ? randomUrlSafe(48) : null;
        String state = randomUrlSafe(16);
        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", auth.get("clientId"));
        q.put("redirect_uri", redirectUri);
        if (!auth.get("scope").isBlank()) {
            q.put("scope", auth.get("scope"));
        }
        q.put("state", state);
        if (pkce) {
            q.put("code_challenge", challenge(verifier));
            q.put("code_challenge_method", "S256");
        }
        if (!auth.get("audience").isBlank()) {
            q.put("audience", auth.get("audience"));
        }
        if (!auth.get("resource").isBlank()) {
            q.put("resource", auth.get("resource"));
        }
        addExtra(q, auth.get("authParams"));
        String url = authUrl + (authUrl.contains("?") ? "&" : "?") + encodeForm(q);
        String redirected;
        try {
            redirected = ui.authorize(url, redirectUri);
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException("Signing in was not completed: " + e.getMessage(), e);
        }
        Map<String, String> answer = new LinkedHashMap<>();
        UrlParts parts = UrlParts.parse(redirected);
        for (UrlParts.QueryParam p : UrlParts.parseQuery(parts.query())) {
            answer.putIfAbsent(UrlEncoder.decode(p.key(), true), UrlEncoder.decode(p.value(), true));
        }
        if (answer.containsKey("error")) {
            throw new AuthException("The provider refused the sign-in: " + answer.get("error")
                    + (answer.containsKey("error_description") ? " — " + answer.get("error_description") : ""));
        }
        if (!state.equals(answer.get("state"))) {
            throw new AuthException("The sign-in answer has the wrong state value; it was not sent by this request");
        }
        String code = answer.get("code");
        if (code == null || code.isBlank()) {
            throw new AuthException("The provider redirected back without a code");
        }
        Map<String, String> f = form("grant_type", "authorization_code", auth, false);
        f.put("code", code);
        f.put("redirect_uri", redirectUri);
        if (pkce) {
            f.put("code_verifier", verifier);
        }
        return request(auth, endpoint, f);
    }

    private static Map<String, String> form(String key, String value, Auth auth, boolean withScope) {
        Map<String, String> f = new LinkedHashMap<>();
        f.put(key, value);
        if (withScope && !auth.get("scope").isBlank()) {
            f.put("scope", auth.get("scope"));
        }
        if (!auth.get("audience").isBlank()) {
            f.put("audience", auth.get("audience"));
        }
        if (!auth.get("resource").isBlank()) {
            f.put("resource", auth.get("resource"));
        }
        return f;
    }

    private Token request(Auth auth, TokenEndpoint endpoint, Map<String, String> form) {
        String tokenUrl = auth.get("tokenUrl").strip();
        if (tokenUrl.isEmpty()) {
            throw new AuthException("The token URL is empty");
        }
        addExtra(form, auth.get("extraParams"));
        List<Header> headers = new ArrayList<>();
        headers.add(new Header("Accept", "application/json"));
        String clientId = auth.get("clientId");
        String secret = auth.get("clientSecret");
        if ("body".equals(auth.get("clientAuth"))) {
            if (!clientId.isBlank()) {
                form.put("client_id", clientId);
            }
            if (!secret.isBlank()) {
                form.put("client_secret", secret);
            }
        } else if (!clientId.isBlank()) {
            if (secret.isBlank()) {
                form.put("client_id", clientId); // a public client: no secret to send
            } else {
                // RFC 6749 §2.3.1: id and secret are form-encoded before Basic encoding
                String pair = UrlEncoder.form(clientId, true) + ":" + UrlEncoder.form(secret, true);
                headers.add(new Header("Authorization", "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8))));
            }
        }
        EndpointResponse response;
        try {
            response = endpoint.post(tokenUrl, headers, encodeForm(form));
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException("The token request to " + tokenUrl + " failed: " + e.getMessage(), e);
        }
        return parse(response, tokenUrl, clock.getAsLong());
    }

    static Token parse(EndpointResponse response, String tokenUrl, long now) {
        Map<String, String> values = new LinkedHashMap<>();
        String body = response.body() == null ? "" : response.body().strip();
        boolean json = body.startsWith("{");
        if (json) {
            try {
                JsonObject o = JsonParser.parseString(body).getAsJsonObject();
                for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                    JsonElement v = e.getValue();
                    values.put(e.getKey(), v.isJsonPrimitive() ? v.getAsString() : v.toString());
                }
            } catch (RuntimeException e) {
                throw new AuthException("The token endpoint answered with invalid JSON (HTTP " + response.status() + ")");
            }
        } else {
            for (String pair : body.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    values.put(UrlEncoder.decode(pair.substring(0, eq), true), UrlEncoder.decode(pair.substring(eq + 1), true));
                }
            }
        }
        if (values.containsKey("error") || response.status() / 100 != 2) {
            String error = values.getOrDefault("error", "HTTP " + response.status());
            String description = values.get("error_description");
            throw new AuthException("The token endpoint refused the request: " + error + (description == null ? "" : " — " + description)
                    + (values.isEmpty() && !body.isEmpty() ? " — " + abbreviate(body) : ""));
        }
        String access = values.get("access_token");
        if (access == null || access.isBlank()) {
            throw new AuthException("The token endpoint " + tokenUrl + " answered without an access_token");
        }
        Long expiresAt = null;
        String expiresIn = values.get("expires_in");
        if (expiresIn != null) {
            try {
                expiresAt = now + (long) (Double.parseDouble(expiresIn) * 1000);
            } catch (NumberFormatException ignored) {
                // no expiry then
            }
        }
        Map<String, String> extra = new LinkedHashMap<>(values);
        for (String k : List.of("access_token", "token_type", "expires_in", "refresh_token", "scope", "id_token")) {
            extra.remove(k);
        }
        return new Token(access, values.getOrDefault("token_type", "Bearer"), expiresAt, values.get("refresh_token"), values.get("scope"),
                values.get("id_token"), Map.copyOf(extra));
    }

    private static void addExtra(Map<String, String> form, String extra) {
        if (extra == null || extra.isBlank()) {
            return;
        }
        for (String pair : extra.split("[&\n]")) {
            String p = pair.strip();
            int eq = p.indexOf('=');
            if (eq > 0) {
                form.put(p.substring(0, eq).strip(), p.substring(eq + 1).strip());
            }
        }
    }

    private static String encodeForm(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        form.forEach((k, v) -> {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(UrlEncoder.form(k, true)).append('=').append(UrlEncoder.form(Objects.requireNonNullElse(v, ""), true));
        });
        return sb.toString();
    }

    static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String randomUrlSafe(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
