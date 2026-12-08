package io.github.b077as.endpointstudio.model;

/**
 * One row of a table: query parameter, path variable, header, form field. {@code enabled} null means enabled (rows from older files and
 * imports often leave it out).
 */
public record KeyValue(String key, String value, Boolean enabled, String description) {

    public KeyValue {
        key = key == null ? "" : key;
        value = value == null ? "" : value;
    }

    public static KeyValue of(String key, String value) {
        return new KeyValue(key, value, true, null);
    }

    public boolean isEnabled() {
        return enabled == null || enabled;
    }

    /** A row the user left blank (the empty last line of a table) is skipped when sending. */
    public boolean isBlank() {
        return key.isBlank() && value.isBlank();
    }
}
