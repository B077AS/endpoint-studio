package io.github.b077as.endpointstudio.transfer;

import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.auth.OAuth2;
import io.github.b077as.endpointstudio.exec.Defaults;
import io.github.b077as.endpointstudio.exec.RequestExecutor;
import io.github.b077as.endpointstudio.exec.ResponseStore;
import io.github.b077as.endpointstudio.http.h2.Http2Client;
import io.github.b077as.endpointstudio.http.tls.TlsFactory;
import io.github.b077as.endpointstudio.http.wire.WireClient;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.secrets.SecretStore;
import io.github.b077as.endpointstudio.store.Database;
import io.github.b077as.endpointstudio.store.EnvironmentStore;
import io.github.b077as.endpointstudio.store.ItemStore;
import io.github.b077as.endpointstudio.store.Records;
import io.github.b077as.endpointstudio.store.WorkspaceStore;
import io.github.b077as.endpointstudio.vars.VariableResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferTest {

    private static final String POSTMAN = """
            { "info": { "name": "Payments", "schema": "https://schema.getpostman.com/json/collection/v2.1.0/collection.json" },
              "auth": { "type": "bearer", "bearer": [ { "key": "token", "value": "{{token}}", "type": "string" } ] },
              "variable": [ { "key": "base", "value": "https://api.test" } ],
              "item": [
                { "name": "Customers", "item": [
                  { "name": "Create customer",
                    "event": [ { "listen": "test", "script": { "exec": [ "pm.test('ok', () => {});" ] } } ],
                    "request": { "method": "POST",
                      "header": [ { "key": "X-Trace", "value": "1" }, { "key": "X-Off", "value": "0", "disabled": true } ],
                      "url": { "raw": "{{base}}/v1/customers/:id?expand=subs", "host": ["{{base}}"], "path": ["v1","customers",":id"],
                               "query": [ { "key": "expand", "value": "subs" } ], "variable": [ { "key": "id", "value": "42" } ] },
                      "body": { "mode": "raw", "raw": "{\\"name\\":\\"Ana\\"}", "options": { "raw": { "language": "json" } } } } },
                  { "name": "Upload", "request": { "method": "POST", "url": "{{base}}/up",
                      "body": { "mode": "formdata", "formdata": [ { "key": "f", "type": "file", "src": "/tmp/a.png" }, { "key": "n", "value": "x", "type": "text" } ] },
                      "auth": { "type": "basic", "basic": { "username": "u", "password": "p" } } } }
                ] }
              ] }""";

    @Test
    void postmanCollections() {
        Imported.Result r = Transfer.parse(POSTMAN);
        assertEquals("Postman collection", r.format);
        Imported.Collection c = r.collections.getFirst();
        assertEquals("Payments", c.name());
        assertEquals("bearer", c.spec().auth().type());
        assertEquals("{{token}}", c.spec().auth().get("token"));
        assertEquals("base", c.spec().variables().getFirst().key());
        Imported.Node folder = c.items().getFirst();
        assertEquals("Customers", folder.name());
        RequestSpec create = folder.children().getFirst().request();
        assertEquals("POST", create.method());
        assertEquals("{{base}}/v1/customers/:id", create.url());
        assertEquals(List.of(KeyValue.of("expand", "subs")), create.params());
        assertEquals("42", create.pathVars().getFirst().value());
        assertFalse(create.headers().get(1).isEnabled());
        assertEquals("json", create.body().mode());
        assertEquals("inherit", create.auth().type());
        assertTrue(create.scripts().post().contains("pm.test"));
        RequestSpec upload = folder.children().get(1).request();
        assertEquals("multipart", upload.body().mode());
        assertEquals("/tmp/a.png", upload.body().multipart().getFirst().files().getFirst().path());
        assertEquals("basic", upload.auth().type(), "v2.0-style auth objects work too");
        assertEquals("u", upload.auth().get("username"));
        assertEquals(2, r.requestCount());
    }

    @Test
    void postmanRoundTrip() {
        Imported.Collection c = Transfer.parse(POSTMAN).collections.getFirst();
        String exported = PostmanFormat.exportCollection(c).toString();
        Imported.Collection again = Transfer.parse(exported).collections.getFirst();
        RequestSpec a = c.items().getFirst().children().getFirst().request();
        RequestSpec b = again.items().getFirst().children().getFirst().request();
        assertEquals(a.method(), b.method());
        assertEquals(a.url(), b.url());
        assertEquals(a.params(), b.params());
        assertEquals(a.body().text(), b.body().text());
        assertEquals(a.headers().size(), b.headers().size());
        assertEquals(c.spec().auth(), again.spec().auth());
    }

    @Test
    void postmanEnvironmentsAndGlobals() {
        Imported.Result env = Transfer.parse("{\"name\":\"staging\",\"values\":[{\"key\":\"base\",\"value\":\"x\",\"enabled\":true},"
                + "{\"key\":\"tok\",\"value\":\"s\",\"type\":\"secret\"}],\"_postman_variable_scope\":\"environment\"}");
        assertEquals("staging", env.environments.getFirst().name());
        assertTrue(env.environments.getFirst().variables().get(1).isSecret());
        Imported.Result globals = Transfer.parse("{\"name\":\"g\",\"values\":[{\"key\":\"a\",\"value\":\"1\"}],\"_postman_variable_scope\":\"globals\"}");
        assertEquals(1, globals.globals.size());
    }

    @Test
    void insomniaV4() {
        String json = """
                { "_type": "export", "__export_format": 4, "resources": [
                  { "_id": "wrk_1", "_type": "workspace", "name": "Shop" },
                  { "_id": "env_base", "_type": "environment", "parentId": "wrk_1", "data": { "base": "https://shop.test", "auth": { "token": "t" } } },
                  { "_id": "env_dev", "_type": "environment", "parentId": "env_base", "name": "dev", "data": { "base": "http://localhost:3000" } },
                  { "_id": "fld_1", "_type": "request_group", "parentId": "wrk_1", "name": "Orders", "metaSortKey": 1 },
                  { "_id": "req_1", "_type": "request", "parentId": "fld_1", "name": "List orders", "method": "GET",
                    "url": "{{ _.base }}/orders?page=1", "headers": [ { "name": "Authorization", "value": "Bearer {{ _.auth.token }}" } ],
                    "authentication": { "type": "bearer", "token": "{{ _.auth.token }}" }, "body": {} },
                  { "_id": "req_2", "_type": "request", "parentId": "wrk_1", "name": "Create", "method": "POST", "url": "{{ _.base }}/orders",
                    "body": { "mimeType": "application/json", "text": "{\\"a\\":1}" }, "headers": [] }
                ] }""";
        Imported.Result r = Transfer.parse(json);
        assertEquals("Insomnia v4", r.format);
        Imported.Collection c = r.collections.getFirst();
        assertEquals("Shop", c.name());
        assertEquals("https://shop.test", c.spec().variables().getFirst().value());
        assertEquals("auth.token", c.spec().variables().get(1).key(), "nested environment data is flattened");
        assertEquals("dev", r.environments.getFirst().name());
        Imported.Node orders = c.items().stream().filter(n -> n.kind().equals("folder")).findFirst().orElseThrow();
        RequestSpec list = orders.children().getFirst().request();
        assertEquals("{{base}}/orders", list.url());
        assertEquals("1", list.params().getFirst().value());
        assertEquals("Bearer {{auth.token}}", list.headers().getFirst().value());
        assertEquals("bearer", list.auth().type());
        assertEquals("json", c.items().stream().filter(n -> n.kind().equals("request")).findFirst().orElseThrow().request().body().mode());
    }

    @Test
    void insomniaV5Yaml() {
        String yaml = """
                type: collection.insomnia.rest/5.0
                name: Demo
                collection:
                  - name: Users
                    children:
                      - name: Get user
                        method: GET
                        url: "{{ _.base }}/users/1"
                        headers:
                          - name: Accept
                            value: application/json
                environments:
                  name: Base
                  data:
                    base: https://demo.test
                """;
        Imported.Result r = Transfer.parse(yaml);
        assertEquals("Insomnia v5", r.format);
        RequestSpec get = r.collections.getFirst().items().getFirst().children().getFirst().request();
        assertEquals("{{base}}/users/1", get.url());
        assertEquals("https://demo.test", r.collections.getFirst().spec().variables().getFirst().value());
    }

    @Test
    void openApi3Yaml() {
        String yaml = """
                openapi: 3.0.3
                info:
                  title: Pet Store
                servers:
                  - url: https://{env}.pets.test/v1
                    variables:
                      env:
                        default: api
                components:
                  securitySchemes:
                    bearerAuth:
                      type: http
                      scheme: bearer
                  schemas:
                    Pet:
                      type: object
                      required: [name]
                      properties:
                        id: { type: integer, readOnly: true }
                        name: { type: string, example: Rex }
                        tags: { type: array, items: { type: string } }
                        owner: { $ref: '#/components/schemas/Owner' }
                    Owner:
                      type: object
                      properties:
                        email: { type: string, format: email }
                security:
                  - bearerAuth: []
                paths:
                  /pets/{petId}:
                    parameters:
                      - name: petId
                        in: path
                        required: true
                        schema: { type: integer, example: 7 }
                    get:
                      tags: [pets]
                      summary: Get a pet
                      parameters:
                        - name: fields
                          in: query
                          schema: { type: string }
                    put:
                      tags: [pets]
                      summary: Update a pet
                      requestBody:
                        content:
                          application/json:
                            schema: { $ref: '#/components/schemas/Pet' }
                  /health:
                    get:
                      summary: Health
                      security: []
                """;
        Imported.Result r = Transfer.parse(yaml);
        assertEquals("OpenAPI 3.0.3", r.format);
        Imported.Collection c = r.collections.getFirst();
        assertEquals("Pet Store", c.name());
        assertEquals("https://api.pets.test/v1", c.spec().variables().getFirst().value());
        assertEquals("bearer", c.spec().auth().type());
        Imported.Node pets = c.items().getFirst();
        assertEquals("pets", pets.name());
        RequestSpec get = pets.children().getFirst().request();
        assertEquals("{{baseUrl}}/pets/:petId", get.url());
        assertEquals("7", get.pathVars().getFirst().value());
        assertFalse(get.params().getFirst().isEnabled(), "optional query parameters start off");
        RequestSpec put = pets.children().get(1).request();
        assertEquals("json", put.body().mode());
        assertTrue(put.body().text().contains("\"name\": \"Rex\""), put.body().text());
        assertFalse(put.body().text().contains("\"id\""), "readOnly properties are left out");
        assertTrue(put.body().text().contains("user@example.com"), "refs are followed");
        RequestSpec health = c.items().get(1).request();
        assertEquals("none", health.auth().type(), "security: [] means no auth");
    }

    @Test
    void swagger2() {
        String json = """
                { "swagger": "2.0", "info": { "title": "Old API" }, "host": "old.test", "basePath": "/api", "schemes": ["http"],
                  "paths": { "/items": { "post": { "summary": "Add", "parameters": [
                    { "in": "body", "name": "body", "schema": { "type": "object", "properties": { "n": { "type": "integer" } } } } ] } } } }""";
        Imported.Result r = Transfer.parse(json);
        assertEquals("http://old.test/api", r.collections.getFirst().spec().variables().getFirst().value());
        assertEquals("{\n  \"n\": 0\n}", r.collections.getFirst().items().getFirst().request().body().text());
    }

    @Test
    void har() {
        String json = """
                { "log": { "entries": [ { "request": { "method": "POST", "url": "https://h.test/a?x=1",
                  "headers": [ { "name": ":authority", "value": "h.test" }, { "name": "Content-Type", "value": "application/json" },
                               { "name": "X-A", "value": "1" }, { "name": "Host", "value": "h.test" } ],
                  "queryString": [ { "name": "x", "value": "1" } ], "postData": { "mimeType": "application/json", "text": "{}" } } } ] } }""";
        RequestSpec r = Transfer.parse(json).collections.getFirst().items().getFirst().request();
        assertEquals("https://h.test/a", r.url());
        assertEquals(List.of(KeyValue.of("X-A", "1")), r.headers());
        assertEquals("json", r.body().mode());
    }

    @Test
    void unknownAndXml() {
        assertThrows(IllegalArgumentException.class, () -> Transfer.parse("{\"hello\":1}"));
        assertThrows(IllegalArgumentException.class, () -> Transfer.parse(""));
        assertEquals("cURL", Transfer.parse("curl https://x.test").format);
    }

    @Test
    void nativeRoundTripThroughTheStore(@TempDir Path dir) {
        Database db = new Database(dir.resolve("studio.db"));
        SecretStore secrets = SecretStore.inMemory();
        WorkspaceStore ws = new WorkspaceStore(db, secrets);
        ItemStore items = new ItemStore(db);
        EnvironmentStore envs = new EnvironmentStore(db, secrets);
        String w = ws.ensureOne().id();
        Transfer transfer = new Transfer(items, envs, ws, c -> List.of(), (id, data) -> items.commit(id, data));
        Transfer.Applied applied = transfer.apply(w, Transfer.parse(POSTMAN));
        assertTrue(applied.summary().contains("2 requests"), applied.summary());
        envs.create(w, "staging", "#fff", List.of(new Variable("tok", "secret!", true, true, null)));
        String exported = transfer.exportNative(w, List.of(applied.collectionId()), true);
        assertFalse(exported.contains("secret!"), "secrets are never exported");
        Imported.Result back = Transfer.parse(exported);
        assertEquals("Endpoint Studio", back.format);
        assertEquals(2, back.requestCount());
        assertEquals("staging", back.environments.getFirst().name());
        String w2 = ws.create("Second").id();
        transfer.apply(w2, back);
        List<Records.TreeItem> tree = items.tree(w2);
        assertEquals(4, tree.size(), "collection, folder, two requests");
    }

    @Test
    void codeGeneration() {
        RequestExecutor executor = new RequestExecutor(new WireClient(), new Http2Client(), new TlsFactory(), new OAuth2(null), new ResponseStore(2));
        RequestSpec spec = RequestSpec.http("POST", "https://api.test/v1/items").withHeaders(List.of(KeyValue.of("X-Note", "it's"))).withBody(Body.raw("json", "{\"a\":\"b\"}"))
                .withAuth(new Auth("bearer", Map.of("token", "{{t}}")));
        RequestExecutor.Preview p = executor.preview(new RequestExecutor.Input(spec, null,
                List.of(VariableResolver.Scope.of("env", Map.of("t", "abc"))), null, Defaults.standard(), null, null));
        String curl = CodeGen.generate("curl", p.request(), p.body());
        assertEquals("""
                curl 'https://api.test/v1/items' \\
                  -H 'X-Note: it'\\''s' \\
                  -H 'Accept: */*' \\
                  -H 'Content-Type: application/json' \\
                  -H 'Authorization: Bearer abc' \\
                  --data-raw '{"a":"b"}'""", curl);
        assertTrue(CodeGen.generate("python", p.request(), p.body()).contains("requests.request(\"POST\", url, headers=headers"));
        assertTrue(CodeGen.generate("http", p.request(), p.body()).startsWith("POST /v1/items HTTP/1.1\nHost: api.test\n"));
        for (CodeGen.Language l : CodeGen.LANGUAGES) {
            assertFalse(CodeGen.generate(l.id(), p.request(), p.body()).isBlank(), l.id());
        }
        executor.close();
        JsonParser.parseString("{}");
    }
    private static RequestSpec get(String url, List<KeyValue> params) {
        return new RequestSpec(null, "GET", url, params, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void aQueryInTheUrlMovesIntoTheParametersOnce() {
        // the query in the URL and the same pairs in the parameters: sent once, not twice
        RequestSpec both = Transfer.splitQuery(get("{{baseUrl}}/users?limit=2&tier=gold",
                List.of(new KeyValue("limit", "2", true, null), new KeyValue("tier", "gold", true, null))));
        assertEquals("{{baseUrl}}/users", both.url());
        assertEquals(2, both.params().size());
        // only in the URL: the pairs become parameters; a fragment stays on the URL
        RequestSpec urlOnly = Transfer.splitQuery(get("https://x.test/a?q=1&flag#top", List.of()));
        assertEquals("https://x.test/a#top", urlOnly.url());
        assertEquals(List.of("q=1", "flag="), urlOnly.params().stream().map(p -> p.key() + "=" + p.value()).toList());
        // a '?' inside a variable is not a query; a URL without one is left alone
        RequestSpec variable = get("{{host?}}/a", List.of());
        assertEquals("{{host?}}/a", Transfer.splitQuery(variable).url());
        RequestSpec plain = get("https://x.test/a", List.of(new KeyValue("q", "1", true, null)));
        assertEquals(plain, Transfer.splitQuery(plain));
    }
}
