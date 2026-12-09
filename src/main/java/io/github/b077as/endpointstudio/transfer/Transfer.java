package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.SoapSpec;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.store.EnvironmentStore;
import io.github.b077as.endpointstudio.store.ItemStore;
import io.github.b077as.endpointstudio.store.Json;
import io.github.b077as.endpointstudio.store.Records;
import io.github.b077as.endpointstudio.store.WorkspaceStore;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Import and export. {@link #parse} recognises the format of a text and produces {@link Imported.Result}; {@link #apply} writes it into a
 * workspace. Exports read a collection (or the whole workspace) back into the same shape and write it as Endpoint Studio JSON or a
 * Postman v2.1 collection. Secret values never leave: they are exported empty.
 */
public final class Transfer {

    /** What was imported, for the page. */
    public record Applied(String format, String summary, String collectionId, String firstRequestId, List<String> warnings) {}

    private static final Type VARIABLES = new TypeToken<List<Variable>>() {}.getType();

    private final ItemStore items;
    private final EnvironmentStore environments;
    private final WorkspaceStore workspaces;
    /** Reads a collection's variables with secret values (filled from the keystore). */
    private final Function<Records.Item, List<Variable>> collectionVariables;
    /** Saves a collection document the way the editor does (secret variables into the keystore). */
    private final java.util.function.BiConsumer<String, JsonElement> saveContainer;

    public Transfer(ItemStore items, EnvironmentStore environments, WorkspaceStore workspaces, Function<Records.Item, List<Variable>> collectionVariables,
                    java.util.function.BiConsumer<String, JsonElement> saveContainer) {
        this.items = items;
        this.environments = environments;
        this.workspaces = workspaces;
        this.collectionVariables = collectionVariables;
        this.saveContainer = saveContainer;
    }

    // ------------------------------------------------------------------------------------------------------------ parsing

    /** Recognises the format and parses it. Throws IllegalArgumentException with a sentence when it cannot. */
    public static Imported.Result parse(String text) {
        String t = text == null ? "" : text.strip();
        if (t.startsWith("﻿")) {
            t = t.substring(1);
        }
        if (t.isEmpty()) {
            throw new IllegalArgumentException("There is nothing to import");
        }
        if (CurlParser.looksLikeCurl(t)) {
            CurlParser.Result c = CurlParser.parse(t);
            Imported.Result r = new Imported.Result("cURL");
            r.single = c.request();
            r.singleName = c.name();
            r.warnings.addAll(c.warnings());
            return r;
        }
        if (t.startsWith("<")) {
            throw new IllegalArgumentException("This looks like XML. WSDL import is handled separately; other XML formats are not recognised");
        }
        JsonElement root;
        try {
            root = t.startsWith("{") || t.startsWith("[") ? JsonParser.parseString(t) : Yaml.parse(t);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("The text is neither valid JSON, valid YAML nor a curl command: " + e.getMessage());
        }
        if (!root.isJsonObject()) {
            throw new IllegalArgumentException("The format was not recognised");
        }
        JsonObject o = root.getAsJsonObject();
        Imported.Result r;
        if (NativeFormat.isNative(o)) {
            r = new Imported.Result("Endpoint Studio");
            NativeFormat.read(o, r);
        } else if (PostmanFormat.isCollection(o)) {
            r = new Imported.Result("Postman collection");
            PostmanFormat.importCollection(o, r);
        } else if (PostmanFormat.isEnvironment(o)) {
            r = new Imported.Result("Postman environment");
            PostmanFormat.importEnvironment(o, r);
        } else if (InsomniaImporter.isV4(o)) {
            r = new Imported.Result("Insomnia v4");
            InsomniaImporter.importV4(o, r);
        } else if (InsomniaImporter.isV5(o)) {
            r = new Imported.Result("Insomnia v5");
            InsomniaImporter.importV5(o, r);
        } else if (OpenApiImporter.isOpenApi(o)) {
            r = new Imported.Result(o.has("swagger") ? "Swagger 2.0" : "OpenAPI " + JsonUtil.str(o, "openapi"));
            OpenApiImporter.importSpec(o, r);
        } else if (HarImporter.isHar(o)) {
            r = new Imported.Result("HAR");
            HarImporter.importHar(o, r);
        } else {
            throw new IllegalArgumentException("The format was not recognised. Supported: Endpoint Studio, Postman, Insomnia, OpenAPI/Swagger, HAR, WSDL, cURL");
        }
        return r;
    }

    // ------------------------------------------------------------------------------------------------------------ applying

    /** Writes collections, environments and globals into a workspace. */
    public Applied apply(String workspaceId, Imported.Result r) {
        String firstCollection = null;
        String[] firstRequest = {null};
        for (Imported.Collection c : r.collections) {
            Records.Item coll = items.create(workspaceId, null, "collection", null, c.name(), Json.GSON.toJsonTree(c.spec()), null);
            if (firstCollection == null) {
                firstCollection = coll.id();
            }
            writeNodes(workspaceId, coll.id(), c.items(), firstRequest);
            if (c.spec().variables().stream().anyMatch(Variable::isSecret)) {
                saveContainer.accept(coll.id(), Json.GSON.toJsonTree(c.spec()));
            }
        }
        for (Imported.Environment e : r.environments) {
            environments.create(workspaceId, e.name(), e.color(), e.variables());
        }
        if (!r.globals.isEmpty()) {
            List<Variable> merged = new ArrayList<>(workspaces.get(workspaceId).globals());
            for (Variable v : r.globals) {
                merged.removeIf(x -> x.key().equals(v.key()));
                merged.add(v);
            }
            workspaces.setGlobals(workspaceId, merged);
        }
        List<String> parts = new ArrayList<>();
        int requests = r.requestCount();
        if (!r.collections.isEmpty()) {
            parts.add(r.collections.size() == 1 ? "\"" + r.collections.getFirst().name() + "\"" : r.collections.size() + " collections");
        }
        if (requests > 0) {
            parts.add(requests + " request" + (requests == 1 ? "" : "s"));
        }
        if (!r.environments.isEmpty()) {
            parts.add(r.environments.size() + " environment" + (r.environments.size() == 1 ? "" : "s"));
        }
        if (!r.globals.isEmpty()) {
            parts.add(r.globals.size() + " global variable" + (r.globals.size() == 1 ? "" : "s"));
        }
        return new Applied(r.format, r.format + ": " + String.join(", ", parts), firstCollection, firstRequest[0], List.copyOf(r.warnings));
    }

    // ------------------------------------------------------------------------------------------------------------ WSDL refresh

    /** What a refresh from the WSDL did, for the page. */
    public record Refreshed(String summary, List<String> added, List<String> missing, List<String> warnings) {}

    private static final java.util.regex.Pattern IMPORTED_FROM = java.util.regex.Pattern.compile("^Imported from (\\S.*?)\\s*$", java.util.regex.Pattern.MULTILINE);

    /** Where a collection was imported from (the WSDL importer notes it in the description), or null for any other collection. */
    public static String wsdlLocation(ContainerSpec spec) {
        java.util.regex.Matcher m = IMPORTED_FROM.matcher(spec.description());
        return m.find() && !m.group(1).equals("a WSDL") ? m.group(1) : null;
    }

    /**
     * Brings a collection imported from a WSDL up to date with a fresh import of it: operations that are new get a request (in the folder
     * of their port), and port addresses that are new get a collection variable. Nothing existing is changed or deleted, so edited
     * requests and repointed endpoints stay; operations the WSDL no longer has are only reported.
     */
    public Refreshed refreshWsdl(String collectionId, Imported.Collection fresh) {
        Records.Item coll = items.get(collectionId);
        if (!"collection".equals(coll.kind())) {
            throw new IllegalArgumentException("Only a collection can be refreshed from a WSDL");
        }
        String workspaceId = coll.workspaceId();
        List<Records.TreeItem> tree = items.tree(workspaceId);
        Map<String, Records.Item> existing = new LinkedHashMap<>();
        Map<String, String> parentOfPort = new HashMap<>();
        for (Records.Item r : items.requestsUnder(collectionId)) {
            SoapSpec soap = Json.GSON.fromJson(r.data(), RequestSpec.class).soap();
            if (soap == null || soap.service() == null || soap.port() == null || soap.operation() == null) {
                continue; // hand-written
            }
            existing.putIfAbsent(soap.service() + "|" + soap.port() + "|" + soap.operation(), r);
            parentOfPort.putIfAbsent(soap.service() + "|" + soap.port(), r.parentId());
        }
        Map<String, String> wanted = new LinkedHashMap<>();
        List<String> added = new ArrayList<>();
        collectOperations(fresh.items(), null, wanted);
        Map<String, Records.Item> folders = new HashMap<>();
        for (Records.TreeItem t : tree) {
            if (t.kind().equals("folder") && collectionId.equals(t.parentId())) {
                folders.putIfAbsent(t.name(), items.get(t.id()));
            }
        }
        for (Imported.Node n : flatten(fresh.items())) {
            SoapSpec soap = n.request().soap();
            String key = soap.service() + "|" + soap.port() + "|" + soap.operation();
            if (existing.containsKey(key)) {
                continue;
            }
            String portKey = soap.service() + "|" + soap.port();
            String parent = parentOfPort.get(portKey);
            if (parent == null) {
                String folder = wanted.get(key);
                if (folder == null) {
                    parent = collectionId;
                } else {
                    Records.Item f = folders.get(folder);
                    if (f == null) {
                        f = items.create(workspaceId, collectionId, "folder", null, folder, Json.GSON.toJsonTree(ContainerSpec.EMPTY), null);
                        folders.put(folder, f);
                    }
                    parent = f.id();
                }
                parentOfPort.put(portKey, parent);
            }
            items.create(workspaceId, parent, "request", "soap", n.name(), Json.GSON.toJsonTree(splitQuery(n.request())), null);
            added.add(soap.port() + " › " + soap.operation());
        }
        List<String> missing = new ArrayList<>();
        for (var e : existing.entrySet()) {
            if (!wanted.containsKey(e.getKey())) {
                missing.add(e.getValue().name());
            }
        }
        List<Variable> vars = new ArrayList<>(collectionVariables.apply(coll));
        List<Variable> newVars = fresh.spec().variables().stream().filter(v -> vars.stream().noneMatch(x -> x.key().equals(v.key()))).toList();
        if (!newVars.isEmpty()) {
            ContainerSpec old = Json.GSON.fromJson(coll.draft() != null ? coll.draft() : coll.data(), ContainerSpec.class);
            vars.addAll(newVars);
            saveContainer.accept(collectionId, Json.GSON.toJsonTree(new ContainerSpec(old.auth(), old.headers(), vars, old.scripts(), old.description())));
        }
        List<String> parts = new ArrayList<>();
        parts.add(added.isEmpty() ? "No new operations" : added.size() + " new operation" + (added.size() == 1 ? "" : "s") + " added");
        if (!newVars.isEmpty()) {
            parts.add(newVars.size() + " new endpoint variable" + (newVars.size() == 1 ? "" : "s"));
        }
        if (!missing.isEmpty()) {
            parts.add(missing.size() + " no longer in the WSDL (kept)");
        }
        return new Refreshed(String.join(", ", parts), added, missing, List.of());
    }

    /** The requests of an import in order, folders flattened. */
    private static List<Imported.Node> flatten(List<Imported.Node> nodes) {
        List<Imported.Node> out = new ArrayList<>();
        for (Imported.Node n : nodes) {
            if (n.kind().equals("folder")) {
                out.addAll(flatten(n.children()));
            } else {
                out.add(n);
            }
        }
        return out;
    }

    /** Maps "service|port|operation" to the name of the folder that holds it in the import (null when it sits in the collection itself). */
    private static void collectOperations(List<Imported.Node> nodes, String folder, Map<String, String> into) {
        for (Imported.Node n : nodes) {
            if (n.kind().equals("folder")) {
                collectOperations(n.children(), n.name(), into);
            } else if (n.request() != null && n.request().soap() != null) {
                SoapSpec s = n.request().soap();
                into.put(s.service() + "|" + s.port() + "|" + s.operation(), folder);
            }
        }
    }

    private void writeNodes(String workspaceId, String parentId, List<Imported.Node> nodes, String[] firstRequest) {
        for (Imported.Node n : nodes) {
            if (n.kind().equals("folder")) {
                Records.Item folder = items.create(workspaceId, parentId, "folder", null, n.name(),
                        Json.GSON.toJsonTree(n.container() == null ? ContainerSpec.EMPTY : n.container()), null);
                writeNodes(workspaceId, folder.id(), n.children(), firstRequest);
            } else {
                Records.Item req = items.create(workspaceId, parentId, "request", n.protocol(), n.name(), Json.GSON.toJsonTree(splitQuery(n.request())), null);
                if (firstRequest[0] == null) {
                    firstRequest[0] = req.id();
                }
            }
        }
    }

    /**
     * The query of a request lives in its parameters, never in its URL (the page shows URL + parameters, the executor sends them so).
     * A file that has the query in the URL too (hand-written, older tools) would otherwise send it twice: the query is taken out of
     * the URL, and its pairs are added to the parameters unless they are there already. A '?' inside {{...}} is not a query.
     */
    static RequestSpec splitQuery(RequestSpec spec) {
        if (spec == null || spec.url() == null) {
            return spec;
        }
        String url = spec.url();
        int q = indexOutsideVariables(url, '?');
        if (q < 0) {
            return spec;
        }
        int hash = indexOutsideVariables(url, '#');
        String fragment = hash > q ? url.substring(hash) : "";
        String query = url.substring(q + 1, hash > q ? hash : url.length());
        java.util.List<KeyValue> params = new java.util.ArrayList<>(spec.params());
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            boolean present = params.stream().anyMatch(p -> java.util.Objects.equals(p.key(), key) && java.util.Objects.equals(p.value(), value));
            if (!present) {
                params.add(new KeyValue(key, value, true, null));
            }
        }
        return spec.withUrl(url.substring(0, q) + fragment, params);
    }

    private static int indexOutsideVariables(String s, char ch) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.startsWith("{{", i)) {
                depth++;
                i++;
            } else if (s.startsWith("}}", i) && depth > 0) {
                depth--;
                i++;
            } else if (depth == 0 && s.charAt(i) == ch) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------------------------------------------------ exporting

    /** A collection read from the store, with saved versions (drafts are not exported) and secrets emptied. */
    public Imported.Collection read(String collectionId) {
        Records.Item c = items.get(collectionId);
        if (!"collection".equals(c.kind())) {
            throw new IllegalArgumentException("Only collections can be exported");
        }
        ContainerSpec spec = Json.GSON.fromJson(c.data(), ContainerSpec.class);
        List<Variable> vars = new ArrayList<>();
        for (Variable v : collectionVariables.apply(c)) {
            vars.add(v.isSecret() ? v.withValue("") : v);
        }
        spec = new ContainerSpec(spec.auth(), spec.headers(), vars, spec.scripts(), spec.description());
        List<Records.TreeItem> tree = items.tree(c.workspaceId());
        return new Imported.Collection(c.name(), spec, children(collectionId, tree));
    }

    private List<Imported.Node> children(String parentId, List<Records.TreeItem> tree) {
        List<Imported.Node> out = new ArrayList<>();
        tree.stream().filter(t -> parentId.equals(t.parentId())).sorted((a, b) -> Double.compare(a.sort(), b.sort())).forEach(t -> {
            Records.Item item = items.get(t.id());
            if (t.kind().equals("request")) {
                out.add(new Imported.Node("request", item.name(), item.protocol(), Json.GSON.fromJson(item.data(), RequestSpec.class), null, List.of()));
            } else {
                out.add(Imported.Node.folder(item.name(), Json.GSON.fromJson(item.data(), ContainerSpec.class), children(t.id(), tree)));
            }
        });
        return out;
    }

    /** Endpoint Studio JSON for some collections and optionally the workspace's environments and globals (secrets emptied). */
    public String exportNative(String workspaceId, List<String> collectionIds, boolean withEnvironments) {
        List<Imported.Collection> collections = collectionIds.stream().map(this::read).toList();
        List<Imported.Environment> envs = new ArrayList<>();
        List<Variable> globals = new ArrayList<>();
        if (withEnvironments) {
            for (Records.Environment e : environments.list(workspaceId)) {
                envs.add(new Imported.Environment(e.name(), e.color(), e.variables().stream().map(v -> v.isSecret() ? v.withValue("") : v).toList()));
            }
            workspaces.get(workspaceId).globals().forEach(v -> globals.add(v.isSecret() ? v.withValue("") : v));
        }
        return Json.PRETTY.toJson(NativeFormat.write(collections, envs, globals));
    }

    public String exportPostman(String collectionId) {
        return Json.PRETTY.toJson(PostmanFormat.exportCollection(read(collectionId)));
    }

    static List<Variable> variables(JsonElement e) {
        return e == null || !e.isJsonArray() ? List.of() : Json.GSON.fromJson(e, VARIABLES);
    }

}
