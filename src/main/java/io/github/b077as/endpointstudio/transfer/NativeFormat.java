package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.store.Json;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static io.github.b077as.endpointstudio.transfer.JsonUtil.arr;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.obj;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.str;

/**
 * Endpoint Studio's own export: {@code {"format": "endpoint-studio", "version": 1, "collections": [...], "environments": [...],
 * "globals": [...]}}. Collections hold their documents exactly as stored, so nothing is lost on a round trip; secrets are empty.
 */
final class NativeFormat {

    private NativeFormat() {}

    static final String FORMAT = "endpoint-studio";
    static final int VERSION = 1;

    static boolean isNative(JsonObject o) {
        return FORMAT.equals(str(o, "format"));
    }

    static JsonObject write(List<Imported.Collection> collections, List<Imported.Environment> envs, List<io.github.b077as.endpointstudio.model.Variable> globals) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("version", VERSION);
        root.addProperty("exportedAt", Instant.now().toString());
        JsonArray cs = new JsonArray();
        for (Imported.Collection c : collections) {
            JsonObject o = new JsonObject();
            o.addProperty("name", c.name());
            o.add("data", Json.GSON.toJsonTree(c.spec()));
            o.add("items", nodes(c.items()));
            cs.add(o);
        }
        root.add("collections", cs);
        JsonArray es = new JsonArray();
        for (Imported.Environment e : envs) {
            JsonObject o = new JsonObject();
            o.addProperty("name", e.name());
            if (e.color() != null) {
                o.addProperty("color", e.color());
            }
            o.add("variables", Json.GSON.toJsonTree(e.variables()));
            es.add(o);
        }
        root.add("environments", es);
        root.add("globals", Json.GSON.toJsonTree(globals));
        return root;
    }

    private static JsonArray nodes(List<Imported.Node> nodes) {
        JsonArray out = new JsonArray();
        for (Imported.Node n : nodes) {
            JsonObject o = new JsonObject();
            o.addProperty("kind", n.kind());
            o.addProperty("name", n.name());
            if (n.kind().equals("folder")) {
                o.add("data", Json.GSON.toJsonTree(n.container()));
                o.add("items", nodes(n.children()));
            } else {
                o.addProperty("protocol", n.protocol());
                o.add("data", Json.GSON.toJsonTree(n.request()));
            }
            out.add(o);
        }
        return out;
    }

    static void read(JsonObject root, Imported.Result result) {
        if (root.has("version") && root.get("version").getAsInt() > VERSION) {
            result.warnings.add("This export was made by a newer version of Endpoint Studio; some parts may be missing");
        }
        for (JsonElement c : arr(root, "collections")) {
            ContainerSpec spec = Json.GSON.fromJson(obj(c, "data") == null ? new JsonObject() : obj(c, "data"), ContainerSpec.class);
            result.collections.add(new Imported.Collection(str(c, "name", "Collection"), spec, readNodes(arr(c, "items"))));
        }
        for (JsonElement e : arr(root, "environments")) {
            result.environments.add(new Imported.Environment(str(e, "name", "Environment"), str(e, "color", null),
                    Transfer.variables(e.getAsJsonObject().get("variables"))));
        }
        result.globals.addAll(Transfer.variables(root.get("globals")));
    }

    private static List<Imported.Node> readNodes(List<JsonElement> items) {
        List<Imported.Node> out = new ArrayList<>();
        for (JsonElement n : items) {
            JsonObject data = obj(n, "data") == null ? new JsonObject() : obj(n, "data");
            if ("folder".equals(str(n, "kind"))) {
                out.add(Imported.Node.folder(str(n, "name", "Folder"), Json.GSON.fromJson(data, ContainerSpec.class), readNodes(arr(n, "items"))));
            } else {
                RequestSpec spec = Json.GSON.fromJson(data, RequestSpec.class);
                out.add(new Imported.Node("request", str(n, "name", "Request"), str(n, "protocol", spec.isSoap() ? "soap" : "http"), spec, null, List.of()));
            }
        }
        return out;
    }
}
