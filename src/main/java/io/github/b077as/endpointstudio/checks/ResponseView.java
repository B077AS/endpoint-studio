package io.github.b077as.endpointstudio.checks;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.http.wire.Header;
import org.w3c.dom.Document;

import java.util.List;
import java.util.Map;

/**
 * The parts of a response that checks and captures look at. JSON and XML are parsed lazily, once, and a parse failure is remembered
 * so each check can say "the body is not JSON" instead of failing obscurely.
 */
public final class ResponseView {

    private final int status;
    private final long timeMs;
    private final long size;
    private final List<Header> headers;
    private final Map<String, String> cookies;
    private final String body;
    private JsonElement json;
    private String jsonError;
    private boolean jsonParsed;
    private Document xml;
    private String xmlError;
    private boolean xmlParsed;

    /**
     * @param cookies the cookies the response set, name → value
     * @param body    the decoded body text, or null for a binary body
     */
    public ResponseView(int status, long timeMs, long size, List<Header> headers, Map<String, String> cookies, String body) {
        this.status = status;
        this.timeMs = timeMs;
        this.size = size;
        this.headers = List.copyOf(headers);
        this.cookies = Map.copyOf(cookies);
        this.body = body;
    }

    public int status() {
        return status;
    }

    public long timeMs() {
        return timeMs;
    }

    public long size() {
        return size;
    }

    public List<Header> headers() {
        return headers;
    }

    public Map<String, String> cookies() {
        return cookies;
    }

    public String body() {
        return body;
    }

    /** The parsed JSON body, or null; {@link #jsonError()} says why. */
    public JsonElement json() {
        if (!jsonParsed) {
            jsonParsed = true;
            if (body == null) {
                jsonError = "The body is binary, not JSON";
            } else if (body.isBlank()) {
                jsonError = "The body is empty";
            } else {
                try {
                    json = JsonParser.parseString(body);
                } catch (RuntimeException e) {
                    jsonError = "The body is not valid JSON";
                }
            }
        }
        return json;
    }

    public String jsonError() {
        json();
        return jsonError;
    }

    public Document xml() {
        if (!xmlParsed) {
            xmlParsed = true;
            if (body == null) {
                xmlError = "The body is binary, not XML";
            } else if (body.isBlank()) {
                xmlError = "The body is empty";
            } else {
                try {
                    xml = XmlSupport.parse(body.strip());
                } catch (XmlSupport.XmlException e) {
                    xmlError = e.getMessage();
                }
            }
        }
        return xml;
    }

    public String xmlError() {
        xml();
        return xmlError;
    }
}
