package io.github.b077as.endpointstudio.transfer;

import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.secrets.SecretStore;
import io.github.b077as.endpointstudio.soap.WsdlImporter;
import io.github.b077as.endpointstudio.store.Database;
import io.github.b077as.endpointstudio.store.EnvironmentStore;
import io.github.b077as.endpointstudio.store.ItemStore;
import io.github.b077as.endpointstudio.store.Json;
import io.github.b077as.endpointstudio.store.Records;
import io.github.b077as.endpointstudio.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WsdlRefreshTest {

    private static final String LOCATION = "https://hub.test/services/v2?wsdl";

    private static String wsdl(String... operations) {
        StringBuilder messages = new StringBuilder();
        StringBuilder portOps = new StringBuilder();
        StringBuilder bindingOps = new StringBuilder();
        for (String op : operations) {
            messages.append("<wsdl:message name=\"").append(op).append("In\"><wsdl:part name=\"x\" type=\"xs:string\"/></wsdl:message>");
            portOps.append("<wsdl:operation name=\"").append(op).append("\"><wsdl:input message=\"tns:").append(op).append("In\"/></wsdl:operation>");
            bindingOps.append("<wsdl:operation name=\"").append(op).append("\"><soap:operation soapAction=\"urn:hub/").append(op)
                    .append("\" style=\"rpc\"/><wsdl:input><soap:body use=\"literal\" namespace=\"urn:hub\"/></wsdl:input></wsdl:operation>");
        }
        return """
                <wsdl:definitions name="Hub" targetNamespace="urn:hub" xmlns:tns="urn:hub" xmlns:wsdl="http://schemas.xmlsoap.org/wsdl/"
                    xmlns:soap="http://schemas.xmlsoap.org/wsdl/soap/" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                  %s
                  <wsdl:portType name="HubPort">%s</wsdl:portType>
                  <wsdl:binding name="HubSoap" type="tns:HubPort"><soap:binding transport="http://schemas.xmlsoap.org/soap/http"/>%s</wsdl:binding>
                  <wsdl:service name="HubService"><wsdl:port name="HubSoap" binding="tns:HubSoap"><soap:address location="http://localhost/hub"/></wsdl:port></wsdl:service>
                </wsdl:definitions>""".formatted(messages, portOps, bindingOps);
    }

    private static Imported.Collection fresh(String... operations) {
        return WsdlImporter.importWsdl(wsdl(operations), LOCATION, loc -> {
            throw new java.io.FileNotFoundException(loc);
        }).collections.getFirst();
    }

    @Test
    void refreshAddsNewOperationsAndKeepsEverythingElse(@TempDir Path dir) {
        Database db = new Database(dir.resolve("studio.db"));
        SecretStore secrets = SecretStore.inMemory();
        WorkspaceStore ws = new WorkspaceStore(db, secrets);
        ItemStore items = new ItemStore(db);
        EnvironmentStore envs = new EnvironmentStore(db, secrets);
        String w = ws.ensureOne().id();
        Transfer transfer = new Transfer(items, envs, ws,
                c -> Json.GSON.fromJson(c.data(), ContainerSpec.class).variables(), (id, data) -> items.commit(id, data));

        Imported.Result first = WsdlImporter.importWsdl(wsdl("Alpha", "Beta"), LOCATION, loc -> "");
        String collection = transfer.apply(w, first).collectionId();
        assertEquals(LOCATION, Transfer.wsdlLocation(Json.GSON.fromJson(items.get(collection).data(), ContainerSpec.class)));

        // the user repoints the endpoint and edits a request: neither may be lost
        Records.Item coll = items.get(collection);
        ContainerSpec spec = Json.GSON.fromJson(coll.data(), ContainerSpec.class);
        items.commit(collection, Json.GSON.toJsonTree(new ContainerSpec(spec.auth(), spec.headers(),
                List.of(new Variable("endpoint", "https://mine.test/hub", true, false, null)), spec.scripts(), spec.description())));
        Records.Item alpha = items.requestsUnder(collection).getFirst();
        items.rename(alpha.id(), "Alpha (mine)");

        Transfer.Refreshed r = transfer.refreshWsdl(collection, fresh("Alpha", "Beta", "Gamma"));
        assertEquals(List.of("HubSoap › Gamma"), r.added());
        assertTrue(r.missing().isEmpty());
        List<Records.Item> requests = items.requestsUnder(collection);
        assertEquals(3, requests.size());
        assertTrue(requests.stream().anyMatch(x -> x.name().equals("Alpha (mine)")));
        assertTrue(requests.stream().allMatch(x -> collection.equals(x.parentId())), "a single port keeps its operations in the collection");
        ContainerSpec after = Json.GSON.fromJson(items.get(collection).data(), ContainerSpec.class);
        assertEquals("https://mine.test/hub", after.variables().getFirst().value());

        // refreshing again changes nothing
        assertTrue(transfer.refreshWsdl(collection, fresh("Alpha", "Beta", "Gamma")).added().isEmpty());
        assertEquals(3, items.requestsUnder(collection).size());

        // an operation that disappeared is reported and kept
        Transfer.Refreshed gone = transfer.refreshWsdl(collection, fresh("Alpha", "Gamma"));
        assertEquals(List.of("Beta"), gone.missing());
        assertEquals(3, items.requestsUnder(collection).size());
    }

    @Test
    void locationIsOnlyKnownForWsdlCollections() {
        assertNull(Transfer.wsdlLocation(ContainerSpec.EMPTY));
        assertNull(Transfer.wsdlLocation(new ContainerSpec(null, null, null, null, "Imported from a WSDL")));
        assertEquals("C:/specs/hub.wsdl", Transfer.wsdlLocation(new ContainerSpec(null, null, null, null, "Imported from C:/specs/hub.wsdl")));
    }
}
