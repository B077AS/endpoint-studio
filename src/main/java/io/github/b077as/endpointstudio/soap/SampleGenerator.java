package io.github.b077as.endpointstudio.soap;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds a sample request envelope for an operation from the schema: sequences, choices (the first branch), all, complex and simple
 * content with extension and restriction, attributes and attribute groups, group references, element references, substitution-free
 * abstract types, nillable, default and fixed values, enumerations and facets. Optional and repeating elements get a comment, as in
 * SoapUI. Recursive types stop after a few levels. Element qualification follows each schema's {@code elementFormDefault}.
 */
public final class SampleGenerator {

    private static final int MAX_DEPTH = 12;
    public static final String SOAP11_ENV = "http://schemas.xmlsoap.org/soap/envelope/";
    public static final String SOAP12_ENV = "http://www.w3.org/2003/05/soap-envelope";
    private static final String XSI = "http://www.w3.org/2001/XMLSchema-instance";

    private final SchemaSet schemas;
    private final Map<String, String> prefixes = new LinkedHashMap<>();
    private final StringBuilder out = new StringBuilder();
    private final Set<String> stack = new HashSet<>();

    private SampleGenerator(SchemaSet schemas) {
        this.schemas = schemas;
    }

    /** The whole envelope for an operation. */
    public static String envelope(Wsdl wsdl, Wsdl.Port port, Wsdl.Operation op) {
        SampleGenerator g = new SampleGenerator(wsdl.schemas());
        String envNs = port.soap12() ? SOAP12_ENV : SOAP11_ENV;
        String env = port.soap12() ? "soap" : "soapenv";
        g.prefixes.put(envNs, env);
        StringBuilder body = new StringBuilder();
        // header parts first, then the body
        StringBuilder header = new StringBuilder();
        for (QName h : op.headerElements()) {
            g.out.setLength(0);
            g.element(h, 2);
            header.append(g.out);
        }
        g.out.setLength(0);
        if ("rpc".equals(op.style())) {
            String ns = g.prefix(op.rpcNamespace());
            g.out.append("    <").append(ns).append(':').append(op.name()).append(op.encoded()
                    ? " " + env + ":encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"" : "").append(">\n");
            for (Wsdl.Part part : op.inputParts()) {
                if (part.element() != null) {
                    g.element(part.element(), 3);
                } else {
                    g.local(part.name(), part.type(), null, 3, false, null);
                }
            }
            g.out.append("    </").append(ns).append(':').append(op.name()).append(">\n");
        } else {
            for (Wsdl.Part part : op.inputParts()) {
                if (part.element() != null) {
                    g.element(part.element(), 2);
                } else if (part.type() != null) {
                    g.local(part.name(), part.type(), null, 2, false, null);
                }
            }
        }
        body.append(g.out);
        StringBuilder sb = new StringBuilder();
        sb.append('<').append(env).append(":Envelope");
        g.prefixes.forEach((ns, p) -> sb.append(" xmlns:").append(p).append("=\"").append(escape(ns)).append('"'));
        sb.append(">\n");
        if (header.isEmpty()) {
            sb.append("  <").append(env).append(":Header/>\n");
        } else {
            sb.append("  <").append(env).append(":Header>\n").append(header).append("  </").append(env).append(":Header>\n");
        }
        sb.append("  <").append(env).append(":Body>\n").append(body).append("  </").append(env).append(":Body>\n");
        sb.append("</").append(env).append(":Envelope>");
        return sb.toString();
    }

    private String prefix(String ns) {
        if (ns == null || ns.isEmpty()) {
            return null;
        }
        return prefixes.computeIfAbsent(ns, k -> {
            String p = k.equals(XSI) ? "xsi" : "ns" + prefixes.size();
            return p;
        });
    }

    private static String pad(int depth) {
        return "  ".repeat(depth);
    }

    /** A global element by name. */
    private void element(QName name, int depth) {
        Element decl = schemas.elements.get(name);
        if (decl == null) {
            String p = prefix(name.getNamespaceURI());
            out.append(pad(depth)).append('<').append(qualified(p, name.getLocalPart())).append(">?</")
                    .append(qualified(p, name.getLocalPart())).append(">\n");
            out.append(pad(depth)).append("<!-- the schema for ").append(name.getLocalPart()).append(" was not found -->\n");
            return;
        }
        writeElement(decl, name.getNamespaceURI(), depth, true);
    }

    private static String qualified(String prefix, String local) {
        return prefix == null ? local : prefix + ":" + local;
    }

    /** An element declaration (global or local), with its occurrence comment. */
    private void writeElement(Element decl, String ns, int depth, boolean global) {
        if (decl.hasAttribute("ref")) {
            QName ref = schemas.resolve(decl, decl.getAttribute("ref"));
            Element target = schemas.elements.get(ref);
            occurrence(decl, depth);
            if (target != null) {
                writeElement(target, ref.getNamespaceURI(), depth, true);
            } else {
                element(ref, depth);
            }
            return;
        }
        if (!global) {
            occurrence(decl, depth);
        }
        String name = decl.getAttribute("name");
        boolean qualified = global || "qualified".equals(decl.getAttribute("form"))
                || (!decl.hasAttribute("form") && schemas.elementsQualified(decl));
        String p = qualified ? prefix(global ? ns : schemas.targetNamespace(decl)) : null;
        String tag = qualified(p, name);
        if (decl.hasAttribute("type")) {
            QName type = schemas.resolve(decl, decl.getAttribute("type"));
            writeTyped(tag, type, decl, depth);
            return;
        }
        Element complex = child(decl, "complexType");
        Element simple = child(decl, "simpleType");
        if (complex != null) {
            writeComplex(tag, complex, decl, depth);
        } else if (simple != null) {
            out.append(pad(depth)).append('<').append(tag).append('>').append(escape(sample(simple, decl))).append("</").append(tag).append(">\n");
        } else {
            out.append(pad(depth)).append('<').append(tag).append('>').append(escape(fixedOrDefault(decl, "?"))).append("</").append(tag).append(">\n");
        }
    }

    /** A part of an rpc message or document part with type=: an unqualified element of that type. */
    private void local(String name, QName type, Element context, int depth, boolean qualified, String ns) {
        String tag = qualified ? qualified(prefix(ns), name) : name;
        writeTyped(tag, type, context, depth);
    }

    private void writeTyped(String tag, QName type, Element decl, int depth) {
        if (SchemaSet.XSD.equals(type.getNamespaceURI())) {
            out.append(pad(depth)).append('<').append(tag).append('>').append(escape(decl == null ? builtIn(type.getLocalPart())
                    : fixedOrDefault(decl, builtIn(type.getLocalPart())))).append("</").append(tag).append(">\n");
            return;
        }
        Element t = schemas.types.get(type);
        if (t == null) {
            out.append(pad(depth)).append('<').append(tag).append(">?</").append(tag).append(">\n");
            return;
        }
        if (t.getLocalName().equals("simpleType")) {
            out.append(pad(depth)).append('<').append(tag).append('>').append(escape(decl == null ? sample(t, null) : fixedOrDefault(decl, sample(t, decl))))
                    .append("</").append(tag).append(">\n");
            return;
        }
        String key = type.toString();
        if (stack.contains(key) && depth > 4 || depth > MAX_DEPTH) {
            out.append(pad(depth)).append("<!-- ").append(tag).append(" repeats itself (").append(type.getLocalPart()).append("); stopped here -->\n");
            return;
        }
        stack.add(key);
        writeComplex(tag, t, decl, depth);
        stack.remove(key);
    }

    private void writeComplex(String tag, Element complex, Element decl, int depth) {
        StringBuilder attrs = new StringBuilder();
        List<Element> content = new ArrayList<>();
        String text = null;
        collect(complex, attrs, content, depth);
        Element simpleContent = child(complex, "simpleContent");
        if (simpleContent != null) {
            Element ext = firstElement(simpleContent);
            if (ext != null && ext.hasAttribute("base")) {
                QName base = schemas.resolve(ext, ext.getAttribute("base"));
                text = SchemaSet.XSD.equals(base.getNamespaceURI()) ? builtIn(base.getLocalPart())
                        : schemas.types.get(base) != null ? sample(schemas.types.get(base), null) : "?";
            }
        }
        if (decl != null && "true".equals(decl.getAttribute("nillable")) && content.isEmpty() && text == null) {
            prefix(XSI);
        }
        if (content.isEmpty()) {
            out.append(pad(depth)).append('<').append(tag).append(attrs).append(text == null ? "/>\n"
                    : ">" + escape(text) + "</" + tag + ">\n");
            return;
        }
        out.append(pad(depth)).append('<').append(tag).append(attrs).append(">\n");
        for (Element c : content) {
            particle(c, depth + 1);
        }
        out.append(pad(depth)).append("</").append(tag).append(">\n");
    }

    /** Gathers attributes and the content particles of a complex type, following extension bases first. */
    private void collect(Element complex, StringBuilder attrs, List<Element> content, int depth) {
        for (Node n = complex.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || !SchemaSet.XSD.equals(e.getNamespaceURI())) {
                continue;
            }
            switch (e.getLocalName()) {
                case "sequence", "choice", "all", "group" -> content.add(e);
                case "attribute" -> attribute(e, attrs);
                case "attributeGroup" -> {
                    Element g = e.hasAttribute("ref") ? schemas.attributeGroups.get(schemas.resolve(e, e.getAttribute("ref"))) : e;
                    if (g != null && g != e) {
                        collect(g, attrs, new ArrayList<>(), depth);
                    }
                }
                case "complexContent", "simpleContent" -> {
                    Element derivation = firstElement(e);
                    if (derivation == null) {
                        continue;
                    }
                    if (derivation.getLocalName().equals("extension") && derivation.hasAttribute("base")) {
                        Element base = schemas.types.get(schemas.resolve(derivation, derivation.getAttribute("base")));
                        if (base != null && base.getLocalName().equals("complexType") && depth < MAX_DEPTH) {
                            collect(base, attrs, content, depth + 1);
                        }
                    }
                    collect(derivation, attrs, content, depth);
                }
                default -> { }
            }
        }
    }

