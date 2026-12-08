package io.github.b077as.endpointstudio.soap;

import io.github.b077as.endpointstudio.checks.XmlSupport;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.namespace.QName;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads a WSDL 1.1 with everything it pulls in: {@code wsdl:import}, and {@code xsd:import}/{@code xsd:include} with relative or
 * absolute {@code schemaLocation}s, chained and circular ones included (each document is read once). Files are fetched through a
 * {@link Fetcher}, so the app can use its own network settings and tests can serve files from memory.
 */
public final class WsdlParser {

    public static final String WSDL = "http://schemas.xmlsoap.org/wsdl/";
    public static final String SOAP11_BINDING = "http://schemas.xmlsoap.org/wsdl/soap/";
    public static final String SOAP12_BINDING = "http://schemas.xmlsoap.org/wsdl/soap12/";

    /** Downloads or reads a document; throws with a message for the user when it cannot. */
    @FunctionalInterface
    public interface Fetcher {
        String fetch(String location) throws Exception;
    }

    private final Fetcher fetcher;
    private final SchemaSet schemas = new SchemaSet();
    private final Set<String> loaded = new HashSet<>();
    private final List<String> warnings = new ArrayList<>();
    private final Map<QName, Element> messages = new HashMap<>();
    private final Map<QName, Element> portTypes = new HashMap<>();
    private final Map<QName, Element> bindings = new HashMap<>();
    private final List<Element> services = new ArrayList<>();
    private String rootTns = "";
    private String rootName = "";

    private WsdlParser(Fetcher fetcher) {
        this.fetcher = fetcher;
    }

    /** @param location where {@code text} came from (URL or file path), to resolve relative imports; may be null */
    public static Wsdl parse(String text, String location, Fetcher fetcher) {
        WsdlParser p = new WsdlParser(fetcher);
        Document doc = XmlSupport.parse(text.strip());
        Element root = doc.getDocumentElement();
        if (!"definitions".equals(root.getLocalName())) {
            throw new IllegalArgumentException(root.getLocalName().equals("description")
                    ? "This is a WSDL 2.0 document; only WSDL 1.1 is supported (almost every SOAP service publishes 1.1)"
                    : "This XML is not a WSDL (its root element is " + root.getLocalName() + ")");
        }
        p.rootTns = root.getAttribute("targetNamespace");
        p.rootName = root.getAttribute("name");
        if (location != null) {
            p.loaded.add(location);
        }
        p.readDefinitions(root, location);
        return p.build();
    }

