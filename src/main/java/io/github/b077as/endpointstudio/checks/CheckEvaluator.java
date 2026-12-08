package io.github.b077as.endpointstudio.checks;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Capture;
import io.github.b077as.endpointstudio.model.Check;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Runs the checks of the check builder and the captures of "Save values" against a response. Both work without scripts and give a
 * plain result per row: passed or not, the actual value, and a sentence when something is off.
 */
public final class CheckEvaluator {

    private CheckEvaluator() {}

    /** @param actual what was found (cut at 500 characters), null when nothing was found */
    public record CheckResult(String id, boolean passed, String actual, String message) {}

    /** @param value the captured value, null when nothing was found */
    public record CaptureResult(String id, String variable, String scope, String value, String message) {}

    /** What a source produced: the values found (empty = nothing found), and why nothing was found when that is an error. */
    private record Found(List<String> values, List<JsonElement> json, String problem) {
        static Found of(String value) {
            return new Found(List.of(value), null, null);
        }

        static Found none() {
            return new Found(List.of(), null, null);
        }

        static Found problem(String why) {
            return new Found(List.of(), null, why);
        }

        boolean present() {
            return !values.isEmpty();
        }

        String first() {
            return values.getFirst();
        }
    }

    // ------------------------------------------------------------------------------------------------------------ checks

    /** @param resolve resolves variables in expected values */
    public static List<CheckResult> evaluate(List<Check> checks, ResponseView r, UnaryOperator<String> resolve) {
        List<CheckResult> results = new ArrayList<>();
        for (Check check : checks) {
            if (!check.isEnabled()) {
                continue;
            }
            try {
                results.add(evaluate(check, r, resolve == null ? UnaryOperator.identity() : resolve));
            } catch (RuntimeException e) {
                results.add(new CheckResult(check.id(), false, null, e.getMessage()));
            }
        }
        return results;
    }

    private static CheckResult evaluate(Check check, ResponseView r, UnaryOperator<String> resolve) {
        String source = check.source() == null ? "" : check.source();
        String op = check.op() == null || check.op().isBlank() ? "equals" : check.op();
        String expected = resolve.apply(check.expected() == null ? "" : check.expected());
        String path = resolve.apply(check.path() == null ? "" : check.path().strip());

        if (source.equals("jsonSchema")) {
            JsonElement json = r.json();
            if (json == null) {
                return new CheckResult(check.id(), false, null, r.jsonError());
            }
            JsonElement schema;
            try {
                schema = JsonParser.parseString(expected);
            } catch (RuntimeException e) {
                return new CheckResult(check.id(), false, null, "The schema is not valid JSON");
            }
            JsonElement target = json;
            if (!path.isEmpty() && !path.equals("$")) {
                List<JsonElement> m = JsonPath.compile(path).evaluate(json);
                if (m.isEmpty()) {
                    return new CheckResult(check.id(), false, null, "Nothing at " + path);
                }
                target = m.getFirst();
            }
            List<String> errors = JsonSchema.validate(schema, target);
            return errors.isEmpty()
                    ? new CheckResult(check.id(), true, "valid", null)
                    : new CheckResult(check.id(), false, errors.size() + " problem" + (errors.size() == 1 ? "" : "s"),
                            String.join("\n", errors.subList(0, Math.min(5, errors.size()))));
        }

        Found found = find(source, path, r);
        if (found.problem() != null && !op.equals("notExists") && !op.equals("exists")) {
            return new CheckResult(check.id(), false, null, found.problem());
        }
        String actual = found.present() ? found.first() : null;
        String shown = actual == null ? null : (actual.length() > 500 ? actual.substring(0, 500) + "…" : actual);

        return switch (op) {
            case "exists" -> result(check, found.present(), shown, found.present() ? null : describe(source, path) + " was not found");
            case "notExists" -> result(check, !found.present(), shown, found.present() ? describe(source, path) + " is present" : null);
            default -> {
                if (!found.present()) {
                    yield new CheckResult(check.id(), false, null, describe(source, path) + " was not found");
                }
                yield compare(check, op, found, expected, shown);
            }
        };
    }