    private void attribute(Element a, StringBuilder attrs) {
        Element decl = a.hasAttribute("ref") ? schemas.attributes.get(schemas.resolve(a, a.getAttribute("ref"))) : a;
        if (decl == null || "prohibited".equals(a.getAttribute("use"))) {
            return;
        }
        String name = decl.getAttribute("name");
        boolean qualified = a.hasAttribute("ref") || "qualified".equals(decl.getAttribute("form")) || schemas.attributesQualified(decl);
        String p = qualified ? prefix(schemas.targetNamespace(decl)) : null;
        String value;
        if (decl.hasAttribute("type")) {
            QName t = schemas.resolve(decl, decl.getAttribute("type"));
            value = SchemaSet.XSD.equals(t.getNamespaceURI()) ? builtIn(t.getLocalPart())
                    : schemas.types.get(t) != null ? sample(schemas.types.get(t), null) : "?";
        } else {
            Element st = child(decl, "simpleType");
            value = st != null ? sample(st, null) : "?";
        }
        attrs.append(' ').append(qualified(p, name)).append("=\"").append(escape(fixedOrDefault(a, fixedOrDefault(decl, value)))).append('"');
    }

    private void particle(Element e, int depth) {
        switch (e.getLocalName()) {
            case "element" -> writeElement(e, null, depth, false);
            case "sequence", "all" -> {
                occurrence(e, depth);
                for (Element c : elementChildren(e)) {
                    particle(c, depth);
                }
            }
            case "choice" -> {
                List<Element> options = elementChildren(e).stream()
                        .filter(c -> !c.getLocalName().equals("annotation")).toList();
                if (!options.isEmpty()) {
                    out.append(pad(depth)).append("<!-- You have a choice of the next ").append(options.size()).append(" items at this level -->\n");
                    for (Element c : options) {
                        particle(c, depth);
                    }
                }
            }
            case "group" -> {
                Element g = e.hasAttribute("ref") ? schemas.groups.get(schemas.resolve(e, e.getAttribute("ref"))) : e;
                if (g != null && g != e) {
                    for (Element c : elementChildren(g)) {
                        particle(c, depth);
                    }
                }
            }
            case "any" -> out.append(pad(depth)).append("<!-- You may enter ANY elements at this point -->\n");
            default -> { }
        }
    }

