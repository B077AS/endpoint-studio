package io.github.b077as.endpointstudio.soap;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.namespace.QName;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Every XML Schema found in a WSDL and the files it imports, indexed by qualified name: elements, types (complex and simple), groups,
 * attribute groups and attributes. Declarations stay DOM elements; prefixes in references are resolved against the element they appear
 * on. A schema pulled in by {@code xsd:include} without a target namespace takes the including schema's ("chameleon include").
 */
public final class SchemaSet {

    public static final String XSD = "http://www.w3.org/2001/XMLSchema";

    final Map<QName, Element> elements = new HashMap<>();
    final Map<QName, Element> types = new HashMap<>();
    final Map<QName, Element> groups = new HashMap<>();
    final Map<QName, Element> attributeGroups = new HashMap<>();
    final Map<QName, Element> attributes = new HashMap<>();
    /** Target namespace per schema element (chameleon includes get the includer's). */
    private final Map<Element, String> targetNamespaces = new IdentityHashMap<>();

    /** Adds a schema's global declarations. {@code tnsOverride} is set for a chameleon include. */
    void add(Element schema, String tnsOverride) {
        String tns = tnsOverride != null && !schema.hasAttribute("targetNamespace") ? tnsOverride : schema.getAttribute("targetNamespace");
        targetNamespaces.put(schema, tns);
        for (Node n = schema.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || !XSD.equals(e.getNamespaceURI()) || !e.hasAttribute("name")) {
                continue;
            }
            QName q = new QName(tns, e.getAttribute("name"));
            switch (e.getLocalName()) {
                case "element" -> elements.putIfAbsent(q, e);
                case "complexType", "simpleType" -> types.putIfAbsent(q, e);
                case "group" -> groups.putIfAbsent(q, e);
                case "attributeGroup" -> attributeGroups.putIfAbsent(q, e);
                case "attribute" -> attributes.putIfAbsent(q, e);
                default -> { }
            }
        }
    }

    /** The schema element a declaration belongs to. */
    static Element schemaOf(Element e) {
        Node n = e;
        while (n != null && !(n instanceof Element el && "schema".equals(el.getLocalName()) && XSD.equals(el.getNamespaceURI()))) {
            n = n.getParentNode();
        }
        return (Element) n;
    }

    String targetNamespace(Element declaration) {
        Element schema = schemaOf(declaration);
        if (schema == null) {
            return "";
        }
        String tns = targetNamespaces.get(schema);
        return tns != null ? tns : schema.getAttribute("targetNamespace");
    }

    boolean elementsQualified(Element declaration) {
        Element schema = schemaOf(declaration);
        return schema != null && "qualified".equals(schema.getAttribute("elementFormDefault"));
    }

    boolean attributesQualified(Element declaration) {
        Element schema = schemaOf(declaration);
        return schema != null && "qualified".equals(schema.getAttribute("attributeFormDefault"));
    }

    /**
     * Resolves a QName written in an attribute ({@code type="tns:Order"}) against the namespaces in scope at {@code context}. An unprefixed
     * name uses the default namespace, or the schema's target namespace when there is none (common in sloppy WSDLs).
     */
    QName resolve(Element context, String prefixed) {
        String value = prefixed.strip();
        int colon = value.indexOf(':');
        String prefix = colon < 0 ? null : value.substring(0, colon);
        String local = colon < 0 ? value : value.substring(colon + 1);
        String ns = context.lookupNamespaceURI(prefix);
        if (ns == null) {
            ns = prefix == null ? targetNamespace(context) : "";
        }
        return new QName(ns, local);
    }

    public int size() {
        return elements.size() + types.size();
    }
}