    private static CheckResult compare(Check check, String op, Found found, String expected, String shown) {
        String actual = found.first();
        JsonElement json = found.json() == null || found.json().isEmpty() ? null : found.json().getFirst();
        switch (op) {
            case "equals" -> {
                return result(check, sameValue(actual, json, expected), shown, null);
            }
            case "notEquals" -> {
                return result(check, !sameValue(actual, json, expected), shown, null);
            }
            case "contains" -> {
                if (json != null && json.isJsonArray()) {
                    boolean any = false;
                    for (JsonElement e : json.getAsJsonArray()) {
                        if (sameValue(JsonPath.text(e), e, expected)) {
                            any = true;
                            break;
                        }
                    }
                    return result(check, any, shown, null);
                }
                return result(check, found.values().stream().anyMatch(v -> v.contains(expected)), shown, null);
            }
            case "notContains" -> {
                if (json != null && json.isJsonArray()) {
                    for (JsonElement e : json.getAsJsonArray()) {
                        if (sameValue(JsonPath.text(e), e, expected)) {
                            return result(check, false, shown, null);
                        }
                    }
                    return result(check, true, shown, null);
                }
                return result(check, found.values().stream().noneMatch(v -> v.contains(expected)), shown, null);
            }
            case "matches" -> {
                try {
                    return result(check, Pattern.compile(expected).matcher(actual).find(), shown, null);
                } catch (PatternSyntaxException e) {
                    return new CheckResult(check.id(), false, shown, "The regular expression is invalid: " + e.getDescription());
                }
            }
            case "lt", "lte", "gt", "gte" -> {
                BigDecimal a = number(actual);
                BigDecimal b = number(expected);
                if (a == null) {
                    return new CheckResult(check.id(), false, shown, "\"" + brief(actual) + "\" is not a number");
                }
                if (b == null) {
                    return new CheckResult(check.id(), false, shown, "The expected value \"" + expected + "\" is not a number");
                }
                int c = a.compareTo(b);
                boolean ok = switch (op) {
                    case "lt" -> c < 0;
                    case "lte" -> c <= 0;
                    case "gt" -> c > 0;
                    default -> c >= 0;
                };
                return result(check, ok, shown, null);
            }
            case "between" -> {
                String[] bounds = expected.contains("..") ? expected.split("\\.\\.", 2) : expected.split(",", 2);
                BigDecimal a = number(actual);
                BigDecimal lo = bounds.length == 2 ? number(bounds[0]) : null;
                BigDecimal hi = bounds.length == 2 ? number(bounds[1]) : null;
                if (lo == null || hi == null) {
                    return new CheckResult(check.id(), false, shown, "Write the range as low..high, for example 200..299");
                }
                if (a == null) {
                    return new CheckResult(check.id(), false, shown, "\"" + brief(actual) + "\" is not a number");
                }
                return result(check, a.compareTo(lo) >= 0 && a.compareTo(hi) <= 0, shown, null);
            }
            case "empty", "notEmpty" -> {
                boolean empty = actual.isEmpty() || (json != null && ((json.isJsonArray() && json.getAsJsonArray().isEmpty())
                        || (json.isJsonObject() && json.getAsJsonObject().isEmpty()) || json.isJsonNull()));
                return result(check, op.equals("empty") == empty, shown, null);
            }
            case "typeIs" -> {
                String type = json != null ? JsonPath.typeOf(json) : "string";
                boolean ok = type.equals(expected.toLowerCase(Locale.ROOT).strip())
                        || (expected.equalsIgnoreCase("integer") && type.equals("number") && actual.matches("-?\\d+"));
                return new CheckResult(check.id(), ok, shown, ok ? null : "The value is a " + type);
            }
            case "lengthIs" -> {
                int length = json != null && json.isJsonArray() ? json.getAsJsonArray().size()
                        : json != null && json.isJsonObject() ? json.getAsJsonObject().size()
                        : actual.codePointCount(0, actual.length());
                BigDecimal want = number(expected);
                if (want == null) {
                    return new CheckResult(check.id(), false, shown, "The expected length \"" + expected + "\" is not a number");
                }
                return new CheckResult(check.id(), want.intValue() == length, String.valueOf(length), null);
            }
            case "in" -> {
                for (String option : expected.split(",")) {
                    if (sameValue(actual, json, option.strip())) {
                        return result(check, true, shown, null);
                    }
                }
                return result(check, false, shown, null);
            }
            default -> {
                return new CheckResult(check.id(), false, shown, "Unknown condition \"" + op + "\"");
            }
        }
    }

    private static CheckResult result(Check check, boolean passed, String actual, String message) {
        return new CheckResult(check.id(), passed, actual, message);
    }

