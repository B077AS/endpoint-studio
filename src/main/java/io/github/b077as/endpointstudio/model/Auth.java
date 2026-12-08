package io.github.b077as.endpointstudio.model;

import java.util.Map;

/**
 * Authentication of a request, folder or collection. Each type reads its own fields (all text, so variables work everywhere):
 *
 * <ul>
 *   <li>{@code inherit}: use the parent's; {@code none}</li>
 *   <li>{@code basic}: username, password</li>
 *   <li>{@code bearer}: token, prefix (default "Bearer")</li>
 *   <li>{@code apikey}: key, value, in (header | query | cookie)</li>
 *   <li>{@code digest}: username, password, algorithm (blank = from the challenge)</li>
 *   <li>{@code oauth2}: grantType (client_credentials | password | authorization_code | refresh_token), tokenUrl, authUrl, clientId,
 *       clientSecret, scope, audience, resource, username, password, redirectUri, pkce (true|false), clientAuth (basic | body),
 *       headerPrefix (default "Bearer"), addTo (header | query), extraParams (k=v&k2=v2)</li>
 *   <li>{@code awsv4}: accessKey, secretKey, sessionToken, region, service, unsignedPayload (true|false)</li>
 *   <li>{@code oauth1}: consumerKey, consumerSecret, token, tokenSecret, signatureMethod, realm, addTo (header | query | body)</li>
 *   <li>{@code ntlm}: username, password, domain, workstation</li>
 * </ul>
 */
public record Auth(String type, Map<String, String> fields) {

    public static final Auth INHERIT = new Auth("inherit", Map.of());
    public static final Auth NONE = new Auth("none", Map.of());

    public Auth {
        type = type == null || type.isBlank() ? "inherit" : type;
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }

    public String get(String name) {
        String v = fields.get(name);
        return v == null ? "" : v;
    }

    public String get(String name, String fallback) {
        String v = fields.get(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    public boolean isInherit() {
        return "inherit".equals(type);
    }
}
