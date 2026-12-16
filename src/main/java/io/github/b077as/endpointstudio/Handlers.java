package io.github.b077as.endpointstudio;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.http.tls.TlsConfig;
import io.github.b077as.endpointstudio.http.tls.TlsFactory;
import io.github.b077as.endpointstudio.auth.OAuth2;
import io.github.b077as.endpointstudio.checks.JsonPath;
import io.github.b077as.endpointstudio.checks.XmlSupport;
import io.github.b077as.endpointstudio.cookies.Cookie;
import io.github.b077as.endpointstudio.exec.ResponseStore;
import io.github.b077as.endpointstudio.http.body.Charsets;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.settings.Settings;
import io.github.b077as.endpointstudio.store.Json;
import io.github.b077as.endpointstudio.store.Records;
import io.github.b077as.jolt.Rpc;
import io.github.b077as.jolt.RpcException;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The API the page can call. Each name is what the page passes to {@code call('...')}; {@code frontend/src/api.ts} has one typed function
 * per handler and must be kept in sync by hand. Parameters are records read from the page's JSON before the handler runs; a missing
 * required field is answered with {@code bad_params}.
 */
final class Handlers {

    private Handlers() {}

    static final Map<String, Object> OK = Map.of("ok", true);

    /** Window-owned things the handlers need (file dialogs). */
    interface Files2 {
        Optional<Path> saveFile(String title, String suggestedName);

        List<Path> openFiles(String title, boolean multiple);
    }

    static <T> T required(T value, String name) {
        if (value == null) {
            throw RpcException.badParams(name + " is required");
        }
        return value;
    }

    // --------------------------------------------------------------------------------------------------------- parameters

    record Id(String id) {
        Id { required(id, "id"); }
    }

    record Name(String name) {
        Name { required(name, "name"); }
    }

    record IdName(String id, String name) {
        IdName {
            required(id, "id");
            required(name, "name");
        }
    }

    record Workspace(String workspaceId) {
        Workspace { required(workspaceId, "workspaceId"); }
    }

    record Globals(String workspaceId, List<Variable> variables) {
        Globals {
            required(workspaceId, "workspaceId");
            required(variables, "variables");
        }
    }

    record CreateItem(String workspaceId, String parentId, String kind, String protocol, String name, JsonElement data, String afterId) {
        CreateItem {
            required(workspaceId, "workspaceId");
            required(kind, "kind");
            required(name, "name");
        }
    }

    record Move(String id, String parentId, String beforeId) {
        Move { required(id, "id"); }
    }

    record Document(String id, JsonElement data) {
        Document { required(id, "id"); }
    }

    record CreateEnvironment(String workspaceId, String name, String color, List<Variable> variables) {
        CreateEnvironment {
            required(workspaceId, "workspaceId");
            required(name, "name");
        }
    }

    record UpdateEnvironment(String id, String name, String color, boolean isProtected, List<Variable> variables) {
        UpdateEnvironment {
            required(id, "id");
            required(name, "name");
            required(variables, "variables");
        }
    }

    record Send(String workspaceId, String itemId, RequestSpec request, String environmentId, Map<String, String> locals, String sendId,
                Boolean saveHistory) {
        Send {
            required(workspaceId, "workspaceId");
            required(request, "request");
        }
    }

    record SendId(String sendId) {
        SendId { required(sendId, "sendId"); }
    }

    record BodyRange(String id, long offset, int length, String encoding, Boolean raw) {
        BodyRange { required(id, "id"); }
    }

    record Decode(String id, String charset) {
        Decode {
            required(id, "id");
            required(charset, "charset");
        }
    }

    record Filter(String id, String text, String kind, String expression) {
        Filter {
            required(kind, "kind");
            required(expression, "expression");
        }
    }

    record HistoryQuery(String workspaceId, String itemId, String search, Integer limit, Integer offset) {
        HistoryQuery { required(workspaceId, "workspaceId"); }
    }

    record Previous(String itemId, long before) {
        Previous { required(itemId, "itemId"); }
    }

