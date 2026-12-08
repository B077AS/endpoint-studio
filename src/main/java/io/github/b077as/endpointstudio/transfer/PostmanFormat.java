package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Scripts;
import io.github.b077as.endpointstudio.model.Variable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.github.b077as.endpointstudio.transfer.JsonUtil.arr;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.bool;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.obj;
import static io.github.b077as.endpointstudio.transfer.JsonUtil.str;

/**
 * Postman collections (v2.0 and v2.1; v2.0 writes auth fields as objects, v2.1 as key/value arrays) and environments, in both directions.
 * Postman uses the same {{variable}} syntax, so values carry over unchanged. Scripts are kept as text.
 */
public final class PostmanFormat {

    private PostmanFormat() {}

    public static final String SCHEMA_21 = "https://schema.getpostman.com/json/collection/v2.1.0/collection.json";

    static boolean isCollection(JsonObject o) {
        return o.has("info") && o.has("item");
    }

    static boolean isEnvironment(JsonObject o) {
        return o.has("values") && o.get("values").isJsonArray() && (o.has("_postman_variable_scope") || o.has("name"));
    }

    // ------------------------------------------------------------------------------------------------------------ import

    static void importCollection(JsonObject root, Imported.Result result) {
        JsonObject info = obj(root, "info");
        String name = str(info, "name", "Postman collection");
        List<Variable> vars = new ArrayList<>();
        for (JsonElement v : arr(root, "variable")) {
            vars.add(new Variable(str(v, "key"), str(v, "value"), !bool(v, "disabled", false), "secret".equals(str(v, "type")), str(v, "description", null)));
        }
        Scripts scripts = scripts(root);
        ContainerSpec spec = new ContainerSpec(auth(obj(root, "auth"), true), List.of(), vars, scripts, description(info));
        if (!scripts.pre().isBlank() || !scripts.post().isBlank()) {
            result.warnings.add("The collection has Postman scripts; they were imported as text");
        }
        result.collections.add(new Imported.Collection(name, spec, items(arr(root, "item"), result)));
    }

    private static List<Imported.Node> items(List<JsonElement> items, Imported.Result result) {
        List<Imported.Node> out = new ArrayList<>();
        for (JsonElement it : items) {
            String name = str(it, "name", "Untitled");
            if (it.getAsJsonObject().has("item")) {
                ContainerSpec spec = new ContainerSpec(auth(obj(it, "auth"), false), List.of(), List.of(), scripts(it), description(it));
                out.add(Imported.Node.folder(name, spec, items(arr(it, "item"), result)));
            } else {
                out.add(Imported.Node.request(name, request(it)));
            }
        }
        return out;
    }