    /** Equal as text, as numbers (12 = 12.0) or as JSON (key order ignored). */
    private static boolean sameValue(String actual, JsonElement json, String expected) {
        if (actual.equals(expected)) {
            return true;
        }
        BigDecimal a = number(actual);
        BigDecimal b = number(expected);
        if (a != null && b != null) {
            return a.compareTo(b) == 0;
        }
        if (json != null && (json.isJsonObject() || json.isJsonArray() || json.isJsonNull())) {
            try {
                return JsonSchema.same(json, JsonParser.parseString(expected));
            } catch (RuntimeException notJson) {
                return false;
            }
        }
        if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isBoolean()) {
            return actual.equalsIgnoreCase(expected.strip());
        }
        return false;
    }

    private static BigDecimal number(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        if (t.isEmpty() || !t.matches("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?")) {
            return null;
        }
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String describe(String source, String path) {
        return switch (source) {
            case "header" -> "The header " + path;
            case "cookie" -> "The cookie " + path;
            case "jsonBody" -> path.isEmpty() ? "The JSON body" : "JSON " + path;
            case "xmlBody" -> path.isEmpty() ? "The XML body" : "XPath " + path;
            case "soapFault" -> "A SOAP Fault";
            default -> "The " + source;
        };
    }

    private static String brief(String s) {
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    // ------------------------------------------------------------------------------------------------------------ sources

    private static Found find(String source, String path, ResponseView r) {
        switch (source) {
            case "status" -> {
                return Found.of(String.valueOf(r.status()));
            }
            case "time" -> {
                return Found.of(String.valueOf(r.timeMs()));
            }
            case "size" -> {
                return Found.of(String.valueOf(r.size()));
            }
            case "header" -> {
                List<String> values = Header.all(r.headers(), path);
                return values.isEmpty() ? Found.none() : new Found(values, null, null);
            }
            case "cookie" -> {
                String v = r.cookies().get(path);
                return v == null ? Found.none() : Found.of(v);
            }
            case "body" -> {
                return r.body() == null ? Found.problem("The body is binary") : Found.of(r.body());
            }
            case "jsonBody" -> {
                JsonElement json = r.json();
                if (json == null) {
                    return Found.problem(r.jsonError());
                }
                List<JsonElement> matches = JsonPath.compile(path).evaluate(json);
                if (matches.isEmpty()) {
                    return Found.none();
                }
                List<String> texts = matches.stream().map(JsonPath::text).toList();
                return new Found(texts, matches, null);
            }
            case "xmlBody" -> {
                Document doc = r.xml();
                if (doc == null) {
                    return Found.problem(r.xmlError());
                }
                List<String> values = XmlSupport.evaluate(doc, path.isEmpty() ? "/" : path, null);
                return values.isEmpty() ? Found.none() : new Found(values, null, null);
            }
            case "soapFault" -> {
                Document doc = r.xml();
                if (doc == null) {
                    return Found.none();
                }
                String fault = soapFault(doc);
                return fault == null ? Found.none() : Found.of(fault);
            }
            default -> throw new IllegalArgumentException("Unknown check source \"" + source + "\"");
        }
    }

    private static final String SOAP11 = "http://schemas.xmlsoap.org/soap/envelope/";
    private static final String SOAP12 = "http://www.w3.org/2003/05/soap-envelope";

    /** The fault's text (faultstring or Reason) when the body is a SOAP envelope whose Body holds a Fault, else null. */
    static String soapFault(Document doc) {
        Element env = doc.getDocumentElement();
        if (env == null || !"Envelope".equals(env.getLocalName())) {
            return null;
        }
        String ns = env.getNamespaceURI();
        if (!SOAP11.equals(ns) && !SOAP12.equals(ns)) {
            return null;
        }
        NodeList bodies = env.getElementsByTagNameNS(ns, "Body");
        if (bodies.getLength() == 0) {
            return null;
        }
        for (Node n = bodies.item(0).getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "Fault".equals(e.getLocalName()) && ns.equals(e.getNamespaceURI())) {
                NodeList reason = SOAP12.equals(ns) ? e.getElementsByTagNameNS(SOAP12, "Text") : e.getElementsByTagName("faultstring");
                return reason.getLength() > 0 ? reason.item(0).getTextContent().strip() : "Fault";
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------------------ captures

    public static List<CaptureResult> capture(List<Capture> captures, ResponseView r) {
        List<CaptureResult> results = new ArrayList<>();
        for (Capture c : captures) {
            if (!c.isEnabled() || c.variable() == null || c.variable().isBlank()) {
                continue;
            }
            String scope = c.scope() == null || c.scope().isBlank() ? "environment" : c.scope();
            try {
                String value;
                String path = c.path() == null ? "" : c.path().strip();
                if ("body".equals(c.source())) {
                    if (r.body() == null) {
                        results.add(new CaptureResult(c.id(), c.variable(), scope, null, "The body is binary"));
                        continue;
                    }
                    Matcher m = Pattern.compile(path).matcher(r.body());
                    value = m.find() ? (m.groupCount() >= 1 ? m.group(1) : m.group()) : null;
                } else {
                    Found found = find(c.source() == null ? "" : c.source(), path, r);
                    if (found.problem() != null) {
                        results.add(new CaptureResult(c.id(), c.variable(), scope, null, found.problem()));
                        continue;
                    }
                    value = found.present() ? found.first() : null;
                }
                results.add(new CaptureResult(c.id(), c.variable(), scope, value,
                        value == null ? describe(c.source() == null ? "" : c.source(), path) + " was not found" : null));
            } catch (RuntimeException e) {
                results.add(new CaptureResult(c.id(), c.variable(), scope, null, e.getMessage()));
            }
        }
        return results;
    }
}
