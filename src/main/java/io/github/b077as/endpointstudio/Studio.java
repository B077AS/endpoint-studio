package io.github.b077as.endpointstudio;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import io.github.b077as.endpointstudio.auth.OAuth2;
import io.github.b077as.endpointstudio.checks.CheckEvaluator;
import io.github.b077as.endpointstudio.exec.Defaults;
import io.github.b077as.endpointstudio.exec.ExecutionResult;
import io.github.b077as.endpointstudio.exec.RequestExecutor;
import io.github.b077as.endpointstudio.exec.ResponseStore;
import io.github.b077as.endpointstudio.http.h2.Http2Client;
import io.github.b077as.endpointstudio.http.tls.TlsFactory;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.http.wire.CancelToken;
import io.github.b077as.endpointstudio.http.wire.ProxyConfig;
import io.github.b077as.endpointstudio.http.wire.WireClient;
import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.secrets.SecretStore;
import io.github.b077as.endpointstudio.settings.Settings;
import io.github.b077as.endpointstudio.settings.SettingsStore;
import io.github.b077as.endpointstudio.store.CookieStore;
import io.github.b077as.endpointstudio.store.Database;
import io.github.b077as.endpointstudio.store.EnvironmentStore;
import io.github.b077as.endpointstudio.store.HistoryStore;
import io.github.b077as.endpointstudio.store.ItemStore;
import io.github.b077as.endpointstudio.store.Json;
import io.github.b077as.endpointstudio.store.KvStore;
import io.github.b077as.endpointstudio.store.Records;
import io.github.b077as.endpointstudio.store.WorkspaceStore;
import io.github.b077as.endpointstudio.vars.VariableResolver;