    private void readDefinitions(Element defs, String location) {
        String tns = defs.getAttribute("targetNamespace");
        for (Node n = defs.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e)) {
                continue;
            }
            if (WSDL.equals(e.getNamespaceURI())) {
                switch (e.getLocalName()) {
                    case "import" -> {
                        String loc = e.getAttribute("location");
                        if (!loc.isBlank()) {
                            Document imported = load(loc, location);
                            if (imported != null) {
                                Element r = imported.getDocumentElement();
                                if ("definitions".equals(r.getLocalName())) {
                                    readDefinitions(r, resolve(location, loc));
                                } else if ("schema".equals(r.getLocalName())) {
                                    readSchema(r, resolve(location, loc), null);
                                }
                            }
                        }
                    }
                    case "types" -> {
                        for (Node s = e.getFirstChild(); s != null; s = s.getNextSibling()) {
                            if (s instanceof Element schema && "schema".equals(schema.getLocalName()) && SchemaSet.XSD.equals(schema.getNamespaceURI())) {
                                readSchema(schema, location, null);
                            }
                        }
                    }
                    case "message" -> messages.put(new QName(tns, e.getAttribute("name")), e);
                    case "portType" -> portTypes.put(new QName(tns, e.getAttribute("name")), e);
                    case "binding" -> bindings.put(new QName(tns, e.getAttribute("name")), e);
                    case "service" -> services.add(e);
                    default -> { }
                }
            }
        }
    }

    private void readSchema(Element schema, String location, String tnsOverride) {
        schemas.add(schema, tnsOverride);
        String tns = tnsOverride != null && !schema.hasAttribute("targetNamespace") ? tnsOverride : schema.getAttribute("targetNamespace");
        for (Node n = schema.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || !SchemaSet.XSD.equals(e.getNamespaceURI())) {
                continue;
            }
            boolean include = e.getLocalName().equals("include") || e.getLocalName().equals("redefine");
            if ((include || e.getLocalName().equals("import")) && e.hasAttribute("schemaLocation")) {
                String loc = e.getAttribute("schemaLocation");
                Document doc = load(loc, location);
                if (doc != null && "schema".equals(doc.getDocumentElement().getLocalName())) {
                    readSchema(doc.getDocumentElement(), resolve(location, loc), include ? tns : null);
                }
            }
        }
    }

    /** Loads a referenced document once; a failure becomes a warning rather than stopping the import. */
    private Document load(String location, String base) {
        String full = resolve(base, location);
        if (!loaded.add(full)) {
            return null;
        }
        try {
            return XmlSupport.parse(fetcher.fetch(full).strip());
        } catch (Exception e) {
            warnings.add("Could not load " + full + ": " + e.getMessage());
            return null;
        }
    }

    static String resolve(String base, String location) {
        if (base == null || location.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            return location;
        }
        if (base.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) {
            return URI.create(base).resolve(location.replace(" ", "%20")).toString();
        }
        java.nio.file.Path parent = java.nio.file.Path.of(base).getParent();
        return parent == null ? location : parent.resolve(location).normalize().toString();
    }

    // ------------------------------------------------------------------------------------------------------------ model

    private Wsdl build() {
        List<Wsdl.Service> out = new ArrayList<>();
        for (Element service : services) {
            List<Wsdl.Port> ports = new ArrayList<>();
            for (Element port : children(service, WSDL, "port")) {
                Element address = first(port, SOAP11_BINDING, "address");
                boolean soap12 = false;
                if (address == null) {
                    address = first(port, SOAP12_BINDING, "address");
                    soap12 = address != null;
                }
                if (address == null) {
                    continue; // an HTTP GET/POST or MIME binding: not SOAP
                }
                Element binding = bindings.get(schemasResolve(port, port.getAttribute("binding")));
                if (binding == null) {
                    warnings.add("The binding of port " + port.getAttribute("name") + " was not found");
                    continue;
                }
                ports.add(port(port.getAttribute("name"), address.getAttribute("location"), binding, soap12));
            }
            if (!ports.isEmpty()) {
                out.add(new Wsdl.Service(service.getAttribute("name"), ports));
            }
        }
        if (out.isEmpty() && !bindings.isEmpty()) {
            // a WSDL with bindings but no service element (an "abstract" WSDL): still useful, the URL is typed later
            List<Wsdl.Port> ports = new ArrayList<>();
            for (Element binding : bindings.values()) {
                boolean soap12 = first(binding, SOAP12_BINDING, "binding") != null;
                if (soap12 || first(binding, SOAP11_BINDING, "binding") != null) {
                    ports.add(port(binding.getAttribute("name"), "", binding, soap12));
                }
            }
            if (!ports.isEmpty()) {
                out.add(new Wsdl.Service(rootName.isBlank() ? "Service" : rootName, ports));
                warnings.add("The WSDL has no service address; set the URL in each request");
            }
        }
        String name = !rootName.isBlank() ? rootName : out.isEmpty() ? "SOAP service" : out.getFirst().name();
        return new Wsdl(name, rootTns, out, schemas, List.copyOf(warnings));
    }

    private Wsdl.Port port(String name, String address, Element binding, boolean soap12) {
        String bns = soap12 ? SOAP12_BINDING : SOAP11_BINDING;
        Element soapBinding = first(binding, bns, "binding");
        String style = soapBinding == null || soapBinding.getAttribute("style").isBlank() ? "document" : soapBinding.getAttribute("style");
        Element portType = portTypes.get(schemasResolve(binding, binding.getAttribute("type")));
        List<Wsdl.Operation> operations = new ArrayList<>();
        for (Element bop : children(binding, WSDL, "operation")) {
            String opName = bop.getAttribute("name");
            Element soapOp = first(bop, bns, "operation");
            String action = soapOp == null ? "" : soapOp.getAttribute("soapAction");
            String opStyle = soapOp != null && !soapOp.getAttribute("style").isBlank() ? soapOp.getAttribute("style") : style;
            Element bInput = first(bop, WSDL, "input");
            Element body = bInput == null ? null : first(bInput, bns, "body");
            boolean encoded = body != null && "encoded".equals(body.getAttribute("use"));
            String rpcNs = body != null && !body.getAttribute("namespace").isBlank() ? body.getAttribute("namespace") : rootTns;
            List<QName> headerElements = new ArrayList<>();
            if (bInput != null) {
                for (Element h : children(bInput, bns, "header")) {
                    Element msg = messages.get(schemasResolve(h, h.getAttribute("message")));
                    if (msg != null) {
                        for (Element part : children(msg, WSDL, "part")) {
                            if (part.getAttribute("name").equals(h.getAttribute("part")) && part.hasAttribute("element")) {
                                headerElements.add(schemasResolve(part, part.getAttribute("element")));
                            }
                        }
                    }
                }
            }
            QName element = null;
            List<Wsdl.Part> parts = new ArrayList<>();
            String doc = "";
            Element ptOp = portType == null ? null : children(portType, WSDL, "operation").stream()
                    .filter(o -> o.getAttribute("name").equals(opName)).findFirst().orElse(null);
            if (ptOp != null) {
                Element d = first(ptOp, WSDL, "documentation");
                doc = d == null ? "" : d.getTextContent().strip();
                Element input = first(ptOp, WSDL, "input");
                Element msg = input == null ? null : messages.get(schemasResolve(input, input.getAttribute("message")));
                if (msg != null) {
                    Set<String> headerParts = new HashSet<>();
                    if (bInput != null) {
                        for (Element h : children(bInput, bns, "header")) {
                            headerParts.add(h.getAttribute("part"));
                        }
                    }
                    String onlyParts = body == null ? "" : body.getAttribute("parts");
                    for (Element part : children(msg, WSDL, "part")) {
                        String pn = part.getAttribute("name");
                        if (headerParts.contains(pn) || (!onlyParts.isBlank() && !List.of(onlyParts.split("\\s+")).contains(pn))) {
                            continue;
                        }
                        QName el = part.hasAttribute("element") ? schemasResolve(part, part.getAttribute("element")) : null;
                        QName type = part.hasAttribute("type") ? schemasResolve(part, part.getAttribute("type")) : null;
                        parts.add(new Wsdl.Part(pn, el, type));
                        if (el != null && element == null) {
                            element = el;
                        }
                    }
                }
            } else {
                warnings.add("The operation " + opName + " is missing from the port type");
            }
            operations.add(new Wsdl.Operation(opName, action, opStyle, "document".equals(opStyle) ? element : null, List.copyOf(parts), rpcNs,
                    encoded, List.copyOf(headerElements), doc));
        }
        return new Wsdl.Port(name, address, binding.getAttribute("name"), soap12, style, List.copyOf(operations));
    }

    private QName schemasResolve(Element context, String value) {
        return schemas.resolve(context, value);
    }

    static List<Element> children(Element parent, String ns, String local) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && local.equals(e.getLocalName())) {
                out.add(e);
            }
        }
        return out;
    }

    static Element first(Element parent, String ns, String local) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && local.equals(e.getLocalName())) {
                return e;
            }
        }
        return null;
    }

    /** All operations by service and port, for listing. */
    public static Map<String, List<String>> summary(Wsdl wsdl) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Wsdl.Service s : wsdl.services()) {
            for (Wsdl.Port p : s.ports()) {
                out.put(s.name() + "/" + p.name(), p.operations().stream().map(Wsdl.Operation::name).toList());
            }
        }
        return out;
    }
}
