package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.b077as.endpointstudio.transfer.JsonUtil.arr;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.obj;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.str;

/** HAR 1.2 (a browser's Network tab "Save all as HAR"): every entry becomes a request. Headers the app adds itself are left out. */
final class HarImporter {

    private HarImporter() {}

    /** Added by Endpoint Studio, or HTTP/2 pseudo-headers: importing them would only duplicate them. */
    private static final Set<String> SKIP = Set.of("host", "content-length", "connection", "accept-encoding");

    static boolean isHar(JsonObject o) {
        JsonObject log = obj(o, "log");
        return log != null && log.has("entries");
    }

    static void importHar(JsonObject root, Imported.Result result) {
        List<Imported.Node> requests = new ArrayList<>();
        for (JsonElement entry : arr(obj(root, "log"), "entries")) {
            JsonObject r = obj(entry, "request");
            if (r == null) {
                continue;
            }
            String url = str(r, "url");
            int q = url.indexOf('?');
            String base = q < 0 ? url : url.substring(0, q);
            List<KeyValue> params = new ArrayList<>();
            for (JsonElement p : arr(r, "queryString")) {
                params.add(KeyValue.of(str(p, "name"), str(p, "value")));
            }
            List<KeyValue> headers = new ArrayList<>();
            for (JsonElement h : arr(r, "headers")) {
                String name = str(h, "name");
                if (!name.startsWith(":") && !SKIP.contains(name.toLowerCase(Locale.ROOT))) {
                    headers.add(KeyValue.of(name, str(h, "value")));
                }
            }
            Body body = Body.NONE;
            JsonObject post = obj(r, "postData");
            if (post != null) {
                String mime = str(post, "mimeType").toLowerCase(Locale.ROOT);
                if (mime.contains("x-www-form-urlencoded") && !arr(post, "params").isEmpty()) {
                    List<KeyValue> form = new ArrayList<>();
                    arr(post, "params").forEach(p -> form.add(KeyValue.of(str(p, "name"), str(p, "value"))));
                    body = new Body("form", "", null, form, null, null, null, null);
                } else {
                    String text = str(post, "text");
                    String mode = mime.contains("json") ? "json" : mime.contains("xml") ? "xml" : "text";
                    body = Body.raw(mode, text);
                }
                headers.removeIf(h -> h.key().equalsIgnoreCase("Content-Type") && !h.value().toLowerCase(Locale.ROOT).contains("multipart"));
            }
            String method = str(r, "method", "GET");
            String path = base.replaceFirst("^[a-z]+://[^/]+", "");
            RequestSpec spec = new RequestSpec(RequestSpec.VERSION, method, base, params, null, headers, body, null, null, null, null, null, null, null, null);
            requests.add(Imported.Node.request(method + " " + (path.isEmpty() ? "/" : path), spec));
        }
        result.collections.add(new Imported.Collection("HAR import", ContainerSpec.EMPTY, requests));
    }
}