import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The app's services in one place, used by the RPC handlers: stores, settings, secrets and the executor. Sending a request goes through
 * {@link #send}, which gathers the variable scopes, the inherited auth and headers, the cookie jar and the network settings, runs the
 * executor, applies captured values and writes history.
 */
public final class Studio implements AutoCloseable {

    private static final Type VARIABLES = new TypeToken<List<Variable>>() {}.getType();

    public final Database db;
    public final SettingsStore settings;
    public final SecretStore secrets;
    public final WorkspaceStore workspaces;
    public final ItemStore items;
    public final EnvironmentStore environments;
    public final HistoryStore history;
    public final CookieStore cookies;
    public final KvStore kv;
    public final RequestExecutor executor;
    public final io.github.b077as.endpointstudio.transfer.Transfer transfer;
    private final Map<String, CancelToken> running = new ConcurrentHashMap<>();
    private volatile OAuth2.AuthorizationUi authUi;

    public Studio(Path dataDir, SettingsStore settings, SecretStore secrets) {
        this.db = new Database(dataDir.resolve("studio.db"));
        this.settings = settings;
        this.secrets = secrets;
        this.workspaces = new WorkspaceStore(db, secrets);
        this.items = new ItemStore(db);
        this.environments = new EnvironmentStore(db, secrets);
        this.history = new HistoryStore(db);
        this.cookies = new CookieStore(db);
        this.kv = new KvStore(db);
        OAuth2 oauth2 = new OAuth2(new SecretTokenStore(secrets));
        this.executor = new RequestExecutor(new WireClient(), new Http2Client(), new TlsFactory(), oauth2, new ResponseStore(30));
        settings.onChange(s -> executor.resetConnections());
        this.transfer = new io.github.b077as.endpointstudio.transfer.Transfer(items, environments, workspaces, this::collectionVariables,
                this::saveContainer);
    }

    public void setAuthorizationUi(OAuth2.AuthorizationUi ui) {
        this.authUi = ui;
    }

    public OAuth2.AuthorizationUi authorizationUi() {
        return authUi;
    }

    @Override
    public void close() {
        running.values().forEach(t -> t.cancel("The app is closing"));
        executor.close();
    }

    // ------------------------------------------------------------------------------------------------------------ sending

    /**
     * @param workspaceId   the workspace (cookies, globals, history)
     * @param itemId        the saved request this comes from (for inheritance and history), or null for an unsaved request
     * @param spec          the request as edited (the draft)
     * @param environmentId the active environment, or null
     * @param locals        values from scripts or a runner row (narrowest scope), may be null
     * @param sendId        chosen by the page, to cancel with {@link #cancel}
     * @param saveHistory   write a history row
     */
    public record SendParams(String workspaceId, String itemId, RequestSpec spec, String environmentId, Map<String, String> locals,
                             String sendId, boolean saveHistory) {}

    /** The result plus the local values captured by this send (environment/collection/global ones are already saved). */
    public record SendOutcome(ExecutionResult result, Map<String, String> locals) {}

    public SendOutcome send(SendParams p) {
        List<Records.Item> chain = p.itemId() == null ? List.of() : items.ancestors(p.itemId());
        List<ContainerSpec> parents = new ArrayList<>();
        for (Records.Item container : chain) {
            JsonElement data = container.draft() != null ? container.draft() : container.data();
            parents.add(Json.GSON.fromJson(data, ContainerSpec.class));
        }
        Records.Item collection = chain.isEmpty() ? null : chain.getFirst();
        List<VariableResolver.Scope> scopes = scopes(p.workspaceId(), collection, p.environmentId(), p.locals());
        Defaults defaults = defaults(p.spec().url());
        CancelToken token = new CancelToken();
        if (p.sendId() != null) {
            running.put(p.sendId(), token);
        }
        ExecutionResult result;
        try {
            result = executor.execute(new RequestExecutor.Input(p.spec(), parents, scopes, cookies.jar(p.workspaceId()), defaults, authUi, null),
                    token);
        } finally {
            if (p.sendId() != null) {
                running.remove(p.sendId());
            }
        }
        Map<String, String> locals = applyCaptures(p, collection, result.captures());
        if (p.saveHistory()) {
            saveHistory(p, result);
        }
        return new SendOutcome(result, locals);
    }

    /** The request as it would be sent, for code generation (variables, inherited headers and auth applied). */
    public RequestExecutor.Preview preview(SendParams p) {
        List<Records.Item> chain = p.itemId() == null ? List.of() : items.ancestors(p.itemId());
        List<ContainerSpec> parents = new ArrayList<>();
        for (Records.Item container : chain) {
            parents.add(Json.GSON.fromJson(container.draft() != null ? container.draft() : container.data(), ContainerSpec.class));
        }
        Records.Item collection = chain.isEmpty() ? null : chain.getFirst();
        return executor.preview(new RequestExecutor.Input(p.spec(), parents, scopes(p.workspaceId(), collection, p.environmentId(), p.locals()),
                cookies.jar(p.workspaceId()), defaults(p.spec().url()), null, null));
    }

    /** Downloads a text (an import from a URL) with the app's network settings. */
    public String fetchText(String workspaceId, String url) {
        RequestSpec spec = RequestSpec.http("GET", url);
        ExecutionResult r = send(new SendParams(workspaceId, null, spec, null, null, null, false)).result();
        if (r.error() != null) {
            throw new io.github.b077as.endpointstudio.UserFacingException("Could not download " + url + ": " + r.error().message());
        }
        if (r.status() / 100 != 2) {
            throw new io.github.b077as.endpointstudio.UserFacingException("Could not download " + url + ": HTTP " + r.status());
        }
        ResponseStore.Entry entry = executor.responses().get(r.id());
        try {
            return new String(entry.decoded().bytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new io.github.b077as.endpointstudio.UserFacingException("Could not read the download: " + e.getMessage(), e);
        }
    }

    public boolean cancel(String sendId) {
        CancelToken token = running.get(sendId);
        if (token != null) {
            token.cancel("Cancelled");
            return true;
        }
        return false;
    }

    /** The variable scopes narrowest first: local, environment, collection, globals. */
    public List<VariableResolver.Scope> scopes(String workspaceId, Records.Item collection, String environmentId, Map<String, String> locals) {
        List<VariableResolver.Scope> scopes = new ArrayList<>();
        if (locals != null && !locals.isEmpty()) {
            scopes.add(VariableResolver.Scope.of("local", locals));
        }
        if (environmentId != null) {
            try {
                Records.Environment env = environments.get(environmentId);
                scopes.add(scope(env.name(), env.variables()));
            } catch (io.github.b077as.endpointstudio.store.NotFoundException gone) {
                // the environment was deleted meanwhile: send without it
            }
        }
        if (collection != null) {
            scopes.add(scope(collection.name(), collectionVariables(collection)));
        }
        scopes.add(scope("Globals", workspaces.get(workspaceId).globals()));
        return scopes;
    }

    private static VariableResolver.Scope scope(String name, List<Variable> vars) {
        Map<String, String> values = new LinkedHashMap<>();
        Set<String> secret = new HashSet<>();
        for (Variable v : vars) {
            if (v.isEnabled() && !v.key().isBlank()) {
                values.put(v.key(), v.value());
                if (v.isSecret()) {
                    secret.add(v.key());
                }
            }
        }
        return new VariableResolver.Scope(name, values, secret);
    }

    /** A collection's variables, secret values filled in from the keystore. */
    public List<Variable> collectionVariables(Records.Item collection) {
        JsonElement data = collection.draft() != null ? collection.draft() : collection.data();
        if (!data.isJsonObject() || !data.getAsJsonObject().has("variables")) {
            return List.of();
        }
        List<Variable> vars = Json.GSON.fromJson(data.getAsJsonObject().get("variables"), VARIABLES);
        List<Variable> out = new ArrayList<>();
        for (Variable v : vars) {
            out.add(v.isSecret() ? v.withValue(secrets.get(SecretStore.collectionKey(collection.id(), v.key())).orElse("")) : v);
        }
        return out;
    }

    /** Saves a container's document (collection/folder settings), moving secret collection variables into the keystore. */
    public Records.Item saveContainer(String id, JsonElement data) {
        Records.Item item = items.get(id);
        JsonElement value = data.deepCopy();
        if ("collection".equals(item.kind()) && value.isJsonObject() && value.getAsJsonObject().has("variables")) {
            List<Variable> vars = Json.GSON.fromJson(value.getAsJsonObject().get("variables"), VARIABLES);
            List<Variable> stored = new ArrayList<>();
            for (Variable v : vars) {
                String key = SecretStore.collectionKey(id, v.key());
                if (v.isSecret()) {
                    secrets.put(key, v.value());
                    stored.add(v.withValue(""));
                } else {
                    secrets.delete(key);
                    stored.add(v);
                }
            }
            value.getAsJsonObject().add("variables", Json.GSON.toJsonTree(stored));
        }
        return items.commit(id, value);
    }

    private Map<String, String> applyCaptures(SendParams p, Records.Item collection, List<CheckEvaluator.CaptureResult> captures) {
        Map<String, String> locals = new HashMap<>();
        for (CheckEvaluator.CaptureResult c : captures) {
            if (c.value() == null) {
                continue;
            }
            switch (c.scope()) {
                case "local" -> locals.put(c.variable(), c.value());
                case "collection" -> {
                    if (collection != null) {
                        setCollectionVariable(collection.id(), c.variable(), c.value());
                    } else {
                        locals.put(c.variable(), c.value());
                    }
                }
                case "global" -> setGlobal(p.workspaceId(), c.variable(), c.value());
                default -> {
                    if (p.environmentId() != null) {
                        environments.setVariable(p.environmentId(), c.variable(), c.value());
                    } else {
                        setGlobal(p.workspaceId(), c.variable(), c.value()); // no environment selected: keep it somewhere
                    }
                }
            }
        }
        return locals;
    }

    public void setGlobal(String workspaceId, String key, String value) {
        List<Variable> globals = new ArrayList<>(workspaces.get(workspaceId).globals());
        boolean found = false;
        for (int i = 0; i < globals.size(); i++) {
            if (globals.get(i).key().equals(key)) {
                globals.set(i, globals.get(i).withValue(value));
                found = true;
            }
        }
        if (!found) {
            globals.add(new Variable(key, value, true, false, null));
        }
        workspaces.setGlobals(workspaceId, globals);
    }

    public void setCollectionVariable(String collectionId, String key, String value) {
        Records.Item collection = items.get(collectionId);
        List<Variable> vars = new ArrayList<>(collectionVariables(collection));
        boolean found = false;
        for (int i = 0; i < vars.size(); i++) {
            if (vars.get(i).key().equals(key)) {
                vars.set(i, vars.get(i).withValue(value));
                found = true;
            }
        }
        if (!found) {
            vars.add(new Variable(key, value, true, false, null));
        }
        JsonObject data = (collection.draft() != null ? collection.draft() : collection.data()).deepCopy().getAsJsonObject();
        data.add("variables", Json.GSON.toJsonTree(vars));
        saveContainer(collectionId, data);
    }

    private void saveHistory(SendParams p, ExecutionResult r) {
        byte[] body = null;
        boolean truncated = false;
        ResponseStore.Entry entry = executor.responses().get(r.id());
        if (entry != null) {
            try {
                long size = entry.decoded().size();
                body = entry.decoded().range(0, (int) Math.min(size, HistoryStore.MAX_BODY));
                truncated = size > HistoryStore.MAX_BODY;
            } catch (java.io.IOException e) {
                body = null;
            }
        }
        // the response document without the body text (the bytes are stored on their own)
        JsonObject response = Json.GSON.toJsonTree(r).getAsJsonObject();
        if (response.has("body") && response.get("body").isJsonObject()) {
            response.getAsJsonObject("body").remove("text");
        }
        String method = p.spec().isSoap() ? "SOAP" : p.spec().method().toUpperCase(java.util.Locale.ROOT);
        String url = r.sent() != null ? r.sent().url() : p.spec().url();
        Records.HistorySummary summary = new Records.HistorySummary(r.id(), p.itemId(), p.spec().isSoap() ? "soap" : "http", method, url,
                r.status(), r.error() == null ? null : r.error().message(), r.totalMs(), r.body() == null ? 0 : r.body().size(), r.startedAt());
        history.add(p.workspaceId(), summary, Json.GSON.toJsonTree(p.spec()), response, body, truncated, settings.get().historyKeep());
    }

    // ------------------------------------------------------------------------------------------------------------ settings → defaults

    /** The request defaults for a URL (the system proxy can differ per URL). */
    public Defaults defaults(String url) {
        Settings s = settings.get();
        Settings.Requests r = s.requests();
        ProxyConfig proxy = proxy(s.network(), url);
        List<Defaults.ClientCertRule> certs = new ArrayList<>();
        for (Settings.Certificates.ClientCert c : s.certificates().clients()) {
            certs.add(new Defaults.ClientCertRule(c.host(), c.certFile(), c.keyFile(), secrets.get("cert/" + c.host()).orElse(null)));
        }
        long maxBody = r.maxBodyMb() <= 0 ? 0 : (long) r.maxBodyMb() * 1024 * 1024;
        return new Defaults(r.timeoutMs(), r.connectTimeoutMs(), r.followRedirects(), r.maxRedirects(), r.verifyTls(), r.httpVersion(),
                r.userAgent() == null ? Defaults.USER_AGENT : r.userAgent(), r.cookieJar(), r.encodeUrl(), r.keepMethodOnRedirect(),
                r.forwardAuthOnRedirect(), 32 * 1024 * 1024, maxBody, r.reuseConnections(), proxy, s.network().noProxy(),
                s.certificates().caFiles(), certs, r.tlsMin(), r.tlsMax(), s.network().resolve());
    }

    private ProxyConfig proxy(Settings.Network n, String url) {
        switch (n.proxyMode()) {
            case "manual" -> {
                if (n.proxyHost().isBlank()) {
                    return ProxyConfig.NONE;
                }
                ProxyConfig.Type type = switch (n.proxyType()) {
                    case "socks5" -> ProxyConfig.Type.SOCKS5;
                    case "socks4" -> ProxyConfig.Type.SOCKS4;
                    default -> ProxyConfig.Type.HTTP;
                };
                String user = n.proxyUser().isBlank() ? null : n.proxyUser();
                return new ProxyConfig(type, n.proxyHost(), n.proxyPort(), user, user == null ? null : secrets.get("proxy/password").orElse(""),
                        n.proxyRemoteDns());
            }
            case "system" -> {
                try {
                    UrlParts parts = UrlParts.parse(url.contains("{{") ? "http://example.com" : url);
                    System.setProperty("java.net.useSystemProxies", "true");
                    List<Proxy> proxies = ProxySelector.getDefault().select(new URI(parts.scheme() + "://" + parts.asciiHost() + "/"));
                    for (Proxy p : proxies) {
                        if (p.address() instanceof InetSocketAddress a) {
                            return new ProxyConfig(p.type() == Proxy.Type.SOCKS ? ProxyConfig.Type.SOCKS5 : ProxyConfig.Type.HTTP,
                                    a.getHostString(), a.getPort(), null, null, true);
                        }
                    }
                } catch (Exception ignored) {
                    // no system proxy can be determined: go direct
                }
                return ProxyConfig.NONE;
            }
            default -> {
                return ProxyConfig.NONE;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------ OAuth tokens

    /** OAuth 2 tokens in the OS keystore, so a restart keeps you signed in. */
    private record SecretTokenStore(SecretStore secrets) implements OAuth2.TokenStore {
        @Override
        public OAuth2.Token load(String key) {
            return secrets.get("oauth2/" + Integer.toHexString(key.hashCode())).map(json -> Json.GSON.fromJson(json, OAuth2.Token.class)).orElse(null);
        }

        @Override
        public void save(String key, OAuth2.Token token) {
            try {
                secrets.put("oauth2/" + Integer.toHexString(key.hashCode()), Json.GSON.toJson(token));
            } catch (IllegalArgumentException tooLong) {
                // very long tokens do not fit the Windows store: they stay in memory for this run
            }
        }

        @Override
        public void delete(String key) {
            secrets.delete("oauth2/" + Integer.toHexString(key.hashCode()));
        }
    }

    /** All variables visible to a request, with the scope each comes from (hover cards, autocompletion). */
    public JsonArray visibleVariables(String workspaceId, String itemId, String environmentId) {
        Records.Item collection = null;
        if (itemId != null) {
            List<Records.Item> chain = items.ancestors(itemId);
            collection = chain.isEmpty() ? items.get(itemId) : chain.getFirst();
            if (!"collection".equals(collection.kind())) {
                collection = null;
            }
        }
        // same order as scopes(): environment, collection, globals; each tagged with where it is stored so the page can edit it in place
        record Owned(String kind, String ownerId, VariableResolver.Scope scope) {}
        List<Owned> owned = new ArrayList<>();
        if (environmentId != null) {
            try {
                Records.Environment env = environments.get(environmentId);
                owned.add(new Owned("environment", env.id(), scope(env.name(), env.variables())));
            } catch (io.github.b077as.endpointstudio.store.NotFoundException gone) {
                // deleted meanwhile
            }
        }
        if (collection != null) {
            owned.add(new Owned("collection", collection.id(), scope(collection.name(), collectionVariables(collection))));
        }
        owned.add(new Owned("globals", workspaceId, scope("Globals", workspaces.get(workspaceId).globals())));
        JsonArray out = new JsonArray();
        Set<String> seen = new HashSet<>();
        for (Owned o : owned) {
            o.scope().values().forEach((k, v) -> {
                JsonObject j = new JsonObject();
                j.addProperty("name", k);
                j.addProperty("value", v);
                j.addProperty("scope", o.scope().name());
                j.addProperty("kind", o.kind());
                j.addProperty("ownerId", o.ownerId());
                j.addProperty("secret", o.scope().secrets().contains(k));
                j.addProperty("shadowed", !seen.add(k));
                out.add(j);
            });
        }
        return out;
    }
}
