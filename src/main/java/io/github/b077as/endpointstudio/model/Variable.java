package io.github.b077as.endpointstudio.model;

/**
 * A variable of an environment, a collection or the globals.
 *
 * @param secret the value lives in the OS keystore; {@code value} is empty in the database and in exports
 */
public record Variable(String key, String value, Boolean enabled, Boolean secret, String description) {

    public Variable {
        key = key == null ? "" : key;
        value = value == null ? "" : value;
    }

    public boolean isEnabled() {
        return enabled == null || enabled;
    }

    public boolean isSecret() {
        return secret != null && secret;
    }

    public Variable withValue(String v) {
        return new Variable(key, v, enabled, secret, description);
    }
}
