package io.github.b077as.endpointstudio.http.body;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** A parsed Content-Type: {@code type/subtype; name=value}. Parameter names are lower case; quoted values are unquoted. */
public record MediaType(String type, String subtype, Map<String, String> params) {

    public static final MediaType OCTET_STREAM = new MediaType("application", "octet-stream", Map.of());

    public static MediaType parse(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String[] parts = splitParams(header);
        String essence = parts[0].trim().toLowerCase(Locale.ROOT);
        int slash = essence.indexOf('/');
        String type = slash < 0 ? essence : essence.substring(0, slash).trim();
        String subtype = slash < 0 ? "" : essence.substring(slash + 1).trim();
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i].trim();
            int eq = p.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = p.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = p.substring(eq + 1).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
            }
            params.putIfAbsent(name, value);
        }
        return new MediaType(type, subtype, Map.copyOf(params));
    }

    /** Splits on semicolons that are not inside quotes. */
    private static String[] splitParams(String header) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < header.length(); i++) {
            char c = header.charAt(i);
            if (c == '"' && (i == 0 || header.charAt(i - 1) != '\\')) {
                quoted = !quoted;
            }
            if (c == ';' && !quoted) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts.toArray(String[]::new);
    }

    public String essence() {
        return subtype.isEmpty() ? type : type + "/" + subtype;
    }

    public String param(String name) {
        return params.get(name.toLowerCase(Locale.ROOT));
    }

    public boolean isJson() {
        return (type.equals("application") || type.equals("text")) && (subtype.equals("json") || subtype.endsWith("+json")
                || subtype.equals("x-json") || subtype.equals("ld+json") || subtype.equals("problem+json") || subtype.equals("x-ndjson")
                || subtype.equals("ndjson") || subtype.equals("jsonl"));
    }

    public boolean isXml() {
        return (type.equals("application") || type.equals("text")) && (subtype.equals("xml") || subtype.endsWith("+xml"));
    }

    public boolean isHtml() {
        return type.equals("text") && subtype.equals("html") || subtype.equals("xhtml+xml");
    }

    public boolean isImage() {
        return type.equals("image");
    }

    /** Whether the body is meant to be read as text. */
    public boolean isText() {
        if (type.equals("text") || isJson() || isXml()) {
            return true;
        }
        if (type.equals("application")) {
            return switch (subtype) {
                case "javascript", "x-javascript", "ecmascript", "x-www-form-urlencoded", "graphql", "yaml", "x-yaml", "toml",
                     "sql", "csv", "x-sh", "x-httpd-php", "rtf", "soap+xml", "manifest+json", "vnd.api+json" -> true;
                default -> subtype.endsWith("+yaml") || subtype.endsWith("+text");
            };
        }
        return type.equals("image") && subtype.equals("svg+xml");
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(essence());
        params.forEach((k, v) -> sb.append("; ").append(k).append('=').append(v));
        return sb.toString();
    }
}
