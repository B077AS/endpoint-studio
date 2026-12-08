package io.github.b077as.endpointstudio.model;

/**
 * Saves a value of the response in a variable.
 *
 * @param source   jsonBody, xmlBody, header, cookie, status, body (regex, first group)
 * @param path     JSONPath, XPath, header/cookie name, or regex
 * @param variable the variable name
 * @param scope    local, environment, collection, global
 */
public record Capture(String id, Boolean enabled, String source, String path, String variable, String scope) {

    public boolean isEnabled() {
        return enabled == null || enabled;
    }
}
