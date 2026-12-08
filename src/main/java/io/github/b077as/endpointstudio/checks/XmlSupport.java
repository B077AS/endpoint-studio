package io.github.b077as.endpointstudio.checks;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * XML parsing that is safe for untrusted responses (no DTDs, no external entities, no XInclude) and XPath 1.0 with the document's own
 * namespace prefixes registered automatically, so {@code //soap:Body/ledger:EntryId} works without declaring anything. Elements in a
 * default namespace (no prefix) can be addressed with the prefix {@code d} (or {@code d1}, {@code d2}… when several defaults exist), or
 * with {@code local-name()}.
 */
public final class XmlSupport {

    private XmlSupport() {}

    /** Not well-formed XML, or an XPath that cannot be compiled; the message is for the user. */
    public static final class XmlException extends IllegalArgumentException {
        public XmlException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static Document parse(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            String text = xml.startsWith("﻿") ? xml.substring(1) : xml;
            return b.parse(new InputSource(new StringReader(text)));
        } catch (SAXException e) {
            throw new XmlException("The body is not well-formed XML: " + e.getMessage(), e);
        } catch (ParserConfigurationException | IOException e) {
            throw new XmlException("XML could not be read: " + e.getMessage(), e);
        }
    }

    /** Every prefix declared anywhere in the document (first declaration wins) plus d, d1… for default namespaces. */
    public static Map<String, String> namespaces(Document doc) {
        Map<String, String> map = new LinkedHashMap<>();
        List<String> defaults = new ArrayList<>();
        collect(doc.getDocumentElement(), map, defaults);
        for (int i = 0; i < defaults.size(); i++) {
            String prefix = i == 0 ? "d" : "d" + i;
            map.putIfAbsent(prefix, defaults.get(i));
        }
        return map;
    }

    private static void collect(Node node, Map<String, String> map, List<String> defaults) {
        if (node instanceof Element e) {
            NamedNodeMap attrs = e.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Attr a = (Attr) attrs.item(i);
                String name = a.getName();
                if (name.startsWith("xmlns:")) {
                    map.putIfAbsent(name.substring(6), a.getValue());
                } else if (name.equals("xmlns") && !a.getValue().isEmpty() && !defaults.contains(a.getValue())) {
                    defaults.add(a.getValue());
                }
            }
            NodeList children = e.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                collect(children.item(i), map, defaults);
            }
        }
    }

    /**
     * Evaluates an XPath. A node set gives each node's text (attribute value, element text content); a number, string or boolean
     * expression gives one value.
     */
    public static List<String> evaluate(Document doc, String expression, Map<String, String> extraNamespaces) {
        Map<String, String> ns = namespaces(doc);
        if (extraNamespaces != null) {
            ns.putAll(extraNamespaces);
        }
        XPath xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(new MapContext(ns));
        XPathExpression compiled;
        try {
            compiled = xpath.compile(expression);
        } catch (XPathExpressionException e) {
            throw new XmlException("Invalid XPath \"" + expression + "\": " + rootMessage(e), e);
        }
        try {
            NodeList nodes = (NodeList) compiled.evaluate(doc, XPathConstants.NODESET);
            List<String> values = new ArrayList<>(nodes.getLength());
            for (int i = 0; i < nodes.getLength(); i++) {
                values.add(nodes.item(i).getTextContent());
            }
            return values;
        } catch (XPathExpressionException notANodeSet) {
            try {
                Object v = compiled.evaluate(doc, XPathConstants.STRING);
                return List.of(String.valueOf(v));
            } catch (XPathExpressionException e) {
                throw new XmlException("The XPath \"" + expression + "\" could not be evaluated: " + rootMessage(e), e);
            }
        }
    }

    /** The number of nodes an XPath selects (0 for a scalar expression that is empty or false). */
    public static int count(Document doc, String expression, Map<String, String> extraNamespaces) {
        return evaluate(doc, expression, extraNamespaces).size();
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }

    private record MapContext(Map<String, String> ns) implements NamespaceContext {
        @Override
        public String getNamespaceURI(String prefix) {
            return switch (prefix) {
                case XMLConstants.XML_NS_PREFIX -> XMLConstants.XML_NS_URI;
                case XMLConstants.XMLNS_ATTRIBUTE -> XMLConstants.XMLNS_ATTRIBUTE_NS_URI;
                default -> ns.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
            };
        }

        @Override
        public String getPrefix(String uri) {
            return ns.entrySet().stream().filter(e -> e.getValue().equals(uri)).map(Map.Entry::getKey).findFirst().orElse(null);
        }

        @Override
        public Iterator<String> getPrefixes(String uri) {
            return ns.entrySet().stream().filter(e -> e.getValue().equals(uri)).map(Map.Entry::getKey).iterator();
        }
    }

}
