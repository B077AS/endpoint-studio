package io.github.b077as.endpointstudio.transfer;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Variable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.b077as.endpointstudio.transfer.JsonUtil.arr;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.bool;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.obj;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.str;

/**
 * OpenAPI 3.0/3.1 and Swagger 2.0 (JSON or YAML) to a collection: one folder per tag, one request per operation. The first server
 * becomes the {@code baseUrl} collection variable (server variables filled with their defaults), path parameters become {@code :name},
 * required query parameters are on and optional ones off, and request bodies get an example built from the schema (examples, defaults
 * and enums first). Local {@code $ref}s are followed; external files are not fetched (a warning says so).
 */
final class OpenApiImporter {

    private OpenApiImporter() {}

    private static final List<String> METHODS = List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    static boolean isOpenApi(JsonObject o) {
        return o.has("openapi") || o.has("swagger");
    }

    static void importSpec(JsonObject root, Imported.Result result) {
        boolean swagger2 = root.has("swagger");
        JsonObject info = obj(root, "info");
        String title = str(info, "title", "API");

        String baseUrl;
        if (swagger2) {
            List<JsonElement> schemes = arr(root, "schemes");
            String scheme = schemes.isEmpty() ? "https" : schemes.getFirst().getAsString();
            baseUrl = str(root, "host").isEmpty() ? "" : scheme + "://" + str(root, "host") + str(root, "basePath");
        } else {
            List<JsonElement> servers = arr(root, "servers");
            baseUrl = servers.isEmpty() ? "" : serverUrl(servers.getFirst().getAsJsonObject());
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        List<Variable> vars = new ArrayList<>(List.of(new Variable("baseUrl", baseUrl, true, false, "From the API's servers")));
        Auth collectionAuth = securityAuth(root, swagger2, vars);

        Map<String, List<Imported.Node>> byTag = new LinkedHashMap<>();
        List<Imported.Node> untagged = new ArrayList<>();
        JsonObject paths = obj(root, "paths");
        if (paths != null) {
            for (Map.Entry<String, JsonElement> p : paths.entrySet()) {
                JsonObject item = resolve(root, p.getValue()).getAsJsonObject();
                List<JsonElement> shared = arr(item, "parameters");
                for (String method : METHODS) {
                    if (!item.has(method)) {
                        continue;
                    }
                    JsonObject op = resolve(root, item.get(method)).getAsJsonObject();
                    RequestSpec spec = operation(root, swagger2, p.getKey(), method, op, shared, result);
                    String name = str(op, "summary", str(op, "operationId", method.toUpperCase(Locale.ROOT) + " " + p.getKey()));
                    Imported.Node node = Imported.Node.request(name, spec);
                    List<JsonElement> tags = arr(op, "tags");
                    if (tags.isEmpty()) {
                        untagged.add(node);
                    } else {
                        byTag.computeIfAbsent(tags.getFirst().getAsString(), k -> new ArrayList<>()).add(node);
                    }
                }
            }
        }
        List<Imported.Node> items = new ArrayList<>();
        byTag.forEach((tag, nodes) -> items.add(Imported.Node.folder(tag, ContainerSpec.EMPTY, nodes)));
        items.addAll(untagged);
        result.collections.add(new Imported.Collection(title, new ContainerSpec(collectionAuth, List.of(), vars, null, str(info, "description")), items));
    }

    private static String serverUrl(JsonObject server) {
        String url = str(server, "url");
        JsonObject variables = obj(server, "variables");
        if (variables != null) {
            for (Map.Entry<String, JsonElement> v : variables.entrySet()) {
                url = url.replace("{" + v.getKey() + "}", str(v.getValue(), "default"));
            }
        }
        return url;
    }

    private static RequestSpec operation(JsonObject root, boolean swagger2, String path, String method, JsonObject op, List<JsonElement> shared,
                                         Imported.Result result) {
        String url = "{{baseUrl}}" + path.replaceAll("\\{([^}/]+)}", ":$1");
        List<KeyValue> params = new ArrayList<>();
        List<KeyValue> pathVars = new ArrayList<>();
        List<KeyValue> headers = new ArrayList<>();
        Map<String, JsonObject> all = new LinkedHashMap<>();
        for (JsonElement p : shared) {
            JsonObject r = resolve(root, p).getAsJsonObject();
            all.put(str(r, "in") + ":" + str(r, "name"), r);
        }
        for (JsonElement p : arr(op, "parameters")) {
            JsonObject r = resolve(root, p).getAsJsonObject();
            all.put(str(r, "in") + ":" + str(r, "name"), r);
        }
        Body body = Body.NONE;
        List<KeyValue> formFields = new ArrayList<>();
        for (JsonObject p : all.values()) {
            String name = str(p, "name");
            String example = paramExample(root, p, swagger2);
            boolean required = bool(p, "required", false);
            String desc = str(p, "description", null);
            switch (str(p, "in")) {
                case "query" -> params.add(new KeyValue(name, example, required, desc));
                case "path" -> pathVars.add(new KeyValue(name, example, true, desc));
                case "header" -> headers.add(new KeyValue(name, example, required, desc));
                case "body" -> body = Body.raw("json", pretty(example(root, obj(p, "schema"), 0, new HashSet<>())));
                case "formData" -> formFields.add(new KeyValue(name, example, required, desc));
                default -> { }
            }
        }
        if (!formFields.isEmpty()) {
            body = new Body("form", "", null, formFields, null, null, null, null);
        }
        JsonObject requestBody = op.has("requestBody") ? resolve(root, op.get("requestBody")).getAsJsonObject() : null;
        if (requestBody != null) {
            JsonObject content = obj(requestBody, "content");
            if (content != null && !content.isEmpty()) {
                String type = content.has("application/json") ? "application/json"
                        : content.keySet().stream().filter(k -> k.contains("json")).findFirst().orElse(content.keySet().iterator().next());
                JsonObject media = obj(content, type);
                JsonElement ex = media == null ? null : media.has("example") ? media.get("example") : firstExample(root, media);
                JsonElement value = ex != null ? ex : example(root, obj(media, "schema"), 0, new HashSet<>());
                String lower = type.toLowerCase(Locale.ROOT);
                if (lower.contains("json")) {
                    body = new Body("json", pretty(value), lower.equals("application/json") ? null : type, null, null, null, null, null);
                } else if (lower.contains("x-www-form-urlencoded") && value.isJsonObject()) {
                    List<KeyValue> fields = new ArrayList<>();
                    value.getAsJsonObject().entrySet().forEach(e -> fields.add(KeyValue.of(e.getKey(), text(e.getValue()))));
                    body = new Body("form", "", null, fields, null, null, null, null);
                } else if (lower.contains("multipart") && value.isJsonObject()) {
                    List<MultipartPart> parts = new ArrayList<>();
                    JsonObject props = obj(resolve(root, obj(media, "schema")), "properties");
                    value.getAsJsonObject().entrySet().forEach(e -> {
                        JsonObject ps = props == null ? null : resolve(root, props.get(e.getKey())).getAsJsonObject();
                        boolean file = ps != null && "binary".equals(str(ps, "format"));
                        parts.add(new MultipartPart(e.getKey(), file ? "file" : "text", file ? "" : text(e.getValue()), List.of(), null, null, true, null));
                    });
                    body = new Body("multipart", "", null, null, parts, null, null, null);
                } else if (lower.contains("xml")) {
                    body = new Body("xml", "", type.equals("application/xml") ? null : type, null, null, null, null, null);
                } else if (lower.contains("octet-stream")) {
                    body = new Body("binary", "", type, null, null, null, null, null);
                } else {
                    body = new Body("text", text(value), type, null, null, null, null, null);
                }
            }
        }
        Auth auth = op.has("security") && arr(op, "security").isEmpty() ? Auth.NONE : Auth.INHERIT;
        String description = str(op, "description");
        return new RequestSpec(RequestSpec.VERSION, method.toUpperCase(Locale.ROOT), url, params, pathVars, headers, body, auth, null, null,
                null, null, description, null, null);
    }

    private static JsonElement firstExample(JsonObject root, JsonObject media) {
        JsonObject examples = obj(media, "examples");
        if (examples == null || examples.isEmpty()) {
            return null;
        }
        JsonElement first = resolve(root, examples.entrySet().iterator().next().getValue());
        return first.isJsonObject() && first.getAsJsonObject().has("value") ? first.getAsJsonObject().get("value") : null;
    }

    private static String paramExample(JsonObject root, JsonObject p, boolean swagger2) {
        if (p.has("example")) {
            return text(p.get("example"));
        }
        JsonObject schema = swagger2 ? p : obj(p, "schema");
        if (schema == null) {
            return "";
        }
        schema = resolve(root, schema).getAsJsonObject();
        if (schema.has("example")) {
            return text(schema.get("example"));
        }
        if (schema.has("default")) {
            return text(schema.get("default"));
        }
        if (schema.has("enum") && !arr(schema, "enum").isEmpty()) {
            return text(arr(schema, "enum").getFirst());
        }
        return "";
    }

    /** An example value for a schema: example, default, enum, then by type. Depth-limited for recursive schemas. */
    static JsonElement example(JsonObject root, JsonElement schemaEl, int depth, Set<String> seen) {
        if (schemaEl == null || !schemaEl.isJsonObject() || depth > 8) {
            return JsonNull.INSTANCE;
        }
        JsonObject schema = schemaEl.getAsJsonObject();
        if (schema.has("$ref")) {
            String ref = str(schema, "$ref");
            if (seen.contains(ref)) {
                return new JsonObject();
            }
            Set<String> next = new HashSet<>(seen);
            next.add(ref);
            return example(root, resolve(root, schema), depth + 1, next);
        }
        if (schema.has("example")) {
            return schema.get("example");
        }
        if (schema.has("examples") && schema.get("examples").isJsonArray() && !schema.getAsJsonArray("examples").isEmpty()) {
            return schema.getAsJsonArray("examples").get(0);
        }
        if (schema.has("default")) {
            return schema.get("default");
        }
        if (schema.has("const")) {
            return schema.get("const");
        }
        if (schema.has("enum") && !arr(schema, "enum").isEmpty()) {
            return arr(schema, "enum").getFirst();
        }
        if (schema.has("allOf")) {
            JsonObject merged = new JsonObject();
            for (JsonElement part : arr(schema, "allOf")) {
                JsonElement ex = example(root, part, depth + 1, seen);
                if (ex.isJsonObject()) {
                    ex.getAsJsonObject().entrySet().forEach(e -> merged.add(e.getKey(), e.getValue()));
                }
            }
            return merged;
        }
        for (String alt : List.of("oneOf", "anyOf")) {
            if (schema.has(alt) && !arr(schema, alt).isEmpty()) {
                return example(root, arr(schema, alt).getFirst(), depth + 1, seen);
            }
        }
        String type = schema.has("type") && schema.get("type").isJsonArray() ? schema.getAsJsonArray("type").get(0).getAsString() : str(schema, "type");
        if (type.isEmpty()) {
            type = schema.has("properties") ? "object" : schema.has("items") ? "array" : "string";
        }
        switch (type) {
            case "object" -> {
                JsonObject o = new JsonObject();
                JsonObject props = obj(schema, "properties");
                if (props != null) {
                    for (Map.Entry<String, JsonElement> e : props.entrySet()) {
                        JsonObject ps = e.getValue().isJsonObject() ? e.getValue().getAsJsonObject() : null;
                        if (ps != null && bool(ps, "readOnly", false)) {
                            continue; // the server fills these
                        }
                        o.add(e.getKey(), example(root, e.getValue(), depth + 1, seen));
                    }
                }
                return o;
            }
            case "array" -> {
                JsonArray a = new JsonArray();
                a.add(example(root, schema.get("items"), depth + 1, seen));
                return a;
            }
            case "integer" -> {
                return new JsonPrimitive(schema.has("minimum") ? schema.get("minimum").getAsLong() : 0);
            }
            case "number" -> {
                return new JsonPrimitive(schema.has("minimum") ? schema.get("minimum").getAsDouble() : 0.0);
            }
            case "boolean" -> {
                return new JsonPrimitive(true);
            }
            case "null" -> {
                return JsonNull.INSTANCE;
            }
            default -> {
                return new JsonPrimitive(switch (str(schema, "format")) {
                    case "date-time" -> "2026-01-01T00:00:00Z";
                    case "date" -> "2026-01-01";
                    case "email" -> "user@example.com";
                    case "uuid" -> "3fa85f64-5717-4562-b3fc-2c963f66afa6";
                    case "uri", "url" -> "https://example.com";
                    case "ipv4" -> "192.0.2.1";
                    case "byte" -> "U3dhZ2dlciByb2Nrcw==";
                    case "password" -> "********";
                    default -> "string";
                });
            }
        }
    }

    /** Follows a local $ref (#/components/schemas/X); returns the element itself when it is not a reference or cannot be followed. */
    static JsonElement resolve(JsonObject root, JsonElement e) {
        JsonElement current = e;
        for (int hops = 0; hops < 20 && current != null && current.isJsonObject() && current.getAsJsonObject().has("$ref"); hops++) {
            String ref = str(current, "$ref");
            if (!ref.startsWith("#/")) {
                return current;
            }
            JsonElement node = root;
            for (String part : ref.substring(2).split("/")) {
                String key = part.replace("~1", "/").replace("~0", "~");
                if (node == null || !node.isJsonObject() || !node.getAsJsonObject().has(key)) {
                    return current;
                }
                node = node.getAsJsonObject().get(key);
            }
            current = node;
        }
        return current == null ? new JsonObject() : current;
    }

    private static Auth securityAuth(JsonObject root, boolean swagger2, List<Variable> vars) {
        JsonObject schemes = swagger2 ? obj(root, "securityDefinitions") : obj(obj(root, "components"), "securitySchemes");
        List<JsonElement> security = arr(root, "security");
        if (schemes == null || schemes.isEmpty()) {
            return Auth.NONE;
        }
        String name = security.isEmpty() || !security.getFirst().isJsonObject() || security.getFirst().getAsJsonObject().isEmpty()
                ? schemes.keySet().iterator().next() : security.getFirst().getAsJsonObject().keySet().iterator().next();
        JsonObject s = resolve(root, schemes.get(name)).getAsJsonObject();
        String type = str(s, "type");
        switch (type) {
            case "http" -> {
                if ("basic".equalsIgnoreCase(str(s, "scheme"))) {
                    return new Auth("basic", Map.of("username", "{{username}}", "password", "{{password}}"));
                }
                vars.add(new Variable("token", "", true, true, "Bearer token"));
                return new Auth("bearer", Map.of("token", "{{token}}"));
            }
            case "basic" -> {
                return new Auth("basic", Map.of("username", "{{username}}", "password", "{{password}}"));
            }
            case "apiKey" -> {
                vars.add(new Variable("apiKey", "", true, true, "API key"));
                return new Auth("apikey", Map.of("key", str(s, "name"), "value", "{{apiKey}}", "in", str(s, "in", "header")));
            }
            case "oauth2" -> {
                JsonObject flows = obj(s, "flows");
                Map<String, String> f = new LinkedHashMap<>();
                if (swagger2) {
                    f.put("grantType", "application".equals(str(s, "flow")) ? "client_credentials" : "accessCode".equals(str(s, "flow")) ? "authorization_code"
                            : "password".equals(str(s, "flow")) ? "password" : "client_credentials");
                    f.put("tokenUrl", str(s, "tokenUrl"));
                    f.put("authUrl", str(s, "authorizationUrl"));
                } else if (flows != null) {
                    String flow = flows.has("clientCredentials") ? "clientCredentials" : flows.has("authorizationCode") ? "authorizationCode"
                            : flows.has("password") ? "password" : flows.keySet().iterator().next();
                    JsonObject fl = obj(flows, flow);
                    f.put("grantType", switch (flow) {
                        case "authorizationCode" -> "authorization_code";
                        case "password" -> "password";
                        default -> "client_credentials";
                    });
                    f.put("tokenUrl", str(fl, "tokenUrl"));
                    f.put("authUrl", str(fl, "authorizationUrl"));
                    JsonObject scopes = obj(fl, "scopes");
                    if (scopes != null) {
                        f.put("scope", String.join(" ", scopes.keySet()));
                    }
                }
                f.put("clientId", "{{clientId}}");
                f.put("clientSecret", "{{clientSecret}}");
                vars.add(new Variable("clientId", "", true, false, "OAuth 2 client"));
                vars.add(new Variable("clientSecret", "", true, true, "OAuth 2 client secret"));
                return new Auth("oauth2", f);
            }
            default -> {
                return Auth.NONE;
            }
        }
    }

    private static String text(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "";
        }
        return e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }

    private static String pretty(JsonElement e) {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create().toJson(e);
    }
}
