package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;

import java.util.Collection;
import java.util.Map;

/** YAML (OpenAPI, Insomnia v5) read into Gson's tree, so every importer works on one shape. */
final class Yaml {

    private Yaml() {}

    static JsonElement parse(String text) {
        LoadSettings settings = LoadSettings.builder().setAllowDuplicateKeys(true).setMaxAliasesForCollections(200).setCodePointLimit(64 * 1024 * 1024).build();
        return toJson(new Load(settings).loadFromString(text));
    }

    private static JsonElement toJson(Object o) {
        if (o == null) {
            return JsonNull.INSTANCE;
        }
        if (o instanceof Map<?, ?> m) {
            JsonObject obj = new JsonObject();
            m.forEach((k, v) -> obj.add(String.valueOf(k), toJson(v)));
            return obj;
        }
        if (o instanceof Collection<?> c) {
            JsonArray arr = new JsonArray();
            c.forEach(v -> arr.add(toJson(v)));
            return arr;
        }
        if (o instanceof Number n) {
            return new JsonPrimitive(n);
        }
        if (o instanceof Boolean b) {
            return new JsonPrimitive(b);
        }
        if (o instanceof byte[] bytes) {
            return new JsonPrimitive(java.util.Base64.getEncoder().encodeToString(bytes));
        }
        return new JsonPrimitive(String.valueOf(o));
    }
}
