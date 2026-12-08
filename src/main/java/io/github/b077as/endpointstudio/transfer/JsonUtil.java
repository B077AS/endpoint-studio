package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;

/** Forgiving reads of foreign JSON: a missing field or a wrong type gives a default instead of an exception. */
final class JsonUtil {

    private JsonUtil() {}

    static String str(JsonElement o, String key) {
        return str(o, key, "");
    }

    static String str(JsonElement o, String key, String fallback) {
        if (o == null || !o.isJsonObject()) {
            return fallback;
        }
        JsonElement v = o.getAsJsonObject().get(key);
        if (v == null || v.isJsonNull()) {
            return fallback;
        }
        if (v.isJsonPrimitive()) {
            return v.getAsString();
        }
        return v.toString();
    }

    static boolean bool(JsonElement o, String key, boolean fallback) {
        if (o == null || !o.isJsonObject()) {
            return fallback;
        }
        JsonElement v = o.getAsJsonObject().get(key);
        if (v == null || !v.isJsonPrimitive()) {
            return fallback;
        }
        JsonPrimitive p = v.getAsJsonPrimitive();
        return p.isBoolean() ? p.getAsBoolean() : "true".equalsIgnoreCase(p.getAsString());
    }

    static JsonObject obj(JsonElement o, String key) {
        if (o == null || !o.isJsonObject()) {
            return null;
        }
        JsonElement v = o.getAsJsonObject().get(key);
        return v != null && v.isJsonObject() ? v.getAsJsonObject() : null;
    }

    static List<JsonElement> arr(JsonElement o, String key) {
        if (o == null || !o.isJsonObject()) {
            return List.of();
        }
        JsonElement v = o.getAsJsonObject().get(key);
        if (v == null || !v.isJsonArray()) {
            return List.of();
        }
        List<JsonElement> out = new ArrayList<>();
        v.getAsJsonArray().forEach(out::add);
        return out;
    }

    static JsonArray array(JsonElement e) {
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    /** Postman scripts are arrays of lines or one string. */
    static String lines(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "";
        }
        if (e.isJsonArray()) {
            List<String> l = new ArrayList<>();
            e.getAsJsonArray().forEach(x -> l.add(x.isJsonPrimitive() ? x.getAsString() : x.toString()));
            return String.join("\n", l);
        }
        return e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }
}
