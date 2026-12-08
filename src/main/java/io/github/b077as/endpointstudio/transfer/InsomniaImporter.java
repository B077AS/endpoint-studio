package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Variable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static io.github.b077as.endpointstudio.transfer.JsonUtil.arr;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.bool;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.obj;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.str;

/**
 * Insomnia exports: v4 (JSON, a flat list of resources linked by parentId) and v5 (YAML, a nested collection). Insomnia's
 * {@code {{ _.name }}} becomes {@code {{name}}}; template tags ({% … %}) are kept as text with a warning.
 */
final class InsomniaImporter {

    private InsomniaImporter() {}

    private static final Pattern INSOMNIA_VAR = Pattern.compile("\\{\\{\\s*_\\.([\\w.$-]+)\\s*}}");

    static boolean isV4(JsonObject o) {
        return "export".equals(str(o, "_type")) && o.has("resources");
    }

    static boolean isV5(JsonObject o) {
        return str(o, "type").startsWith("collection.insomnia.rest/");
    }

    static String vars(String s, Imported.Result result) {
        if (s == null) {
            return "";
        }
        if (s.contains("{%") && result.warnings.stream().noneMatch(w -> w.startsWith("Insomnia template tags"))) {
            result.warnings.add("Insomnia template tags ({% … %}) were kept as text; replace them with variables or built-ins like {{$guid}}");
        }
        return INSOMNIA_VAR.matcher(s).replaceAll("{{$1}}");
    }

    // ------------------------------------------------------------------------------------------------------------ v4

    static void importV4(JsonObject root, Imported.Result result) {
        Map<String, List<JsonObject>> children = new HashMap<>();
        List<JsonObject> workspaces = new ArrayList<>();
        List<JsonObject> environments = new ArrayList<>();
        for (JsonElement e : arr(root, "resources")) {
            JsonObject r = e.getAsJsonObject();
            switch (str(r, "_type")) {
                case "workspace" -> workspaces.add(r);
                case "environment" -> environments.add(r);
                case "request", "request_group" -> children.computeIfAbsent(str(r, "parentId"), k -> new ArrayList<>()).add(r);
                default -> { }
            }
        }
        for (List<JsonObject> list : children.values()) {
            list.sort((a, b) -> Double.compare(num(a, "metaSortKey"), num(b, "metaSortKey")));
        }
        for (JsonObject ws : workspaces) {
            List<Variable> base = new ArrayList<>();
            for (JsonObject env : environments) {
                if (str(env, "parentId").equals(str(ws, "_id"))) {
                    base.addAll(variables(obj(env, "data"), result));
                    for (JsonObject sub : environments) {
                        if (str(sub, "parentId").equals(str(env, "_id"))) {
                            result.environments.add(new Imported.Environment(str(sub, "name", "Environment"), str(sub, "color", null),
                                    variables(obj(sub, "data"), result)));
                        }
                    }
                }
            }
            ContainerSpec spec = new ContainerSpec(Auth.NONE, List.of(), base, null, str(ws, "description"));
            result.collections.add(new Imported.Collection(str(ws, "name", "Insomnia"), spec, nodesV4(str(ws, "_id"), children, result)));
        }
    }

    private static List<Imported.Node> nodesV4(String parent, Map<String, List<JsonObject>> children, Imported.Result result) {
        List<Imported.Node> out = new ArrayList<>();
        for (JsonObject r : children.getOrDefault(parent, List.of())) {
            if (str(r, "_type").equals("request_group")) {
                ContainerSpec spec = new ContainerSpec(auth(obj(r, "authentication"), result, false), headers(r, result), List.of(), null,
                        str(r, "description"));
                out.add(Imported.Node.folder(str(r, "name", "Folder"), spec, nodesV4(str(r, "_id"), children, result)));
            } else {
                out.add(Imported.Node.request(str(r, "name", "Request"), request(r, result)));
            }
        }
        return out;
    }