    private void occurrence(Element e, int depth) {
        String min = e.getAttribute("minOccurs");
        String max = e.getAttribute("maxOccurs");
        boolean optional = "0".equals(min);
        boolean many = "unbounded".equals(max) || (!max.isEmpty() && !max.equals("1") && !max.equals("0"));
        if (optional && many) {
            out.append(pad(depth)).append("<!-- Zero or more repetitions: -->\n");
        } else if (many) {
            out.append(pad(depth)).append("<!-- 1 or more repetitions: -->\n");
        } else if (optional) {
            out.append(pad(depth)).append("<!-- Optional: -->\n");
        }
    }

    /** A value for a simple type: an enumeration's first value, else by base type and facets. */
    private String sample(Element simple, Element decl) {
        Element restriction = child(simple, "restriction");
        if (restriction != null) {
            for (Element f : elementChildren(restriction)) {
                if (f.getLocalName().equals("enumeration")) {
                    return f.getAttribute("value");
                }
            }
            if (restriction.hasAttribute("base")) {
                QName base = schemas.resolve(restriction, restriction.getAttribute("base"));
                if (SchemaSet.XSD.equals(base.getNamespaceURI())) {
                    String v = builtIn(base.getLocalPart());
                    Element maxLength = child(restriction, "maxLength");
                    if (maxLength != null && v.equals("?")) {
                        return "?";
                    }
                    return v;
                }
                Element t = schemas.types.get(base);
                if (t != null && t != simple && t.getLocalName().equals("simpleType")) {
                    return sample(t, decl);
                }
            }
        }
        Element list = child(simple, "list");
        if (list != null) {
            return "? ?";
        }
        return "?";
    }