    record CookieKey(String workspaceId, String domain, String path, String name) {
        CookieKey {
            required(workspaceId, "workspaceId");
            required(domain, "domain");
            required(path, "path");
            required(name, "name");
        }
    }

    record PutCookie(String workspaceId, Cookie cookie) {
        PutCookie {
            required(workspaceId, "workspaceId");
            required(cookie, "cookie");
        }
    }

    record ClearCookies(String workspaceId, String domain) {
        ClearCookies { required(workspaceId, "workspaceId"); }
    }

    record State(String key, JsonElement value) {
        State { required(key, "key"); }
    }

    record Pick(String title, Boolean multiple) {}

    record Paths(List<String> paths) {
        Paths { required(paths, "paths"); }
    }

    record Visible(String workspaceId, String itemId, String environmentId) {
        Visible { required(workspaceId, "workspaceId"); }
    }

    record Token(String workspaceId, String itemId, Auth auth, String environmentId, Boolean force) {
        Token {
            required(workspaceId, "workspaceId");
            required(auth, "auth");
        }
    }

    record ImportParams(String workspaceId, String text, String url, String path) {
        ImportParams { required(workspaceId, "workspaceId"); }
    }

    record RefreshParams(String workspaceId, String collectionId) {
        RefreshParams { required(workspaceId, "workspaceId"); required(collectionId, "collectionId"); }
    }

    record ExportParams(String workspaceId, String itemId, String format, boolean includeEnvironments) {
        ExportParams { required(workspaceId, "workspaceId"); }
    }

    record CodegenParams(String workspaceId, String itemId, RequestSpec request, String environmentId, String language) {
        CodegenParams {
            required(workspaceId, "workspaceId");
            required(request, "request");
        }
    }

    record Secret(String key, String value) {
        Secret { required(key, "key"); }
    }

    record CertTest(String certFile, String keyFile, String passphrase) {
        CertTest { required(certFile, "certFile"); }
    }

    // --------------------------------------------------------------------------------------------------------- registration