    private static RequestSpec request(JsonElement item) {
        JsonElement r = item.getAsJsonObject().get("request");
        if (r != null && r.isJsonPrimitive()) {
            return RequestSpec.http("GET", r.getAsString()); // v2.0 allows a bare URL string
        }
        String method = str(r, "method", "GET");
        String[] url = url(r == null ? null : r.getAsJsonObject().get("url"));
        List<KeyValue> params = new ArrayList<>();
        List<KeyValue> pathVars = new ArrayList<>();
        JsonElement u = r == null ? null : r.getAsJsonObject().get("url");
        if (u != null && u.isJsonObject()) {
            for (JsonElement q : arr(u, "query")) {
                params.add(new KeyValue(str(q, "key"), str(q, "value"), !bool(q, "disabled", false), str(q, "description", null)));
            }
            for (JsonElement v : arr(u, "variable")) {
                pathVars.add(new KeyValue(str(v, "key"), str(v, "value"), true, str(v, "description", null)));
            }
        } else {
            for (UrlParts.QueryParam q : UrlParts.parseQuery(url[1])) {
                params.add(KeyValue.of(q.key(), q.value()));
            }
        }
        List<KeyValue> headers = new ArrayList<>();
        JsonElement h = r == null ? null : r.getAsJsonObject().get("header");
        if (h != null && h.isJsonArray()) {
            for (JsonElement x : h.getAsJsonArray()) {
                headers.add(new KeyValue(str(x, "key"), str(x, "value"), !bool(x, "disabled", false), str(x, "description", null)));
            }
        } else if (h != null && h.isJsonPrimitive()) {
            for (String line : h.getAsString().split("\n")) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.add(KeyValue.of(line.substring(0, colon).strip(), line.substring(colon + 1).strip()));
                }
            }
        }
        JsonObject authObj = obj(r, "auth");
        return new RequestSpec(RequestSpec.VERSION, method, url[0], params, pathVars, headers, body(obj(r, "body")),
                authObj == null ? Auth.INHERIT : auth(authObj, false), null, null, null, scripts(item), description(r), null, null);
    }

    /** [url without query, raw query or null]. */
    private static String[] url(JsonElement u) {
        String raw;
        if (u == null || u.isJsonNull()) {
            raw = "";
        } else if (u.isJsonPrimitive()) {
            raw = u.getAsString();
        } else {
            raw = str(u, "raw");
            if (raw.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                if (!str(u, "protocol").isEmpty()) {
                    sb.append(str(u, "protocol")).append("://");
                }
                List<String> host = new ArrayList<>();
                arr(u, "host").forEach(x -> host.add(x.getAsString()));
                sb.append(String.join(".", host));
                if (!str(u, "port").isEmpty()) {
                    sb.append(':').append(str(u, "port"));
                }
                arr(u, "path").forEach(x -> sb.append('/').append(x.isJsonPrimitive() ? x.getAsString() : str(x, "value")));
                raw = sb.toString();
            }
        }
        int hash = raw.indexOf('#');
        if (hash >= 0) {
            raw = raw.substring(0, hash);
        }
        int q = raw.indexOf('?');
        return q < 0 ? new String[] {raw, null} : new String[] {raw.substring(0, q), raw.substring(q + 1)};
    }

    private static Body body(JsonObject b) {
        if (b == null || bool(b, "disabled", false)) {
            return Body.NONE;
        }
        switch (str(b, "mode")) {
            case "raw" -> {
                String lang = str(obj(obj(b, "options"), "raw"), "language", "text").toLowerCase(Locale.ROOT);
                String mode = switch (lang) {
                    case "json" -> "json";
                    case "xml" -> "xml";
                    case "html" -> "html";
                    case "javascript" -> "javascript";
                    default -> {
                        String t = str(b, "raw").strip();
                        yield t.startsWith("{") || t.startsWith("[") ? "json" : t.startsWith("<") ? "xml" : "text";
                    }
                };
                return Body.raw(mode, str(b, "raw"));
            }
            case "urlencoded" -> {
                List<KeyValue> form = new ArrayList<>();
                for (JsonElement f : arr(b, "urlencoded")) {
                    form.add(new KeyValue(str(f, "key"), str(f, "value"), !bool(f, "disabled", false), str(f, "description", null)));
                }
                return new Body("form", "", null, form, null, null, null, null);
            }
            case "formdata" -> {
                List<MultipartPart> parts = new ArrayList<>();
                for (JsonElement f : arr(b, "formdata")) {
                    boolean file = "file".equals(str(f, "type"));
                    List<FileRef> files = new ArrayList<>();
                    JsonElement src = f.getAsJsonObject().get("src");
                    if (src != null && src.isJsonArray()) {
                        src.getAsJsonArray().forEach(s -> files.add(new FileRef(s.getAsString(), null)));
                    } else if (src != null && src.isJsonPrimitive() && !src.getAsString().isEmpty()) {
                        files.add(new FileRef(src.getAsString(), null));
                    }
                    parts.add(new MultipartPart(str(f, "key"), file ? "file" : "text", str(f, "value"), files, str(f, "contentType", null), null,
                            !bool(f, "disabled", false), str(f, "description", null)));
                }
                return new Body("multipart", "", null, null, parts, null, null, null);
            }
            case "file" -> {
                String src = str(obj(b, "file"), "src");
                return new Body("binary", "", null, null, null, src.isEmpty() ? null : new FileRef(src, null), null, null);
            }
            case "graphql" -> {
                JsonObject g = obj(b, "graphql");
                return new Body("graphql", "", null, null, null, null, new Body.Graphql(str(g, "query"), str(g, "variables"), null), null);
            }
            default -> {
                return Body.NONE;
            }
        }
    }

    /** Postman auth to ours. v2.1: {type, bearer: [{key, value}]}; v2.0: {type, bearer: {token}}. */
    static Auth auth(JsonObject a, boolean top) {
        if (a == null) {
            return top ? Auth.NONE : Auth.INHERIT;
        }
        String type = str(a, "type");
        Map<String, String> f = new LinkedHashMap<>();
        JsonElement fields = a.get(type);
        if (fields != null && fields.isJsonArray()) {
            for (JsonElement kv : fields.getAsJsonArray()) {
                f.put(str(kv, "key"), str(kv, "value"));
            }
        } else if (fields != null && fields.isJsonObject()) {
            fields.getAsJsonObject().entrySet().forEach(e -> f.put(e.getKey(), e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : e.getValue().toString()));
        }
        Map<String, String> o = new LinkedHashMap<>();
        switch (type) {
            case "noauth" -> {
                return Auth.NONE;
            }
            case "basic", "digest", "ntlm" -> {
                o.put("username", f.getOrDefault("username", ""));
                o.put("password", f.getOrDefault("password", ""));
                if (f.containsKey("algorithm")) {
                    o.put("algorithm", f.get("algorithm"));
                }
                if (f.containsKey("domain")) {
                    o.put("domain", f.get("domain"));
                }
            }
            case "bearer" -> o.put("token", f.getOrDefault("token", ""));
            case "apikey" -> {
                o.put("key", f.getOrDefault("key", ""));
                o.put("value", f.getOrDefault("value", ""));
                o.put("in", f.getOrDefault("in", "header"));
            }
            case "awsv4" -> {
                for (String k : List.of("accessKey", "secretKey", "region", "service", "sessionToken")) {
                    o.put(k, f.getOrDefault(k, ""));
                }
            }
            case "oauth1" -> {
                for (String k : List.of("consumerKey", "consumerSecret", "token", "tokenSecret", "signatureMethod", "realm")) {
                    o.put(k, f.getOrDefault(k, ""));
                }
                o.put("addTo", "true".equals(f.get("addParamsToHeader")) || !f.containsKey("addParamsToHeader") ? "header" : "query");
            }
            case "oauth2" -> {
                String grant = f.getOrDefault("grant_type", "client_credentials");
                o.put("grantType", switch (grant) {
                    case "authorization_code", "authorization_code_with_pkce" -> "authorization_code";
                    case "password_credentials" -> "password";
                    default -> "client_credentials";
                });
                if (grant.equals("authorization_code_with_pkce")) {
                    o.put("pkce", "true");
                }
                o.put("tokenUrl", f.getOrDefault("accessTokenUrl", ""));
                o.put("authUrl", f.getOrDefault("authUrl", ""));
                o.put("clientId", f.getOrDefault("clientId", ""));
                o.put("clientSecret", f.getOrDefault("clientSecret", ""));
                o.put("scope", f.getOrDefault("scope", ""));
                o.put("redirectUri", f.getOrDefault("redirect_uri", f.getOrDefault("callback_url", "")));
                o.put("username", f.getOrDefault("username", ""));
                o.put("password", f.getOrDefault("password", ""));
                o.put("clientAuth", "body".equals(f.get("client_authentication")) ? "body" : "basic");
                o.put("headerPrefix", f.getOrDefault("headerPrefix", "Bearer"));
                o.put("addTo", "queryParams".equals(f.get("addTokenTo")) ? "query" : "header");
            }
            default -> {
                return top ? Auth.NONE : Auth.INHERIT;
            }
        }
        return new Auth(type, o);
    }

    private static Scripts scripts(JsonElement o) {
        String pre = "";
        String post = "";
        for (JsonElement e : arr(o, "event")) {
            String code = JsonUtil.lines(obj(e, "script") == null ? null : obj(e, "script").get("exec"));
            if ("prerequest".equals(str(e, "listen"))) {
                pre = code;
            } else if ("test".equals(str(e, "listen"))) {
                post = code;
            }
        }
        return new Scripts(pre, post);
    }

    private static String description(JsonElement o) {
        if (o == null || !o.isJsonObject()) {
            return "";
        }
        JsonElement d = o.getAsJsonObject().get("description");
        if (d == null || d.isJsonNull()) {
            return "";
        }
        return d.isJsonPrimitive() ? d.getAsString() : str(d, "content");
    }

    static void importEnvironment(JsonObject root, Imported.Result result) {
        List<Variable> vars = new ArrayList<>();
        for (JsonElement v : arr(root, "values")) {
            vars.add(new Variable(str(v, "key"), str(v, "value"), bool(v, "enabled", true), "secret".equals(str(v, "type")), null));
        }
        if ("globals".equals(str(root, "_postman_variable_scope"))) {
            result.globals.addAll(vars);
        } else {
            result.environments.add(new Imported.Environment(str(root, "name", "Imported environment"), null, vars));
        }
    }

    // ------------------------------------------------------------------------------------------------------------ export

    /** A collection as Postman v2.1 JSON. Secret values are left empty. */
    public static JsonObject exportCollection(Imported.Collection c) {
        JsonObject root = new JsonObject();
        JsonObject info = new JsonObject();
        info.addProperty("name", c.name());
        info.addProperty("schema", SCHEMA_21);
        if (!c.spec().description().isBlank()) {
            info.addProperty("description", c.spec().description());
        }
        root.add("info", info);
        root.add("item", exportItems(c.items()));
        JsonObject auth = exportAuth(c.spec().auth());
        if (auth != null) {
            root.add("auth", auth);
        }
        JsonArray vars = new JsonArray();
        for (Variable v : c.spec().variables()) {
            JsonObject o = new JsonObject();
            o.addProperty("key", v.key());
            o.addProperty("value", v.isSecret() ? "" : v.value());
            if (v.isSecret()) {
                o.addProperty("type", "secret");
            }
            if (!v.isEnabled()) {
                o.addProperty("disabled", true);
            }
            vars.add(o);
        }
        if (!vars.isEmpty()) {
            root.add("variable", vars);
        }
        addEvents(root, c.spec().scripts());
        return root;
    }

    private static JsonArray exportItems(List<Imported.Node> nodes) {
        JsonArray out = new JsonArray();
        for (Imported.Node n : nodes) {
            JsonObject o = new JsonObject();
            o.addProperty("name", n.name());
            if (n.kind().equals("folder")) {
                o.add("item", exportItems(n.children()));
                JsonObject auth = n.container() == null ? null : exportAuth(n.container().auth());
                if (auth != null) {
                    o.add("auth", auth);
                }
            } else {
                o.add("request", exportRequest(n.request()));
                addEvents(o, n.request().scripts());
            }
            out.add(o);
        }
        return out;
    }

    private static JsonObject exportRequest(RequestSpec r) {
        JsonObject o = new JsonObject();
        o.addProperty("method", r.isSoap() ? "POST" : r.method());
        JsonArray headers = new JsonArray();
        for (KeyValue h : r.headers()) {
            headers.add(kv(h));
        }
        if (r.isSoap()) {
            headers.add(kv(KeyValue.of(r.soap().is12() ? "Content-Type" : "SOAPAction", r.soap().is12()
                    ? "application/soap+xml; charset=utf-8; action=\"" + r.soap().action() + "\"" : "\"" + r.soap().action() + "\"")));
            if (!r.soap().is12()) {
                headers.add(kv(KeyValue.of("Content-Type", "text/xml; charset=utf-8")));
            }
        }
        o.add("header", headers);
        JsonObject url = new JsonObject();
        StringBuilder raw = new StringBuilder(r.url());
        JsonArray query = new JsonArray();
        boolean first = true;
        for (KeyValue q : r.params()) {
            query.add(kv(q));
            if (q.isEnabled()) {
                raw.append(first ? '?' : '&').append(q.key()).append(q.value().isEmpty() ? "" : "=" + q.value());
                first = false;
            }
        }
        url.addProperty("raw", raw.toString());
        if (!query.isEmpty()) {
            url.add("query", query);
        }
        if (!r.pathVars().isEmpty()) {
            JsonArray v = new JsonArray();
            r.pathVars().forEach(p -> v.add(kv(p)));
            url.add("variable", v);
        }
        o.add("url", url);
        JsonObject body = exportBody(r.body());
        if (body != null) {
            o.add("body", body);
        }
        JsonObject auth = exportAuth(r.auth());
        if (auth != null) {
            o.add("auth", auth);
        }
        if (!r.description().isBlank()) {
            o.addProperty("description", r.description());
        }
        return o;
    }

    private static JsonObject exportBody(Body b) {
        JsonObject o = new JsonObject();
        switch (b.mode()) {
            case "json", "xml", "text", "html", "javascript" -> {
                o.addProperty("mode", "raw");
                o.addProperty("raw", b.text());
                JsonObject options = new JsonObject();
                JsonObject raw = new JsonObject();
                raw.addProperty("language", b.mode());
                options.add("raw", raw);
                o.add("options", options);
            }
            case "form" -> {
                o.addProperty("mode", "urlencoded");
                JsonArray a = new JsonArray();
                b.form().forEach(f -> a.add(kv(f)));
                o.add("urlencoded", a);
            }
            case "multipart" -> {
                o.addProperty("mode", "formdata");
                JsonArray a = new JsonArray();
                for (MultipartPart p : b.multipart()) {
                    JsonObject x = new JsonObject();
                    x.addProperty("key", p.key());
                    x.addProperty("type", p.isFile() ? "file" : "text");
                    if (p.isFile()) {
                        JsonArray src = new JsonArray();
                        p.files().forEach(f -> src.add(f.path()));
                        x.add("src", src.size() == 1 ? src.get(0) : src);
                    } else {
                        x.addProperty("value", p.value());
                    }
                    if (p.contentType() != null) {
                        x.addProperty("contentType", p.contentType());
                    }
                    if (!p.isEnabled()) {
                        x.addProperty("disabled", true);
                    }
                    a.add(x);
                }
                o.add("formdata", a);
            }
            case "binary" -> {
                o.addProperty("mode", "file");
                JsonObject f = new JsonObject();
                f.addProperty("src", b.file() == null ? "" : b.file().path());
                o.add("file", f);
            }
            case "graphql" -> {
                o.addProperty("mode", "graphql");
                JsonObject g = new JsonObject();
                g.addProperty("query", b.graphql() == null ? "" : b.graphql().query());
                g.addProperty("variables", b.graphql() == null ? "" : b.graphql().variables());
                o.add("graphql", g);
            }
            default -> {
                return null;
            }
        }
        return o;
    }

    private static JsonObject exportAuth(Auth a) {
        if (a == null || a.isInherit()) {
            return null;
        }
        JsonObject o = new JsonObject();
        if (a.type().equals("none")) {
            o.addProperty("type", "noauth");
            return o;
        }
        Map<String, String> f = new LinkedHashMap<>(a.fields());
        String type = a.type();
        if (type.equals("oauth2")) {
            Map<String, String> p = new LinkedHashMap<>();
            p.put("grant_type", switch (a.get("grantType", "client_credentials")) {
                case "authorization_code" -> "true".equals(a.get("pkce")) ? "authorization_code_with_pkce" : "authorization_code";
                case "password" -> "password_credentials";
                default -> "client_credentials";
            });
            p.put("accessTokenUrl", a.get("tokenUrl"));
            p.put("authUrl", a.get("authUrl"));
            p.put("clientId", a.get("clientId"));
            p.put("clientSecret", a.get("clientSecret"));
            p.put("scope", a.get("scope"));
            p.put("redirect_uri", a.get("redirectUri"));
            p.put("client_authentication", "body".equals(a.get("clientAuth")) ? "body" : "header");
            f = p;
        }
        o.addProperty("type", type);
        JsonArray list = new JsonArray();
        f.forEach((k, v) -> {
            JsonObject kv = new JsonObject();
            kv.addProperty("key", k);
            kv.addProperty("value", v);
            kv.addProperty("type", "string");
            list.add(kv);
        });
        o.add(type, list);
        return o;
    }

    private static void addEvents(JsonObject o, Scripts s) {
        if (s == null || (s.pre().isBlank() && s.post().isBlank())) {
            return;
        }
        JsonArray events = new JsonArray();
        if (!s.pre().isBlank()) {
            events.add(event("prerequest", s.pre()));
        }
        if (!s.post().isBlank()) {
            events.add(event("test", s.post()));
        }
        o.add("event", events);
    }

    private static JsonObject event(String listen, String code) {
        JsonObject e = new JsonObject();
        e.addProperty("listen", listen);
        JsonObject script = new JsonObject();
        script.addProperty("type", "text/javascript");
        JsonArray exec = new JsonArray();
        for (String line : code.split("\n", -1)) {
            exec.add(line);
        }
        script.add("exec", exec);
        e.add("script", script);
        return e;
    }

    private static JsonObject kv(KeyValue k) {
        JsonObject o = new JsonObject();
        o.addProperty("key", k.key());
        o.addProperty("value", k.value());
        if (!k.isEnabled()) {
            o.addProperty("disabled", true);
        }
        if (k.description() != null && !k.description().isBlank()) {
            o.addProperty("description", k.description());
        }
        return o;
    }

    /** An environment as Postman JSON. */
    public static JsonObject exportEnvironment(String name, List<Variable> vars) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        JsonArray values = new JsonArray();
        for (Variable v : vars) {
            JsonObject x = new JsonObject();
            x.addProperty("key", v.key());
            x.addProperty("value", v.isSecret() ? "" : v.value());
            x.addProperty("type", v.isSecret() ? "secret" : "default");
            x.addProperty("enabled", v.isEnabled());
            values.add(x);
        }
        o.add("values", values);
        o.addProperty("_postman_variable_scope", "environment");
        return o;
    }

    static JsonObject parse(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
