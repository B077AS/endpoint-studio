package io.github.b077as.endpointstudio.auth;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Auth;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuth2Test {

    /** A token endpoint that records what it was asked and answers with what the test set. */
    private static class FakeEndpoint implements OAuth2.TokenEndpoint {
        final List<Map<String, String>> forms = new ArrayList<>();
        final List<List<Header>> headers = new ArrayList<>();
        String answer = "{\"access_token\":\"T1\",\"token_type\":\"bearer\",\"expires_in\":3600,\"refresh_token\":\"R1\"}";
        int status = 200;

        @Override
        public OAuth2.EndpointResponse post(String url, List<Header> h, String body) {
            Map<String, String> form = new LinkedHashMap<>();
            for (String pair : body.split("&")) {
                int eq = pair.indexOf('=');
                form.put(UrlEncoder.decode(pair.substring(0, eq), true), UrlEncoder.decode(pair.substring(eq + 1), true));
            }
            forms.add(form);
            headers.add(h);
            return new OAuth2.EndpointResponse(status, "application/json", answer);
        }
    }

    private static Auth auth(String... kv) {
        Map<String, String> m = new HashMap<>();
        m.put("tokenUrl", "https://auth.test/token");
        m.put("clientId", "my client");
        m.put("clientSecret", "s:cret");
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return new Auth("oauth2", m);
    }

    @Test
    void clientCredentialsWithBasicClientAuthAndCaching() {
        AtomicLong now = new AtomicLong(1_000_000);
        OAuth2 oauth = new OAuth2(null, now::get);
        FakeEndpoint endpoint = new FakeEndpoint();
        Auth a = auth("grantType", "client_credentials", "scope", "read write", "audience", "api");
        OAuth2.Token t = oauth.token(a, endpoint, null, false);
        assertEquals("T1", t.accessToken());
        assertEquals(1_000_000 + 3_600_000, t.expiresAt());
        assertEquals(Map.of("grant_type", "client_credentials", "scope", "read write", "audience", "api"), endpoint.forms.getFirst());
        // RFC 6749 §2.3.1: "my client" and "s:cret" are form-encoded before Base64
        String basic = Header.first(endpoint.headers.getFirst(), "Authorization").orElseThrow();
        assertEquals("Basic " + java.util.Base64.getEncoder().encodeToString("my+client:s%3Acret".getBytes()), basic);
        assertSame(t, oauth.token(a, endpoint, null, false), "cached");
        assertEquals(1, endpoint.forms.size());
    }

    @Test
    void anExpiredTokenIsRefreshedAndKeepsItsRefreshToken() {
        AtomicLong now = new AtomicLong(0);
        OAuth2 oauth = new OAuth2(null, now::get);
        FakeEndpoint endpoint = new FakeEndpoint();
        Auth a = auth("grantType", "password", "username", "ana", "password", "pw");
        oauth.token(a, endpoint, null, false);
        assertEquals("password", endpoint.forms.getFirst().get("grant_type"));
        assertEquals("ana", endpoint.forms.getFirst().get("username"));
        now.set(3_600_000);
        endpoint.answer = "{\"access_token\":\"T2\",\"expires_in\":60}";
        OAuth2.Token refreshed = oauth.token(a, endpoint, null, false);
        assertEquals("refresh_token", endpoint.forms.get(1).get("grant_type"));
        assertEquals("R1", endpoint.forms.get(1).get("refresh_token"));
        assertEquals("T2", refreshed.accessToken());
        assertEquals("R1", refreshed.refreshToken(), "servers that return no new refresh token keep the old one");
    }

    @Test
    void aFailedRefreshFallsBackToTheGrant() {
        AtomicLong now = new AtomicLong(0);
        OAuth2 oauth = new OAuth2(null, now::get);
        FakeEndpoint endpoint = new FakeEndpoint();
        Auth a = auth("grantType", "client_credentials");
        oauth.token(a, endpoint, null, false);
        now.set(10_000_000);
        FakeEndpoint failing = new FakeEndpoint() {
            int calls;

            @Override
            public OAuth2.EndpointResponse post(String url, List<Header> h, String body) {
                calls++;
                if (calls == 1) {
                    return new OAuth2.EndpointResponse(400, "application/json", "{\"error\":\"invalid_grant\"}");
                }
                return super.post(url, h, body);
            }
        };
        failing.answer = "{\"access_token\":\"T3\"}";
        assertEquals("T3", oauth.token(a, failing, null, false).accessToken());
    }

    @Test
    void authorizationCodeWithPkceAndState() {
        OAuth2 oauth = new OAuth2(null);
        FakeEndpoint endpoint = new FakeEndpoint();
        Auth a = auth("grantType", "authorization_code", "authUrl", "https://auth.test/authorize?prompt=login",
                "redirectUri", "http://127.0.0.1:9999/cb", "scope", "openid");
        String[] seenUrl = new String[1];
        OAuth2.Token t = oauth.token(a, endpoint, (url, redirect) -> {
            seenUrl[0] = url;
            Map<String, String> q = new HashMap<>();
            for (UrlParts.QueryParam p : UrlParts.parseQuery(UrlParts.parse(url).query())) {
                q.put(p.key(), UrlEncoder.decode(p.value(), true));
            }
            assertEquals("S256", q.get("code_challenge_method"));
            assertEquals("login", q.get("prompt"));
            return redirect + "?code=abc&state=" + q.get("state");
        }, false);
        assertEquals("T1", t.accessToken());
        Map<String, String> exchange = endpoint.forms.getFirst();
        assertEquals("authorization_code", exchange.get("grant_type"));
        assertEquals("abc", exchange.get("code"));
        assertEquals("http://127.0.0.1:9999/cb", exchange.get("redirect_uri"));
        String verifier = exchange.get("code_verifier");
        assertNotNull(verifier);
        assertTrue(seenUrl[0].contains("code_challenge=" + OAuth2.challenge(verifier)), "the challenge is the verifier's SHA-256");
    }

    @Test
    void authorizationErrorsAndWrongState() {
        OAuth2 oauth = new OAuth2(null);
        Auth a = auth("grantType", "authorization_code", "authUrl", "https://auth.test/authorize");
        AuthException denied = assertThrows(AuthException.class, () -> oauth.token(a, new FakeEndpoint(),
                (url, redirect) -> redirect + "?error=access_denied&error_description=User+said+no", false));
        assertTrue(denied.getMessage().contains("access_denied — User said no"), denied.getMessage());
        assertThrows(AuthException.class, () -> oauth.token(a, new FakeEndpoint(), (url, redirect) -> redirect + "?code=x&state=forged", false));
    }

    @Test
    void tokenResponsesInJsonFormOrError() {
        OAuth2.Token form = OAuth2.parse(new OAuth2.EndpointResponse(200, "application/x-www-form-urlencoded",
                "access_token=gho_x&scope=repo&token_type=bearer"), "u", 0);
        assertEquals("gho_x", form.accessToken());
        assertEquals("repo", form.scope());
        AuthException e = assertThrows(AuthException.class, () -> OAuth2.parse(new OAuth2.EndpointResponse(401, "application/json",
                "{\"error\":\"invalid_client\",\"error_description\":\"bad secret\"}"), "u", 0));
        assertTrue(e.getMessage().contains("invalid_client — bad secret"));
        assertThrows(AuthException.class, () -> OAuth2.parse(new OAuth2.EndpointResponse(200, "application/json", "{}"), "u", 0));
    }

    @Test
    void applyingTheToken() {
        OAuth2.Token t = new OAuth2.Token("abc", "bearer", null, null, null, null, Map.of());
        UrlParts u = UrlParts.parse("https://api.test/x");
        PreparedRequest r = new PreparedRequest("GET", u, "/x");
        OAuth2.apply(r, auth(), t);
        assertEquals("Bearer abc", r.header("Authorization"));
        OAuth2.apply(r, auth("addTo", "query"), t);
        assertEquals("/x?access_token=abc", r.target());
    }

    @Test
    void publicClientsAndBodyClientAuth() {
        OAuth2 oauth = new OAuth2(null);
        FakeEndpoint endpoint = new FakeEndpoint();
        oauth.token(auth("clientSecret", "", "grantType", "client_credentials"), endpoint, null, true);
        assertEquals("my client", endpoint.forms.getFirst().get("client_id"));
        oauth.token(auth("clientAuth", "body", "grantType", "client_credentials", "extraParams", "foo=bar&x=1"), endpoint, null, true);
        assertEquals("s:cret", endpoint.forms.get(1).get("client_secret"));
        assertEquals("bar", endpoint.forms.get(1).get("foo"));
    }
}
