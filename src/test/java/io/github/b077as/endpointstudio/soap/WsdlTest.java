package io.github.b077as.endpointstudio.soap;

import io.github.b077as.endpointstudio.checks.XmlSupport;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.transfer.Imported;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WsdlTest {

    private static final String TYPES_XSD = """
            <xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="urn:ledger:types" xmlns:t="urn:ledger:types"
                       elementFormDefault="qualified">
              <xs:simpleType name="Side">
                <xs:restriction base="xs:string"><xs:enumeration value="Debit"/><xs:enumeration value="Credit"/></xs:restriction>
              </xs:simpleType>
              <xs:complexType name="Money">
                <xs:simpleContent><xs:extension base="xs:decimal"><xs:attribute name="currency" type="xs:string" default="EUR"/></xs:extension></xs:simpleContent>
              </xs:complexType>
              <xs:complexType name="Line">
                <xs:sequence>
                  <xs:element name="account" type="xs:string"/>
                  <xs:element name="side" type="t:Side"/>
                  <xs:element name="amount" type="t:Money"/>
                  <xs:element name="memo" type="xs:string" minOccurs="0"/>
                </xs:sequence>
              </xs:complexType>
              <xs:complexType name="Node">
                <xs:sequence><xs:element name="name" type="xs:string"/><xs:element name="child" type="t:Node" minOccurs="0"/></xs:sequence>
              </xs:complexType>
            </xs:schema>""";

    private static final String WSDL = """
            <wsdl:definitions name="LedgerService" targetNamespace="urn:ledger" xmlns:tns="urn:ledger"
                xmlns:wsdl="http://schemas.xmlsoap.org/wsdl/" xmlns:soap="http://schemas.xmlsoap.org/wsdl/soap/"
                xmlns:soap12="http://schemas.xmlsoap.org/wsdl/soap12/" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:t="urn:ledger:types">
              <wsdl:types>
                <xs:schema targetNamespace="urn:ledger" elementFormDefault="qualified" xmlns:t="urn:ledger:types">
                  <xs:import namespace="urn:ledger:types" schemaLocation="types.xsd"/>
                  <xs:element name="PostJournalEntry">
                    <xs:complexType>
                      <xs:sequence>
                        <xs:element name="entryDate" type="xs:date"/>
                        <xs:element name="reference" type="xs:string"/>
                        <xs:element name="lines" type="t:Line" maxOccurs="unbounded"/>
                        <xs:choice><xs:element name="approver" type="xs:string"/><xs:element name="autoApprove" type="xs:boolean"/></xs:choice>
                        <xs:element name="tree" type="t:Node" minOccurs="0"/>
                      </xs:sequence>
                      <xs:attribute name="version" type="xs:int" use="required"/>
                    </xs:complexType>
                  </xs:element>
                  <xs:element name="PostJournalEntryResponse"><xs:complexType><xs:sequence><xs:element name="EntryId" type="xs:string"/></xs:sequence></xs:complexType></xs:element>
                  <xs:element name="Auth"><xs:complexType><xs:sequence><xs:element name="apiKey" type="xs:string"/></xs:sequence></xs:complexType></xs:element>
                </xs:schema>
              </wsdl:types>
              <wsdl:message name="PostIn"><wsdl:part name="parameters" element="tns:PostJournalEntry"/><wsdl:part name="auth" element="tns:Auth"/></wsdl:message>
              <wsdl:message name="PostOut"><wsdl:part name="parameters" element="tns:PostJournalEntryResponse"/></wsdl:message>
              <wsdl:message name="BalanceIn"><wsdl:part name="account" type="xs:string"/><wsdl:part name="asOf" type="xs:date"/></wsdl:message>
              <wsdl:portType name="LedgerPort">
                <wsdl:operation name="PostJournalEntry"><wsdl:documentation>Posts an entry</wsdl:documentation>
                  <wsdl:input message="tns:PostIn"/><wsdl:output message="tns:PostOut"/></wsdl:operation>
                <wsdl:operation name="GetBalance"><wsdl:input message="tns:BalanceIn"/></wsdl:operation>
              </wsdl:portType>
              <wsdl:binding name="LedgerSoap" type="tns:LedgerPort">
                <soap:binding transport="http://schemas.xmlsoap.org/soap/http" style="document"/>
                <wsdl:operation name="PostJournalEntry">
                  <soap:operation soapAction="urn:ledger/PostJournalEntry"/>
                  <wsdl:input><soap:header message="tns:PostIn" part="auth" use="literal"/><soap:body use="literal" parts="parameters"/></wsdl:input>
                </wsdl:operation>
                <wsdl:operation name="GetBalance">
                  <soap:operation soapAction="urn:ledger/GetBalance" style="rpc"/>
                  <wsdl:input><soap:body use="literal" namespace="urn:ledger:rpc"/></wsdl:input>
                </wsdl:operation>
              </wsdl:binding>
              <wsdl:binding name="LedgerSoap12" type="tns:LedgerPort">
                <soap12:binding transport="http://schemas.xmlsoap.org/soap/http"/>
                <wsdl:operation name="PostJournalEntry"><soap12:operation soapAction="urn:ledger/PostJournalEntry"/>
                  <wsdl:input><soap12:body use="literal" parts="parameters"/></wsdl:input></wsdl:operation>
                <wsdl:operation name="GetBalance"><soap12:operation soapAction="urn:ledger/GetBalance" style="rpc"/>
                  <wsdl:input><soap12:body use="literal" namespace="urn:ledger:rpc"/></wsdl:input></wsdl:operation>
              </wsdl:binding>
              <wsdl:service name="LedgerService">
                <wsdl:port name="LedgerSoap" binding="tns:LedgerSoap"><soap:address location="https://ledger.test/soap"/></wsdl:port>
                <wsdl:port name="LedgerSoap12" binding="tns:LedgerSoap12"><soap12:address location="https://ledger.test/soap12"/></wsdl:port>
              </wsdl:service>
            </wsdl:definitions>""";

    private static final Map<String, String> FILES = Map.of("https://ledger.test/wsdl/types.xsd", TYPES_XSD);

    private static Wsdl parse() {
        return WsdlParser.parse(WSDL, "https://ledger.test/wsdl/service.wsdl", loc -> {
            String f = FILES.get(loc);
            if (f == null) {
                throw new java.io.FileNotFoundException(loc);
            }
            return f;
        });
    }

    @Test
    void servicesPortsAndOperations() {
        Wsdl w = parse();
        assertEquals("LedgerService", w.name());
        assertTrue(w.warnings().isEmpty(), w.warnings().toString());
        Wsdl.Service s = w.services().getFirst();
        assertEquals(2, s.ports().size());
        Wsdl.Port p11 = s.ports().getFirst();
        assertFalse(p11.soap12());
        assertEquals("https://ledger.test/soap", p11.address());
        Wsdl.Operation post = p11.operations().getFirst();
        assertEquals("urn:ledger/PostJournalEntry", post.soapAction());
        assertEquals("document", post.style());
        assertEquals("PostJournalEntry", post.inputElement().getLocalPart());
        assertEquals(1, post.headerElements().size());
        assertEquals("Posts an entry", post.documentation());
        Wsdl.Operation balance = p11.operations().get(1);
        assertEquals("rpc", balance.style());
        assertEquals(2, balance.inputParts().size());
        assertTrue(s.ports().get(1).soap12());
    }

    @Test
    void documentLiteralSample() {
        Wsdl w = parse();
        Wsdl.Port port = w.services().getFirst().ports().getFirst();
        String env = SampleGenerator.envelope(w, port, port.operations().getFirst());
        Document doc = XmlSupport.parse(env); // well-formed
        assertEquals("Envelope", doc.getDocumentElement().getLocalName());
        assertEquals(SampleGenerator.SOAP11_ENV, doc.getDocumentElement().getNamespaceURI());
        // the header part, the wrapper element and qualified children
        assertEquals(List.of("?"), XmlSupport.evaluate(doc, "//soapenv:Header/ns1:Auth/ns1:apiKey", null));
        assertEquals(List.of("2026-01-01"), XmlSupport.evaluate(doc, "//ns1:PostJournalEntry/ns1:entryDate", null));
        assertEquals(List.of("0"), XmlSupport.evaluate(doc, "//ns1:PostJournalEntry/@version", null));
        // types from the imported schema, its own namespace, enum, simpleContent with default attribute
        assertEquals(List.of("Debit"), XmlSupport.evaluate(doc, "//ns1:lines/ns2:side", null));
        assertEquals(List.of("EUR"), XmlSupport.evaluate(doc, "//ns1:lines/ns2:amount/@currency", null));
        assertEquals(List.of("0.00"), XmlSupport.evaluate(doc, "//ns1:lines/ns2:amount", null));
        assertTrue(env.contains("<!-- 1 or more repetitions: -->"), env);
        assertTrue(env.contains("<!-- Optional: -->"), env);
        assertTrue(env.contains("You have a choice of the next 2 items"), env);
        assertTrue(env.contains("repeats itself"), "the recursive Node type stops");
    }

    @Test
    void rpcLiteralAndSoap12Samples() {
        Wsdl w = parse();
        Wsdl.Port p12 = w.services().getFirst().ports().get(1);
        String env = SampleGenerator.envelope(w, p12, p12.operations().get(1));
        Document doc = XmlSupport.parse(env);
        assertEquals(SampleGenerator.SOAP12_ENV, doc.getDocumentElement().getNamespaceURI());
        assertEquals(List.of("?"), XmlSupport.evaluate(doc, "//soap:Body/*[local-name()='GetBalance']/account", null), "rpc parts are unqualified");
        assertEquals("urn:ledger:rpc", XmlSupport.evaluate(doc, "namespace-uri(//soap:Body/*)", null).getFirst());
    }

    @Test
    void importAsCollection() {
        Imported.Result r = WsdlImporter.importWsdl(WSDL, "https://ledger.test/wsdl/service.wsdl", FILES::get);
        Imported.Collection c = r.collections.getFirst();
        assertEquals("LedgerService", c.name());
        assertEquals(2, c.items().size(), "two ports, two folders");
        assertEquals("LedgerSoapUrl", c.spec().variables().getFirst().key());
        assertEquals("https://ledger.test/soap", c.spec().variables().getFirst().value());
        RequestSpec post = c.items().getFirst().children().getFirst().request();
        assertTrue(post.isSoap());
        assertEquals("1.1", post.soap().version());
        assertEquals("urn:ledger/PostJournalEntry", post.soap().action());
        assertEquals("{{LedgerSoapUrl}}", post.url());
        assertTrue(post.body().text().contains("PostJournalEntry"));
        assertEquals("1.2", c.items().get(1).children().getFirst().request().soap().version());
    }

    @Test
    void missingImportsAndWrongDocuments() {
        Wsdl w = WsdlParser.parse(WSDL, "https://ledger.test/wsdl/service.wsdl", loc -> {
            throw new java.io.IOException("offline");
        });
        assertEquals(1, w.warnings().size());
        assertTrue(w.warnings().getFirst().contains("types.xsd"));
        Wsdl.Port port = w.services().getFirst().ports().getFirst();
        String env = SampleGenerator.envelope(w, port, port.operations().getFirst());
        XmlSupport.parse(env); // still a usable, well-formed envelope
        assertThrows(IllegalArgumentException.class, () -> WsdlParser.parse("<a/>", null, l -> ""));
        assertThrows(IllegalArgumentException.class,
                () -> WsdlParser.parse("<description xmlns=\"http://www.w3.org/ns/wsdl\"/>", null, l -> ""));
        assertTrue(WsdlImporter.looksLikeWsdl(WSDL));
    }

    @Test
    void relativeLocations() {
        assertEquals("https://x.test/a/b.xsd", WsdlParser.resolve("https://x.test/a/s.wsdl", "b.xsd"));
        assertEquals("https://x.test/c.xsd", WsdlParser.resolve("https://x.test/a/s.wsdl", "../c.xsd"));
        assertEquals("https://y.test/d.xsd", WsdlParser.resolve("https://x.test/a/s.wsdl", "https://y.test/d.xsd"));
    }
}
