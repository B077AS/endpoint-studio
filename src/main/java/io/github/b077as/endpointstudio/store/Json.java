package io.github.b077as.endpointstudio.store;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** The one Gson setup used for the database documents, the RPC codec and exports, so they agree on field names and nulls. */
public final class Json {

    private Json() {}

    /** Nulls are left out; records are supported natively by Gson. */
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** For exports people read: indented. */
    public static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    public static String write(Object o) {
        return GSON.toJson(o);
    }

    public static <T> T read(String json, Class<T> type) {
        return GSON.fromJson(json, type);
    }

    public static JsonObject object(String json) {
        if (json == null || json.isBlank()) {
            return new JsonObject();
        }
        JsonElement e = JsonParser.parseString(json);
        return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }
}