    static void register(Rpc rpc, Studio studio, Files2 files) {
        // settings
        rpc.on("settings.get", call -> Map.of("settings", studio.settings.get(), "secretsPersistent", studio.secrets.persistent(),
                "secretsNote", Optional.ofNullable(studio.secrets.unavailableReason()).orElse("")));
        rpc.on("settings.save", Settings.class, s -> {
            // the resolved scheme and the window colours are written by window.setTheme; a page's copy of them may be stale
            Settings now = studio.settings.get();
            Settings merged = s.withTheme(s.preference(), s.accent(), now.scheme(), now.backgroundRgb(), now.textRgb());
            return Map.of("settings", studio.settings.save(merged));
        });
        rpc.on("secret.set", Secret.class, p -> {
            if (!p.key().equals("proxy/password") && !p.key().startsWith("cert/")) {
                throw RpcException.badParams("unknown secret " + p.key());
            }
            studio.secrets.put(p.key(), p.value());
            studio.executor.resetConnections();
            return OK;
        });
        // only certificate passphrases can be read back (to fill the edit dialog); other secrets stay write-only
        rpc.on("secret.get", Secret.class, p -> {
            if (!p.key().startsWith("cert/")) {
                throw RpcException.badParams("unknown secret " + p.key());
            }
            return Map.of("value", studio.secrets.get(p.key()).orElse(""));
        });
        rpc.on("secret.has", Secret.class, p -> Map.of("has", studio.secrets.get(p.key()).isPresent()));

        // tries a client certificate with the passphrase in the dialog, which may not be saved yet
        rpc.on("cert.test", CertTest.class, p -> {
            try {
                TlsFactory.check(new TlsConfig.ClientCert(p.certFile(), p.keyFile(), p.passphrase()));
                return Map.of("ok", true, "message", "");
            } catch (IllegalArgumentException e) {
                return Map.of("ok", false, "message", String.valueOf(e.getMessage()));
            }
        });

        // workspaces
        rpc.on("workspace.list", call -> Map.of("workspaces", studio.workspaces.list()));
        rpc.on("workspace.create", Name.class, p -> studio.workspaces.create(clean(p.name(), "workspace")));
        rpc.on("workspace.rename", IdName.class, p -> {
            studio.workspaces.rename(p.id(), clean(p.name(), "workspace"));
            return OK;
        });
        rpc.on("workspace.delete", Id.class, p -> {
            if (studio.workspaces.list().size() <= 1) {
                throw new UserFacingException("The last workspace cannot be deleted");
            }
            studio.workspaces.delete(p.id());
            studio.cookies.forget(p.id());
            return OK;
        });
        rpc.on("workspace.setGlobals", Globals.class, p -> {
            studio.workspaces.setGlobals(p.workspaceId(), p.variables());
            return studio.workspaces.get(p.workspaceId());
        });

        // collections, folders, requests
        rpc.on("items.tree", Workspace.class, p -> Map.of("items", studio.items.tree(p.workspaceId())));
        rpc.on("items.get", Id.class, p -> withVariables(studio, studio.items.get(p.id())));
        rpc.on("items.create", CreateItem.class, p -> studio.items.create(p.workspaceId(), p.parentId(), p.kind(), p.protocol(),
                clean(p.name(), p.kind()), p.data(), p.afterId()));
        rpc.on("items.rename", IdName.class, p -> {
            studio.items.rename(p.id(), clean(p.name(), "item"));
            return OK;
        });
        rpc.on("items.move", Move.class, p -> {
            try {
                studio.items.move(p.id(), p.parentId(), p.beforeId());
            } catch (IllegalArgumentException e) {
                throw new UserFacingException(e.getMessage(), e);
            }
            return OK;
        });
        rpc.on("items.duplicate", Id.class, p -> studio.items.duplicate(p.id()));
        rpc.on("items.delete", Id.class, p -> {
            studio.items.delete(p.id());
            return OK;
        });
        rpc.on("items.saveDraft", Document.class, p -> {
            studio.items.saveDraft(p.id(), p.data());
            return OK;
        });
        rpc.on("items.commit", Document.class, p -> {
            Records.Item item = studio.items.get(p.id());
            return "request".equals(item.kind()) ? studio.items.commit(p.id(), p.data())
                    : withVariables(studio, studio.saveContainer(p.id(), p.data() != null ? p.data() : item.draft() != null ? item.draft() : item.data()));
        });
        rpc.on("items.discard", Id.class, p -> studio.items.discardDraft(p.id()));
        rpc.on("items.ancestors", Id.class, p -> Map.of("items", studio.items.ancestors(p.id())));
        rpc.on("items.requestsUnder", Id.class, p -> Map.of("items", studio.items.requestsUnder(p.id())));

        // environments
        rpc.on("env.list", Workspace.class, p -> Map.of("environments", studio.environments.list(p.workspaceId())));
        rpc.on("env.create", CreateEnvironment.class, p -> studio.environments.create(p.workspaceId(), clean(p.name(), "environment"),
                p.color(), p.variables()));
        rpc.on("env.update", UpdateEnvironment.class, p -> studio.environments.update(p.id(), clean(p.name(), "environment"), p.color(),
                p.isProtected(), p.variables()));
        rpc.on("env.duplicate", Id.class, p -> studio.environments.duplicate(p.id()));
        rpc.on("env.delete", Id.class, p -> {
            studio.environments.delete(p.id());
            return OK;
        });
        rpc.on("vars.visible", Visible.class, p -> Map.of("variables", studio.visibleVariables(p.workspaceId(), p.itemId(), p.environmentId())));

        // sending
        rpc.on("send.execute", Send.class, p -> {
            Studio.SendOutcome outcome = studio.send(new Studio.SendParams(p.workspaceId(), p.itemId(), p.request(), p.environmentId(),
                    p.locals(), p.sendId(), p.saveHistory() == null || p.saveHistory()));
            return Map.of("result", outcome.result(), "locals", outcome.locals());
        });
        rpc.on("send.cancel", SendId.class, p -> Map.of("cancelled", studio.cancel(p.sendId())));
        rpc.on("oauth2.token", Token.class, p -> {
            OAuth2.Token token = oauthToken(studio, p);
            return Map.of("token", token);
        });
        rpc.on("oauth2.cached", Token.class, p -> {
            OAuth2.Token t = studio.executor.oauth2().cached(resolveAuth(studio, p));
            return t == null ? Map.of() : Map.of("token", t);
        });
        rpc.on("oauth2.clear", Token.class, p -> {
            studio.executor.oauth2().forget(resolveAuth(studio, p));
            return OK;
        });

        // response bodies
        rpc.on("response.body", BodyRange.class, p -> {
            ResponseStore.Entry e = entry(studio, p.id());
            var store = Boolean.TRUE.equals(p.raw()) ? e.raw() : e.decoded();
            int length = Math.max(0, Math.min(p.length() <= 0 ? 1024 * 1024 : p.length(), 4 * 1024 * 1024));
            byte[] bytes = readRange(store, p.offset(), length);
            String data = "base64".equals(p.encoding()) ? Base64.getEncoder().encodeToString(bytes)
                    : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            return Map.of("data", data, "size", store.size(), "offset", p.offset(), "length", bytes.length);
        });
        rpc.on("response.decode", Decode.class, p -> {
            ResponseStore.Entry e = entry(studio, p.id());
            Charset cs = Charsets.forName(p.charset());
            if (cs == null) {
                throw new UserFacingException("Unknown character set " + p.charset());
            }
            byte[] bytes = readRange(e.decoded(), 0, (int) Math.min(e.decoded().size(), 16 * 1024 * 1024));
            return Map.of("text", new String(bytes, cs));
        });
        rpc.on("response.save", BodyRange.class, p -> {
            ResponseStore.Entry e = entry(studio, p.id());
            Optional<Path> target = files.saveFile("Save response body", e.fileName());
            if (target.isEmpty()) {
                return Map.of("saved", false);
            }
            try {
                (Boolean.TRUE.equals(p.raw()) ? e.raw() : e.decoded()).saveTo(target.get());
            } catch (IOException ex) {
                throw new UserFacingException("Could not save the file: " + ex.getMessage(), ex);
            }
            return Map.of("saved", true, "path", target.get().toString());
        });
        rpc.on("response.filter", Filter.class, p -> filter(studio, p));

        // history
        rpc.on("history.list", HistoryQuery.class, p -> Map.of("entries", studio.history.list(p.workspaceId(), p.itemId(), p.search(),
                p.limit() == null ? 200 : Math.min(p.limit(), 1000), p.offset() == null ? 0 : p.offset())));
        rpc.on("history.get", Id.class, p -> history(studio.history.get(p.id())));
        rpc.on("history.previous", Previous.class, p -> {
            Records.HistoryEntry e = studio.history.previous(p.itemId(), p.before());
            return e == null ? Map.of() : history(e);
        });
        rpc.on("history.delete", Id.class, p -> {
            studio.history.delete(p.id());
            return OK;
        });
        rpc.on("history.clear", Workspace.class, p -> {
            studio.history.clear(p.workspaceId());
            return OK;
        });

        // cookies
        rpc.on("cookies.list", Workspace.class, p -> Map.of("cookies", studio.cookies.jar(p.workspaceId()).all()));
        rpc.on("cookies.put", PutCookie.class, p -> {
            Cookie c = p.cookie();
            if (c.name().isBlank() && c.value().isBlank()) {
                throw new UserFacingException("A cookie needs a name or a value");
            }
            studio.cookies.jar(p.workspaceId()).put(new Cookie(c.name(), c.value(), c.domain().toLowerCase(Locale.ROOT).replaceFirst("^\\.", ""),
                    c.hostOnly(), c.path().isBlank() ? "/" : c.path(), c.expires(), c.secure(), c.httpOnly(), c.sameSite(),
                    c.created() == 0 ? System.currentTimeMillis() : c.created()));
            return OK;
        });
        rpc.on("cookies.delete", CookieKey.class, p -> {
            studio.cookies.jar(p.workspaceId()).remove(p.domain(), p.path(), p.name());
            return OK;
        });
        rpc.on("cookies.clear", ClearCookies.class, p -> {
            studio.cookies.jar(p.workspaceId()).clear(p.domain());
            return OK;
        });

        // app state
        rpc.on("state.get", State.class, p -> {
            JsonElement v = studio.kv.get(p.key());
            JsonObject o = new JsonObject();
            if (v != null) {
                o.add("value", v);
            }
            return o;
        });
        rpc.on("state.put", State.class, p -> {
            studio.kv.put(p.key(), p.value());
            return OK;
        });

        // import, export, code
        rpc.on("transfer.import", ImportParams.class, p -> {
            String text;
            if (p.path() != null) {
                try {
                    text = java.nio.file.Files.readString(Path.of(p.path()), java.nio.charset.StandardCharsets.UTF_8);
                } catch (IOException | java.io.UncheckedIOException e) {
                    throw new UserFacingException("Could not read " + p.path() + ": " + e.getMessage(), e);
                }
            } else if (p.url() != null && !p.url().isBlank()) {
                text = studio.fetchText(p.workspaceId(), p.url().strip());
            } else {
                text = p.text();
            }
            io.github.b077as.endpointstudio.transfer.Imported.Result parsed;
            try {
                if (io.github.b077as.endpointstudio.soap.WsdlImporter.looksLikeWsdl(text)) {
                    String location = p.path() != null ? p.path() : p.url() != null && !p.url().isBlank() ? p.url().strip() : null;
                    parsed = io.github.b077as.endpointstudio.soap.WsdlImporter.importWsdl(text, location, loc -> loc.matches("^https?://.*")
                            ? studio.fetchText(p.workspaceId(), loc)
                            : java.nio.file.Files.readString(Path.of(loc), java.nio.charset.StandardCharsets.UTF_8));
                } else {
                    parsed = io.github.b077as.endpointstudio.transfer.Transfer.parse(text);
                }
            } catch (IllegalArgumentException e) {
                throw new UserFacingException(e.getMessage(), e);
            }
            Map<String, Object> out = new HashMap<>();
            out.put("format", parsed.format);
            if (parsed.single != null) {
                out.put("request", parsed.single);
                out.put("name", parsed.singleName);
                out.put("summary", parsed.format);
                out.put("warnings", parsed.warnings);
                return out;
            }
            var applied = studio.transfer.apply(p.workspaceId(), parsed);
            out.put("summary", applied.summary());
            out.put("warnings", applied.warnings());
            if (applied.collectionId() != null) {
                out.put("collectionId", applied.collectionId());
            }
            if (applied.firstRequestId() != null) {
                out.put("firstRequestId", applied.firstRequestId());
            }
            return out;
        });
        rpc.on("transfer.refreshWsdl", RefreshParams.class, p -> {
            Records.Item coll = studio.items.get(p.collectionId());
            String location = io.github.b077as.endpointstudio.transfer.Transfer.wsdlLocation(
                    Json.GSON.fromJson(coll.data(), io.github.b077as.endpointstudio.model.ContainerSpec.class));
            if (location == null) {
                throw new UserFacingException("\"" + coll.name() + "\" was not imported from a WSDL address, so there is nothing to refresh it from");
            }
            io.github.b077as.endpointstudio.transfer.Imported.Result parsed;
            try {
                String text = location.matches("^https?://.*") ? studio.fetchText(p.workspaceId(), location)
                        : java.nio.file.Files.readString(Path.of(location), java.nio.charset.StandardCharsets.UTF_8);
                parsed = io.github.b077as.endpointstudio.soap.WsdlImporter.importWsdl(text, location, loc -> loc.matches("^https?://.*")
                        ? studio.fetchText(p.workspaceId(), loc)
                        : java.nio.file.Files.readString(Path.of(loc), java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException | java.io.UncheckedIOException e) {
                throw new UserFacingException("Could not read " + location + ": " + e.getMessage(), e);
            } catch (IllegalArgumentException e) {
                throw new UserFacingException(e.getMessage(), e);
            }
            var r = studio.transfer.refreshWsdl(p.collectionId(), parsed.collections.getFirst());
            Map<String, Object> out = new HashMap<>();
            out.put("summary", r.summary());
            out.put("added", r.added());
            out.put("missing", r.missing());
            out.put("warnings", parsed.warnings);
            return out;
        });
        rpc.on("transfer.export", ExportParams.class, p -> {
            List<String> ids;
            String suggested;
            if (p.itemId() != null) {
                Records.Item c = studio.items.collectionOf(p.itemId());
                ids = List.of(c.id());
                suggested = c.name().replaceAll("[\\\\/:*?\"<>|]", "_") + ("postman".equals(p.format()) ? ".postman_collection.json" : ".endpoint.json");
            } else {
                ids = studio.items.tree(p.workspaceId()).stream().filter(t -> t.parentId() == null).map(Records.TreeItem::id).toList();
                suggested = studio.workspaces.get(p.workspaceId()).name().replaceAll("[\\\\/:*?\"<>|]", "_") + ".endpoint.json";
            }
            String json = "postman".equals(p.format()) ? studio.transfer.exportPostman(ids.getFirst())
                    : studio.transfer.exportNative(p.workspaceId(), ids, p.includeEnvironments());
            Optional<Path> target = files.saveFile("Export", suggested);
            if (target.isEmpty()) {
                return Map.of("saved", false);
            }
            try {
                java.nio.file.Files.writeString(target.get(), json, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UserFacingException("Could not write the file: " + e.getMessage(), e);
            }
            return Map.of("saved", true, "path", target.get().toString());
        });
        rpc.on("transfer.codegen", CodegenParams.class, p -> {
            var preview = studio.preview(new Studio.SendParams(p.workspaceId(), p.itemId(), p.request(), p.environmentId(), null, null, false));
            String code = io.github.b077as.endpointstudio.transfer.CodeGen.generate(p.language() == null ? "curl" : p.language(),
                    preview.request(), preview.body());
            return Map.of("code", code, "languages", io.github.b077as.endpointstudio.transfer.CodeGen.LANGUAGES);
        });

        // files
        rpc.on("files.pick", Pick.class, p -> Map.of("files", describe(files.openFiles(p.title() == null ? "Choose files" : p.title(),
                p.multiple() == null || p.multiple()))));
        rpc.on("files.info", Paths.class, p -> Map.of("files", describe(p.paths().stream().map(Path::of).toList())));
    }

    // --------------------------------------------------------------------------------------------------------- helpers

    private static String clean(String name, String what) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty()) {
            throw new UserFacingException("The " + what + " needs a name");
        }
        if (n.length() > 200) {
            throw new UserFacingException("The name is too long (at most 200 characters)");
        }
        return n;
    }

    /** A collection's document with secret variable values filled in from the keystore, so the page edits real values. */
    private static Records.Item withVariables(Studio studio, Records.Item item) {
        if (!"collection".equals(item.kind())) {
            return item;
        }
        List<Variable> vars = studio.collectionVariables(item);
        JsonElement data = item.data().deepCopy();
        if (data.isJsonObject() && item.draft() == null) {
            data.getAsJsonObject().add("variables", Json.GSON.toJsonTree(vars));
        }
        JsonElement draft = item.draft() == null ? null : item.draft().deepCopy();
        if (draft != null && draft.isJsonObject()) {
            draft.getAsJsonObject().add("variables", Json.GSON.toJsonTree(vars));
        }
        return new Records.Item(item.id(), item.workspaceId(), item.parentId(), item.kind(), item.protocol(), item.name(), item.sort(), data,
                draft, item.created(), item.updated());
    }

    private static ResponseStore.Entry entry(Studio studio, String id) {
        ResponseStore.Entry e = studio.executor.responses().get(id);
        if (e == null) {
            throw new UserFacingException("This response is no longer in memory; send the request again");
        }
        return e;
    }

    private static byte[] readRange(io.github.b077as.endpointstudio.http.body.BodyStore store, long offset, int length) {
        try {
            return store.range(offset, length);
        } catch (IOException e) {
            throw new UserFacingException("The body could not be read: " + e.getMessage(), e);
        }
    }

    /** Runs a JSONPath or XPath over a response (by id) or over given text; returns the matches as text. */
    private static Map<String, Object> filter(Studio studio, Filter p) {
        String text = p.text();
        if (text == null) {
            ResponseStore.Entry e = entry(studio, required(p.id(), "id"));
            byte[] bytes = readRange(e.decoded(), 0, (int) Math.min(e.decoded().size(), 16 * 1024 * 1024));
            text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
        List<String> results = new ArrayList<>();
        if ("xpath".equals(p.kind())) {
            results.addAll(XmlSupport.evaluate(XmlSupport.parse(text.strip()), p.expression(), null));
        } else {
            JsonElement json;
            try {
                json = JsonParser.parseString(text);
            } catch (RuntimeException e) {
                throw new UserFacingException("The body is not valid JSON");
            }
            for (JsonElement m : JsonPath.compile(p.expression()).evaluate(json)) {
                results.add(Json.PRETTY.toJson(m));
            }
        }
        return Map.of("results", results, "count", results.size());
    }

    private static Map<String, Object> history(Records.HistoryEntry e) {
        Map<String, Object> out = new HashMap<>();
        out.put("summary", e.summary());
        out.put("request", e.request());
        JsonObject response = e.response().isJsonObject() ? e.response().getAsJsonObject().deepCopy() : new JsonObject();
        if (e.body() != null && response.has("body") && response.get("body").isJsonObject()) {
            JsonObject body = response.getAsJsonObject("body");
            if ("text".equals(body.has("kind") ? body.get("kind").getAsString() : "")) {
                Charset cs = body.has("charset") ? Charsets.forName(body.get("charset").getAsString()) : null;
                body.addProperty("text", new String(e.body(), cs == null ? java.nio.charset.StandardCharsets.UTF_8 : cs));
                body.addProperty("truncated", e.bodyTruncated() || (body.has("truncated") && body.get("truncated").getAsBoolean()));
            }
        }
        out.put("response", response);
        return out;
    }

    private static Auth resolveAuth(Studio studio, Token p) {
        var collection = p.itemId() == null ? null : studio.items.collectionOf(p.itemId());
        var scopes = studio.scopes(p.workspaceId(), collection != null && "collection".equals(collection.kind()) ? collection : null,
                p.environmentId(), null);
        var resolver = new io.github.b077as.endpointstudio.vars.VariableResolver(scopes, new io.github.b077as.endpointstudio.vars.DynamicVariables());
        Map<String, String> fields = new java.util.LinkedHashMap<>();
        p.auth().fields().forEach((k, v) -> fields.put(k, resolver.resolve(v)));
        return new Auth(p.auth().type(), fields);
    }

    /** "Get new token" in the OAuth 2 form: runs the grant now with the request's variables and the network settings. */
    private static OAuth2.Token oauthToken(Studio studio, Token p) {
        Auth auth = resolveAuth(studio, p);
        return studio.executor.oauth2Token(auth, studio.defaults(auth.get("tokenUrl")), studio.authorizationUi(), Boolean.TRUE.equals(p.force()));
    }

    private static JsonArray describe(List<Path> paths) {
        JsonArray out = new JsonArray();
        for (Path path : paths) {
            JsonObject o = new JsonObject();
            o.addProperty("path", path.toString());
            o.addProperty("name", path.getFileName() == null ? path.toString() : path.getFileName().toString());
            try {
                o.addProperty("size", Files.size(path));
                o.addProperty("exists", true);
            } catch (IOException e) {
                o.addProperty("exists", false);
            }
            out.add(o);
        }
        return out;
    }
}