    private static double num(JsonObject o, String key) {
        try {
            return Double.parseDouble(str(o, key, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------------------------ v5

    static void importV5(JsonObject root, Imported.Result result) {
        List<Variable> base = new ArrayList<>();
        JsonObject envs = obj(root, "environments");
        if (envs != null) {
            base.addAll(variables(obj(envs, "data"), result));
            for (JsonElement sub : arr(envs, "subEnvironments")) {
                result.environments.add(new Imported.Environment(str(sub, "name", "Environment"), str(sub, "color", null),
                        variables(obj(sub, "data"), result)));
            }
        }
        ContainerSpec spec = new ContainerSpec(Auth.NONE, List.of(), base, null, "");
        result.collections.add(new Imported.Collection(str(root, "name", "Insomnia"), spec, nodesV5(arr(root, "collection"), result)));
    }

    private static List<Imported.Node> nodesV5(List<JsonElement> items, Imported.Result result) {
        List<Imported.Node> out = new ArrayList<>();
        for (JsonElement e : items) {
            JsonObject r = e.getAsJsonObject();
            if (r.has("children")) {
                ContainerSpec spec = new ContainerSpec(auth(obj(r, "authentication"), result, false), headers(r, result), List.of(), null, "");
                out.add(Imported.Node.folder(str(r, "name", "Folder"), spec, nodesV5(arr(r, "children"), result)));
            } else if (r.has("url")) {
                out.add(Imported.Node.request(str(r, "name", "Request"), request(r, result)));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------ shared

    private static RequestSpec request(JsonObject r, Imported.Result result) {
        String url = vars(str(r, "url"), result);
        List<KeyValue> params = new ArrayList<>();
        int q = url.indexOf('?');
        if (q >= 0) {
            for (String pair : url.substring(q + 1).split("&")) {
                if (!pair.isEmpty()) {
                    int eq = pair.indexOf('=');
                    params.add(eq < 0 ? KeyValue.of(pair, "") : KeyValue.of(pair.substring(0, eq), pair.substring(eq + 1)));
                }
            }
            url = url.substring(0, q);
        }
        for (JsonElement p : arr(r, "parameters")) {
            params.add(new KeyValue(vars(str(p, "name"), result), vars(str(p, "value"), result), !bool(p, "disabled", false), str(p, "description", null)));
        }
        List<KeyValue> pathVars = new ArrayList<>();
        for (JsonElement p : arr(r, "pathParameters")) {
            pathVars.add(KeyValue.of(str(p, "name"), vars(str(p, "value"), result)));
        }
        return new RequestSpec(RequestSpec.VERSION, str(r, "method", "GET"), url, params, pathVars, headers(r, result), body(obj(r, "body"), result),
                auth(obj(r, "authentication"), result, true), null, null, null, null, str(r, "description"), null, null);
    }

    private static List<KeyValue> headers(JsonObject r, Imported.Result result) {
        List<KeyValue> out = new ArrayList<>();
        for (JsonElement h : arr(r, "headers")) {
            out.add(new KeyValue(vars(str(h, "name"), result), vars(str(h, "value"), result), !bool(h, "disabled", false), str(h, "description", null)));
        }
        return out;
    }

    private static Body body(JsonObject b, Imported.Result result) {
        if (b == null) {
            return Body.NONE;
        }
        String mime = str(b, "mimeType").toLowerCase(Locale.ROOT);
        if (mime.contains("x-www-form-urlencoded")) {
            List<KeyValue> form = new ArrayList<>();
            for (JsonElement p : arr(b, "params")) {
                form.add(new KeyValue(vars(str(p, "name"), result), vars(str(p, "value"), result), !bool(p, "disabled", false), null));
            }
            return new Body("form", "", null, form, null, null, null, null);
        }
        if (mime.contains("multipart/form-data")) {
            List<MultipartPart> parts = new ArrayList<>();
            for (JsonElement p : arr(b, "params")) {
                boolean file = "file".equals(str(p, "type"));
                parts.add(new MultipartPart(vars(str(p, "name"), result), file ? "file" : "text", vars(str(p, "value"), result),
                        file && !str(p, "fileName").isEmpty() ? List.of(new FileRef(str(p, "fileName"), null)) : List.of(), null, null,
                        !bool(p, "disabled", false), null));
            }
            return new Body("multipart", "", null, null, parts, null, null, null);
        }
        if (mime.contains("graphql")) {
            String text = str(b, "text");
            try {
                JsonObject g = PostmanFormat.parse(text);
                JsonElement v = g.get("variables");
                return new Body("graphql", "", null, null, null, null,
                        new Body.Graphql(str(g, "query"), v == null || v.isJsonNull() ? "" : v.toString(), str(g, "operationName", null)), null);
            } catch (RuntimeException e) {
                return new Body("graphql", "", null, null, null, null, new Body.Graphql(text, "", null), null);
            }
        }
        if (!str(b, "fileName").isEmpty()) {
            return new Body("binary", "", null, null, null, new FileRef(str(b, "fileName"), null), null, null);
        }
        String text = vars(str(b, "text"), result);
        if (text.isEmpty() && mime.isEmpty()) {
            return Body.NONE;
        }
        String mode = mime.contains("json") ? "json" : mime.contains("xml") ? "xml" : mime.contains("html") ? "html" : "text";
        return new Body(mode, text, mode.equals("text") && !mime.isEmpty() && !mime.equals("text/plain") ? mime : null, null, null, null, null, null);
    }

    private static Auth auth(JsonObject a, Imported.Result result, boolean request) {
        if (a == null || a.isEmpty() || bool(a, "disabled", false)) {
            return Auth.INHERIT;
        }
        Map<String, String> f = new LinkedHashMap<>();
        String type = str(a, "type");
        switch (type) {
            case "none" -> {
                return request ? Auth.NONE : Auth.INHERIT;
            }
            case "basic", "digest", "ntlm" -> {
                f.put("username", vars(str(a, "username"), result));
                f.put("password", vars(str(a, "password"), result));
            }
            case "bearer" -> {
                f.put("token", vars(str(a, "token"), result));
                if (!str(a, "prefix").isEmpty()) {
                    f.put("prefix", str(a, "prefix"));
                }
            }
            case "apikey" -> {
                f.put("key", vars(str(a, "key"), result));
                f.put("value", vars(str(a, "value"), result));
                f.put("in", "queryParams".equals(str(a, "addTo")) ? "query" : "cookie".equals(str(a, "addTo")) ? "cookie" : "header");
            }
            case "iam" -> {
                type = "awsv4";
                f.put("accessKey", vars(str(a, "accessKeyId"), result));
                f.put("secretKey", vars(str(a, "secretAccessKey"), result));
                f.put("sessionToken", vars(str(a, "sessionToken"), result));
                f.put("region", vars(str(a, "region"), result));
                f.put("service", vars(str(a, "service"), result));
            }
            case "oauth2" -> {
                f.put("grantType", switch (str(a, "grantType")) {
                    case "authorization_code" -> "authorization_code";
                    case "password" -> "password";
                    case "refresh_token" -> "refresh_token";
                    default -> "client_credentials";
                });
                f.put("tokenUrl", vars(str(a, "accessTokenUrl"), result));
                f.put("authUrl", vars(str(a, "authorizationUrl"), result));
                f.put("clientId", vars(str(a, "clientId"), result));
                f.put("clientSecret", vars(str(a, "clientSecret"), result));
                f.put("scope", vars(str(a, "scope"), result));
                f.put("redirectUri", vars(str(a, "redirectUrl"), result));
                f.put("username", vars(str(a, "username"), result));
                f.put("password", vars(str(a, "password"), result));
                f.put("pkce", String.valueOf(bool(a, "usePkce", false)));
                f.put("clientAuth", "body".equals(str(a, "credentialsInBody")) || bool(a, "credentialsInBody", false) ? "body" : "basic");
            }
            default -> {
                result.warnings.add("Insomnia authentication \"" + type + "\" is not supported and was left out");
                return Auth.INHERIT;
            }
        }
        return new Auth(type, f);
    }

    private static List<Variable> variables(JsonObject data, Imported.Result result) {
        List<Variable> out = new ArrayList<>();
        if (data == null) {
            return out;
        }
        flatten("", data, out, result);
        return out;
    }

    /** Insomnia environments are nested JSON; {{ _.a.b }} reads a.b, which becomes a variable named a.b. */
    private static void flatten(String prefix, JsonObject o, List<Variable> out, Imported.Result result) {
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            String key = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            JsonElement v = e.getValue();
            if (v.isJsonObject()) {
                flatten(key, v.getAsJsonObject(), out, result);
            } else {
                out.add(new Variable(key, v.isJsonPrimitive() ? vars(v.getAsString(), result) : v.toString(), true, false, null));
            }
        }
    }
}
