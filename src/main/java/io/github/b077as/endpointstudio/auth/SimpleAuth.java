package io.github.b077as.endpointstudio.auth;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.model.Auth;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** The schemes that only add a header or a parameter: Basic, Bearer and API key. */
public final class SimpleAuth {

    private SimpleAuth() {}

    /** RFC 7617 with UTF-8. A colon in the username cannot be represented, so it is refused. */
    public static void basic(PreparedRequest request, Auth auth) {
        String user = auth.get("username");
        if (user.indexOf(':') >= 0) {
            throw new AuthException("A Basic auth username cannot contain a colon (\":\")");
        }
        String token = Base64.getEncoder().encodeToString((user + ":" + auth.get("password")).getBytes(StandardCharsets.UTF_8));
        request.setHeader("Authorization", "Basic " + token);
    }

    public static void bearer(PreparedRequest request, Auth auth) {
        String token = auth.get("token").strip();
        if (token.isEmpty()) {
            throw new AuthException("The bearer token is empty");
        }
        String prefix = auth.get("prefix", "Bearer").strip();
        request.setHeader("Authorization", prefix.isEmpty() ? token : prefix + " " + token);
    }

    /** An API key in a header (replacing one with the same name), the query or a cookie. */
    public static void apiKey(PreparedRequest request, Auth auth) {
        String key = auth.get("key").strip();
        if (key.isEmpty()) {
            throw new AuthException("The API key has no name");
        }
        String value = auth.get("value");
        switch (auth.get("in", "header")) {
            case "query" -> request.query.add(new PreparedRequest.QueryPair(UrlEncoder.queryKey(key), UrlEncoder.queryValue(value), true));
            case "cookie" -> {
                String existing = request.header("Cookie");
                request.setHeader("Cookie", (existing == null || existing.isBlank() ? "" : existing + "; ") + key + "=" + value);
            }
            default -> request.setHeader(key, value);
        }
    }
}
