package io.github.b077as.endpointstudio.checks;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Validates JSON against a JSON Schema (draft-07 and 2019-09/2020-12 for the keywords APIs use): type, enum, const, properties,
 * required, additionalProperties, patternProperties, propertyNames, min/maxProperties, items (schema or tuple), prefixItems,
 * additionalItems, contains, min/maxItems, uniqueItems, minimum, maximum, exclusiveMinimum/Maximum (number and draft-04 boolean forms),
 * multipleOf, min/maxLength, pattern, format (date-time, date, email, uuid, uri, ipv4), allOf, anyOf, oneOf, not, if/then/else, and
 * local {@code $ref} ({@code #/definitions/x}, {@code #/$defs/x}, {@code #}). Remote references are not fetched.
 */
public final class JsonSchema {

    private JsonSchema() {}

    /** Problems found, each "at $.path: what is wrong"; empty when valid. At most 50. */
    public static List<String> validate(JsonElement schema, JsonElement instance) {
        List<String> errors = new ArrayList<>();
        new Validator(schema, errors).check(schema, instance, "$", 0);
        return errors;
    }

    private static final class Validator {
        private final JsonElement root;
        private final List<String> errors;

        Validator(JsonElement root, List<String> errors) {
            this.root = root;
            this.errors = errors;
        }

        private void error(String path, String message) {
            if (errors.size() < 50) {
                errors.add("at " + path + ": " + message);
            }
        }

        void check(JsonElement schema, JsonElement value, String path, int depth) {
            if (depth > 64) {
                error(path, "the schema is nested too deeply (a $ref loop?)");
                return;
            }
            if (schema.isJsonPrimitive() && schema.getAsJsonPrimitive().isBoolean()) {
                if (!schema.getAsBoolean()) {
                    error(path, "no value is allowed here");
                }
                return;
            }
            if (!schema.isJsonObject()) {
                return;
            }
            JsonObject s = schema.getAsJsonObject();
            if (s.has("$ref")) {
                JsonElement target = resolve(s.get("$ref").getAsString());
                if (target == null) {
                    error(path, "the schema reference " + s.get("$ref").getAsString() + " cannot be resolved");
                } else {
                    check(target, value, path, depth + 1);
                }
                if (s.size() == 1 || s.has("definitions") && s.size() == 2) {
                    return; // draft-07: $ref ignores siblings; later drafts apply them, which the code below does
                }
            }
            if (s.has("type")) {
                checkType(s.get("type"), value, path);
            }
            if (s.has("enum")) {
                boolean found = false;
                for (JsonElement e : s.getAsJsonArray("enum")) {
                    if (same(e, value)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    error(path, "must be one of " + s.get("enum") + " but is " + brief(value));
                }
            }
            if (s.has("const") && !same(s.get("const"), value)) {
                error(path, "must be " + s.get("const") + " but is " + brief(value));
            }
            if (value.isJsonObject()) {
                checkObject(s, value.getAsJsonObject(), path, depth);
            } else if (value.isJsonArray()) {
                checkArray(s, value.getAsJsonArray(), path, depth);
            } else if (value.isJsonPrimitive()) {
                JsonPrimitive p = value.getAsJsonPrimitive();
                if (p.isNumber()) {
                    checkNumber(s, new BigDecimal(p.getAsString()), path);
                } else if (p.isString()) {
                    checkString(s, p.getAsString(), path);
                }
            }
            if (s.has("allOf")) {
                for (JsonElement sub : s.getAsJsonArray("allOf")) {
                    check(sub, value, path, depth + 1);
                }
            }
            if (s.has("anyOf")) {
                boolean any = false;
                for (JsonElement sub : s.getAsJsonArray("anyOf")) {
                    if (passes(sub, value, path, depth)) {
                        any = true;
                        break;
                    }
                }
                if (!any) {
                    error(path, "matches none of the anyOf schemas");
                }
            }
            if (s.has("oneOf")) {
                int count = 0;
                for (JsonElement sub : s.getAsJsonArray("oneOf")) {
                    if (passes(sub, value, path, depth)) {
                        count++;
                    }
                }
                if (count != 1) {
                    error(path, "must match exactly one oneOf schema but matches " + count);
                }
            }
            if (s.has("not") && passes(s.get("not"), value, path, depth)) {
                error(path, "must not match the \"not\" schema");
            }
            if (s.has("if")) {
                if (passes(s.get("if"), value, path, depth)) {
                    if (s.has("then")) {
                        check(s.get("then"), value, path, depth + 1);
                    }
                } else if (s.has("else")) {
                    check(s.get("else"), value, path, depth + 1);
                }
            }
        }

        private boolean passes(JsonElement schema, JsonElement value, String path, int depth) {
            List<String> sub = new ArrayList<>();
            new Validator(root, sub).check(schema, value, path, depth + 1);
            return sub.isEmpty();
        }

        private JsonElement resolve(String ref) {
            if (ref.equals("#")) {
                return root;
            }
            if (!ref.startsWith("#/")) {
                return null;
            }
            JsonElement node = root;
            for (String part : ref.substring(2).split("/")) {
                String key = part.replace("~1", "/").replace("~0", "~");
                key = java.net.URLDecoder.decode(key, java.nio.charset.StandardCharsets.UTF_8);
                if (node.isJsonObject() && node.getAsJsonObject().has(key)) {
                    node = node.getAsJsonObject().get(key);
                } else if (node.isJsonArray() && key.matches("\\d+") && Integer.parseInt(key) < node.getAsJsonArray().size()) {
                    node = node.getAsJsonArray().get(Integer.parseInt(key));
                } else {
                    return null;
                }
            }
            return node;
        }

        private void checkType(JsonElement type, JsonElement value, String path) {
            List<String> allowed = new ArrayList<>();
            if (type.isJsonArray()) {
                type.getAsJsonArray().forEach(t -> allowed.add(t.getAsString()));
            } else {
                allowed.add(type.getAsString());
            }
            String actual = JsonPath.typeOf(value);
            for (String t : allowed) {
                if (t.equals(actual) || (t.equals("integer") && actual.equals("number") && isInteger(value))) {
                    return;
                }
            }
            error(path, "must be " + String.join(" or ", allowed) + " but is " + (actual.equals("number") && isInteger(value) ? "integer" : actual));
        }

        private static boolean isInteger(JsonElement value) {
            try {
                return new BigDecimal(value.getAsString()).stripTrailingZeros().scale() <= 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private void checkObject(JsonObject s, JsonObject value, String path, int depth) {
            if (s.has("required")) {
                for (JsonElement r : s.getAsJsonArray("required")) {
                    if (!value.has(r.getAsString())) {
                        error(path, "is missing the required property \"" + r.getAsString() + "\"");
                    }
                }
            }
            JsonObject props = s.has("properties") && s.get("properties").isJsonObject() ? s.getAsJsonObject("properties") : new JsonObject();
            JsonObject patterns = s.has("patternProperties") ? s.getAsJsonObject("patternProperties") : new JsonObject();
            for (Map.Entry<String, JsonElement> e : value.entrySet()) {
                String key = e.getKey();
                String childPath = path + (key.matches("[A-Za-z_$][A-Za-z0-9_$]*") ? "." + key : "['" + key + "']");
                boolean matched = false;
                if (props.has(key)) {
                    check(props.get(key), e.getValue(), childPath, depth + 1);
                    matched = true;
                }
                for (Map.Entry<String, JsonElement> p : patterns.entrySet()) {
                    if (regexFind(p.getKey(), key)) {
                        check(p.getValue(), e.getValue(), childPath, depth + 1);
                        matched = true;
                    }
                }
                if (!matched && s.has("additionalProperties")) {
                    JsonElement ap = s.get("additionalProperties");
                    if (ap.isJsonPrimitive() && !ap.getAsBoolean()) {
                        error(path, "has a property \"" + key + "\" that is not allowed");
                    } else {
                        check(ap, e.getValue(), childPath, depth + 1);
                    }
                }
                if (s.has("propertyNames")) {
                    check(s.get("propertyNames"), new JsonPrimitive(key), childPath, depth + 1);
                }
            }
            if (s.has("minProperties") && value.size() < s.get("minProperties").getAsInt()) {
                error(path, "must have at least " + s.get("minProperties") + " properties");
            }
            if (s.has("maxProperties") && value.size() > s.get("maxProperties").getAsInt()) {
                error(path, "must have at most " + s.get("maxProperties") + " properties");
            }
        }

        private void checkArray(JsonObject s, JsonArray value, String path, int depth) {
            int tuple = 0;
            JsonElement tupleSchema = s.has("prefixItems") ? s.get("prefixItems") : (s.has("items") && s.get("items").isJsonArray() ? s.get("items") : null);
            if (tupleSchema != null) {
                JsonArray schemas = tupleSchema.getAsJsonArray();
                tuple = schemas.size();
                for (int i = 0; i < Math.min(tuple, value.size()); i++) {
                    check(schemas.get(i), value.get(i), path + "[" + i + "]", depth + 1);
                }
                JsonElement rest = s.has("prefixItems") ? s.get("items") : s.get("additionalItems");
                if (rest != null) {
                    for (int i = tuple; i < value.size(); i++) {
                        if (rest.isJsonPrimitive() && !rest.getAsBoolean()) {
                            error(path, "must have at most " + tuple + " items");
                            break;
                        }
                        check(rest, value.get(i), path + "[" + i + "]", depth + 1);
                    }
                }
            } else if (s.has("items")) {
                for (int i = 0; i < value.size(); i++) {
                    check(s.get("items"), value.get(i), path + "[" + i + "]", depth + 1);
                }
            }
            if (s.has("contains")) {
                boolean any = false;
                for (JsonElement item : value) {
                    if (passes(s.get("contains"), item, path, depth)) {
                        any = true;
                        break;
                    }
                }
                if (!any) {
                    error(path, "contains no item matching the \"contains\" schema");
                }
            }
            if (s.has("minItems") && value.size() < s.get("minItems").getAsInt()) {
                error(path, "must have at least " + s.get("minItems") + " items but has " + value.size());
            }
            if (s.has("maxItems") && value.size() > s.get("maxItems").getAsInt()) {
                error(path, "must have at most " + s.get("maxItems") + " items but has " + value.size());
            }
            if (s.has("uniqueItems") && s.get("uniqueItems").getAsBoolean()) {
                Set<String> seen = new HashSet<>();
                for (JsonElement item : value) {
                    if (!seen.add(canonical(item))) {
                        error(path, "must not contain duplicate items (" + brief(item) + " repeats)");
                        break;
                    }
                }
            }
        }

        private void checkNumber(JsonObject s, BigDecimal n, String path) {
            if (s.has("minimum")) {
                BigDecimal min = s.get("minimum").getAsBigDecimal();
                boolean exclusive = s.has("exclusiveMinimum") && s.get("exclusiveMinimum").isJsonPrimitive()
                        && s.get("exclusiveMinimum").getAsJsonPrimitive().isBoolean() && s.get("exclusiveMinimum").getAsBoolean();
                if (exclusive ? n.compareTo(min) <= 0 : n.compareTo(min) < 0) {
                    error(path, "must be " + (exclusive ? "greater than " : "at least ") + min + " but is " + n.toPlainString());
                }
            }
            if (s.has("maximum")) {
                BigDecimal max = s.get("maximum").getAsBigDecimal();
                boolean exclusive = s.has("exclusiveMaximum") && s.get("exclusiveMaximum").isJsonPrimitive()
                        && s.get("exclusiveMaximum").getAsJsonPrimitive().isBoolean() && s.get("exclusiveMaximum").getAsBoolean();
                if (exclusive ? n.compareTo(max) >= 0 : n.compareTo(max) > 0) {
                    error(path, "must be " + (exclusive ? "less than " : "at most ") + max + " but is " + n.toPlainString());
                }
            }
            if (s.has("exclusiveMinimum") && s.get("exclusiveMinimum").getAsJsonPrimitive().isNumber()
                    && n.compareTo(s.get("exclusiveMinimum").getAsBigDecimal()) <= 0) {
                error(path, "must be greater than " + s.get("exclusiveMinimum") + " but is " + n.toPlainString());
            }
            if (s.has("exclusiveMaximum") && s.get("exclusiveMaximum").getAsJsonPrimitive().isNumber()
                    && n.compareTo(s.get("exclusiveMaximum").getAsBigDecimal()) >= 0) {
                error(path, "must be less than " + s.get("exclusiveMaximum") + " but is " + n.toPlainString());
            }
            if (s.has("multipleOf")) {
                BigDecimal m = s.get("multipleOf").getAsBigDecimal();
                if (m.signum() > 0 && n.remainder(m).signum() != 0) {
                    error(path, "must be a multiple of " + m.toPlainString());
                }
            }
        }

        private void checkString(JsonObject s, String text, String path) {
            int length = text.codePointCount(0, text.length());
            if (s.has("minLength") && length < s.get("minLength").getAsInt()) {
                error(path, "must be at least " + s.get("minLength") + " characters long but is " + length);
            }
            if (s.has("maxLength") && length > s.get("maxLength").getAsInt()) {
                error(path, "must be at most " + s.get("maxLength") + " characters long but is " + length);
            }
            if (s.has("pattern") && !regexFind(s.get("pattern").getAsString(), text)) {
                error(path, "must match the pattern " + s.get("pattern").getAsString());
            }
            if (s.has("format")) {
                String format = s.get("format").getAsString();
                String regex = switch (format) {
                    case "date-time" -> "\\d{4}-\\d{2}-\\d{2}[Tt ]\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?([Zz]|[+-]\\d{2}:?\\d{2})";
                    case "date" -> "\\d{4}-\\d{2}-\\d{2}";
                    case "time" -> "\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?([Zz]|[+-]\\d{2}:?\\d{2})?";
                    case "email" -> "[^@\\s]+@[^@\\s]+\\.[^@\\s]+";
                    case "uuid" -> "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
                    case "uri", "url" -> "[A-Za-z][A-Za-z0-9+.-]*:\\S+";
                    case "ipv4" -> "((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)";
                    default -> null; // unknown formats are annotations only
                };
                if (regex != null && !text.matches(regex)) {
                    error(path, "is not a valid " + format + ": " + brief(new JsonPrimitive(text)));
                }
            }
        }

        private static boolean regexFind(String regex, String text) {
            try {
                return Pattern.compile(regex).matcher(text).find();
            } catch (PatternSyntaxException e) {
                return false;
            }
        }
    }

    /** Equality by JSON value (numbers by value, objects ignoring key order). */
    static boolean same(JsonElement a, JsonElement b) {
        return canonical(a).equals(canonical(b));
    }

    static String canonical(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "null";
        }
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isNumber()) {
                return new BigDecimal(p.getAsString()).stripTrailingZeros().toPlainString();
            }
            return p.toString();
        }
        if (e.isJsonArray()) {
            StringBuilder sb = new StringBuilder("[");
            for (JsonElement x : e.getAsJsonArray()) {
                sb.append(canonical(x)).append(',');
            }
            return sb.append(']').toString();
        }
        List<String> keys = new ArrayList<>(e.getAsJsonObject().keySet());
        java.util.Collections.sort(keys);
        StringBuilder sb = new StringBuilder("{");
        for (String k : keys) {
            sb.append(new JsonPrimitive(k)).append(':').append(canonical(e.getAsJsonObject().get(k))).append(',');
        }
        return sb.append('}').toString();
    }

    private static String brief(JsonElement e) {
        String s = e == null ? "nothing" : e.toString();
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }
}