    private static String fixedOrDefault(Element decl, String fallback) {
        if (decl == null) {
            return fallback;
        }
        if (decl.hasAttribute("fixed")) {
            return decl.getAttribute("fixed");
        }
        if (decl.hasAttribute("default")) {
            return decl.getAttribute("default");
        }
        return fallback;
    }

    static String builtIn(String type) {
        return switch (type) {
            case "boolean" -> "false";
            case "int", "integer", "long", "short", "byte", "nonNegativeInteger", "positiveInteger", "unsignedInt", "unsignedLong",
                 "unsignedShort", "unsignedByte", "negativeInteger", "nonPositiveInteger" -> type.equals("positiveInteger") ? "1"
                    : type.equals("negativeInteger") ? "-1" : "0";
            case "decimal", "double", "float" -> "0.00";
            case "date" -> "2026-01-01";
            case "dateTime" -> "2026-01-01T00:00:00Z";
            case "time" -> "00:00:00";
            case "duration" -> "P1D";
            case "gYear" -> "2026";
            case "base64Binary" -> "cid:0";
            case "hexBinary" -> "00";
            case "anyURI" -> "https://example.com";
            default -> "?";
        };
    }

    private static Element child(Element parent, String local) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && SchemaSet.XSD.equals(e.getNamespaceURI()) && local.equals(e.getLocalName())) {
                return e;
            }
        }
        return null;
    }

    private static Element firstElement(Element parent) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && SchemaSet.XSD.equals(e.getNamespaceURI()) && !e.getLocalName().equals("annotation")) {
                return e;
            }
        }
        return null;
    }

    private static List<Element> elementChildren(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && SchemaSet.XSD.equals(e.getNamespaceURI()) && !e.getLocalName().equals("annotation")) {
                out.add(e);
            }
        }
        return out;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
