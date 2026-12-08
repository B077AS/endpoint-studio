package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.cookies.CookieJar;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.secrets.SecretStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreTest {

    @TempDir
    Path dir;
    Database db;
    SecretStore secrets;
    WorkspaceStore workspaces;
    ItemStore items;
    EnvironmentStore environments;
    HistoryStore history;
    String ws;

    @BeforeEach
    void setUp() {
        db = new Database(dir.resolve("studio.db"));
        secrets = SecretStore.inMemory();
        workspaces = new WorkspaceStore(db, secrets);
        items = new ItemStore(db);
        environments = new EnvironmentStore(db, secrets);
        history = new HistoryStore(db);
        ws = workspaces.ensureOne().id();
    }

    @Test
    void aFreshDatabaseHasOneWorkspace() {
        assertEquals(1, workspaces.list().size());
        assertEquals("My workspace", workspaces.list().getFirst().name());
        assertEquals(ws, workspaces.ensureOne().id(), "not created twice");
    }

    @Test
    void treeOperations() {
        Records.Item coll = items.create(ws, null, "collection", null, "Payments", null, null);
        Records.Item folder = items.create(ws, coll.id(), "folder", null, "Customers", null, null);
        Records.Item a = items.create(ws, folder.id(), "request", "http", "List", JsonParser.parseString("{\"method\":\"get\"}"), null);
        Records.Item b = items.create(ws, folder.id(), "request", "http", "Create", JsonParser.parseString("{\"method\":\"POST\"}"), null);
        Records.Item between = items.create(ws, folder.id(), "request", "soap", "Op", null, a.id());
        List<Records.TreeItem> tree = items.tree(ws);
        assertEquals(5, tree.size());
        assertEquals(List.of("List", "Op", "Create"), items.requestsUnder(coll.id()).stream().map(Records.Item::name).toList());
        assertEquals("GET", tree.stream().filter(t -> t.id().equals(a.id())).findFirst().orElseThrow().method());
        assertEquals("SOAP", tree.stream().filter(t -> t.id().equals(between.id())).findFirst().orElseThrow().method());

        items.move(b.id(), folder.id(), a.id());
        assertEquals(List.of("Create", "List", "Op"), items.requestsUnder(coll.id()).stream().map(Records.Item::name).toList());
        assertThrows(IllegalArgumentException.class, () -> items.move(folder.id(), folder.id(), null), "into itself");
        assertThrows(IllegalArgumentException.class, () -> items.create(ws, a.id(), "request", "http", "x", null, null), "inside a request");
        assertThrows(IllegalArgumentException.class, () -> items.create(ws, null, "request", "http", "x", null, null), "outside a collection");

        Records.Item copy = items.duplicate(folder.id());
        assertEquals("Customers copy", copy.name());
        assertEquals(6, items.requestsUnder(coll.id()).size());
        assertEquals(List.of(coll.id(), folder.id()), items.ancestors(a.id()).stream().map(Records.Item::id).toList());
        assertEquals(coll.id(), items.collectionOf(a.id()).id());

        items.delete(coll.id());
        assertTrue(items.tree(ws).isEmpty(), "deleting a collection deletes everything inside");
        assertThrows(NotFoundException.class, () -> items.get(a.id()));
    }

    @Test
    void draftsAreKeptUntilSavedOrDiscarded() {
        Records.Item coll = items.create(ws, null, "collection", null, "C", null, null);
        Records.Item r = items.create(ws, coll.id(), "request", "http", "R", JsonParser.parseString("{\"method\":\"GET\",\"url\":\"a\"}"), null);
        items.saveDraft(r.id(), JsonParser.parseString("{\"method\":\"DELETE\",\"url\":\"b\"}"));
        Records.TreeItem dirty = items.tree(ws).stream().filter(t -> t.id().equals(r.id())).findFirst().orElseThrow();
        assertTrue(dirty.dirty());
        assertEquals("DELETE", dirty.method(), "the sidebar shows the draft's method");
        assertEquals("a", items.get(r.id()).data().getAsJsonObject().get("url").getAsString());
        Records.Item discarded = items.discardDraft(r.id());
        assertNull(discarded.draft());
        assertEquals("GET", items.tree(ws).stream().filter(t -> t.id().equals(r.id())).findFirst().orElseThrow().method());
        items.saveDraft(r.id(), JsonParser.parseString("{\"method\":\"PUT\",\"url\":\"c\"}"));
        Records.Item saved = items.commit(r.id(), null);
        assertEquals("c", saved.data().getAsJsonObject().get("url").getAsString());
        assertNull(saved.draft());
    }

    @Test
    void environmentSecretsNeverReachTheDatabase() throws Exception {
        Records.Environment env = environments.create(ws, "staging", "#C98A12", List.of(
                new Variable("base", "https://staging", true, false, null), new Variable("token", "s3cr3t", true, true, null)));
        assertEquals("s3cr3t", environments.get(env.id()).variables().get(1).value(), "read back from the secret store");
        try (Connection c = db.open(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT data FROM environments")) {
            rs.next();
            assertFalse(rs.getString(1).contains("s3cr3t"));
        }
        environments.setVariable(env.id(), "customerId", "cus_1");
        assertEquals(3, environments.get(env.id()).variables().size());
        environments.update(env.id(), "staging", "#C98A12", true, List.of(new Variable("token", "plain", true, false, null)));
        assertTrue(secrets.get(SecretStore.envKey(env.id(), "token")).isEmpty(), "a secret made plain leaves the keystore");
        assertTrue(environments.get(env.id()).isProtected());
        Records.Environment copy = environments.duplicate(env.id());
        assertEquals("staging copy", copy.name());
        environments.delete(env.id());
        assertEquals(1, environments.list(ws).size());
    }

    @Test
    void globalsWithSecrets() {
        workspaces.setGlobals(ws, List.of(new Variable("apiKey", "k-123", true, true, null), new Variable("v", "1", true, false, null)));
        Records.Workspace w = workspaces.get(ws);
        assertEquals("k-123", w.globals().getFirst().value());
        assertEquals("k-123", secrets.get(SecretStore.globalKey(ws, "apiKey")).orElseThrow());
    }

    @Test
    void historyIsTrimmedAndSearchable() {
        for (int i = 0; i < 5; i++) {
            Records.HistorySummary s = new Records.HistorySummary("h" + i, "item1", "http", i % 2 == 0 ? "GET" : "POST",
                    "https://api.test/v" + i, 200 + i, null, 10.5, 100, 1000 + i);
            history.add(ws, s, JsonParser.parseString("{}"), JsonParser.parseString("{}"), new byte[] {1, 2}, false, 3);
        }
        List<Records.HistorySummary> all = history.list(ws, null, null, 100, 0);
        assertEquals(List.of("h4", "h3", "h2"), all.stream().map(Records.HistorySummary::id).toList());
        assertEquals(List.of("h3"), history.list(ws, null, "POST", 100, 0).stream().map(Records.HistorySummary::id).filter(id -> id.equals("h3")).toList());
        assertEquals(List.of("h4"), history.list(ws, null, "204", 100, 0).stream().map(Records.HistorySummary::id).toList());
        assertEquals("h3", history.previous("item1", 1004).summary().id());
        assertEquals(2, history.get("h4").body().length);
        history.clear(ws);
        assertTrue(history.list(ws, null, null, 10, 0).isEmpty());
    }

    @Test
    void cookiesSurviveARestart() {
        CookieStore store = new CookieStore(db);
        CookieJar jar = store.jar(ws);
        jar.store(List.of("session=abc; Path=/", "persist=1; Max-Age=3600"), true, "api.test", "/", System.currentTimeMillis());
        CookieStore reopened = new CookieStore(new Database(dir.resolve("studio.db")));
        assertEquals("session=abc; persist=1", reopened.jar(ws).header(true, "api.test", "/", System.currentTimeMillis()));
    }

    @Test
    void appState() {
        KvStore kv = new KvStore(db);
        kv.put("open", JsonParser.parseString("[\"a\",\"b\"]"));
        assertEquals(2, kv.get("open").getAsJsonArray().size());
        kv.put("open", null);
        assertNull(kv.get("open"));
    }

    @Test
    void aNewerSchemaIsRefused() throws Exception {
        try (Connection c = db.open(); Statement s = c.createStatement()) {
            s.execute("PRAGMA user_version = 99");
        }
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new Database(dir.resolve("studio.db")));
        assertTrue(e.getMessage().contains("newer version"));
    }
}
