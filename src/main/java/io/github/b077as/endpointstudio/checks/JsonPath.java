package io.github.b077as.endpointstudio.checks;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * JSONPath (RFC 9535 and the common Goessner dialect): {@code $}, {@code .name}, {@code ['name']}, {@code [0]}, {@code [-1]},
 * {@code [*]}, {@code ..name}, {@code [0,2]}, {@code [1:5:2]}, and filters {@code [?(@.price < 10 && @.tags)]} with
 * {@code == != < <= > >= =~} (regex), {@code && || !}, parentheses, existence tests and {@code length()} / {@code size()}.
 * A path without a leading {@code $} ({@code data.items[0].id}) is read as starting at the root, which is what people type.
 *
 * <p>Used by checks, captures and the response filter, so all three agree on what a path means.
 */
public final class JsonPath {

    /** A path that cannot be parsed; the message is for the user. */
    public static final class PathException extends IllegalArgumentException {
        public PathException(String message) {
            super(message);
        }
    }

    private sealed interface Segment permits Name, Index, Wildcard, Slice, Union, Filter, Descendant {}

    private record Name(String name) implements Segment {}

    private record Index(int index) implements Segment {}

    private record Wildcard() implements Segment {}

    private record Slice(Integer start, Integer end, Integer step) implements Segment {}

    private record Union(List<Segment> parts) implements Segment {}

    private record Filter(Expr expr) implements Segment {}

    /** {@code ..} followed by a segment (name, wildcard, index…). */
    private record Descendant(Segment inner) implements Segment {}

    private final List<Segment> segments;
    private final String text;

    private JsonPath(String text, List<Segment> segments) {
        this.text = text;
        this.segments = segments;
    }

    public static JsonPath compile(String path) {
        String p = path == null ? "" : path.strip();
        if (p.isEmpty() || p.equals("$")) {
            return new JsonPath("$", List.of());
        }
        if (!p.startsWith("$")) {
            p = p.startsWith("[") || p.startsWith(".") ? "$" + p : "$." + p;
        }
        Parser parser = new Parser(p);
        return new JsonPath(p, parser.parsePath());
    }

    /** Every match, in document order. */
    public List<JsonElement> evaluate(JsonElement root) {
        List<JsonElement> current = new ArrayList<>(List.of(root == null ? JsonNull.INSTANCE : root));
        for (Segment segment : segments) {
            List<JsonElement> next = new ArrayList<>();
            for (JsonElement node : current) {
                apply(segment, node, root, next);
            }
            current = next;
        }
        return current;
    }

    /** Whether the path is "definite" (one result at most: no wildcard, filter, slice, union or descent). */
    public boolean isSingular() {
        return segments.stream().allMatch(s -> s instanceof Name || s instanceof Index);
    }

    @Override
    public String toString() {
        return text;
    }

    private static void apply(Segment segment, JsonElement node, JsonElement root, List<JsonElement> out) {
        switch (segment) {
            case Name n -> {
                if (node.isJsonObject() && node.getAsJsonObject().has(n.name())) {
                    out.add(node.getAsJsonObject().get(n.name()));
                } else if (node.isJsonArray() && (n.name().equals("length") || n.name().equals("size"))) {
                    out.add(new JsonPrimitive(node.getAsJsonArray().size())); // a.length, as in Goessner's examples
                }
            }
            case Index i -> {
                if (node.isJsonArray()) {
                    JsonArray a = node.getAsJsonArray();
                    int idx = i.index() < 0 ? a.size() + i.index() : i.index();
                    if (idx >= 0 && idx < a.size()) {
                        out.add(a.get(idx));
                    }
                }
            }
            case Wildcard w -> children(node, out);
            case Slice s -> {
                if (node.isJsonArray()) {
                    JsonArray a = node.getAsJsonArray();
                    int len = a.size();
                    int step = s.step() == null ? 1 : s.step();
                    if (step == 0) {
                        return;
                    }
                    int start = s.start() == null ? (step > 0 ? 0 : len - 1) : normalize(s.start(), len);
                    int end = s.end() == null ? (step > 0 ? len : -len - 1) : normalize(s.end(), len);
                    if (step > 0) {
                        for (int k = Math.max(start, 0); k < Math.min(end, len); k += step) {
                            out.add(a.get(k));
                        }
                    } else {
                        for (int k = Math.min(start, len - 1); k > Math.max(end, -1); k += step) {
                            out.add(a.get(k));
                        }
                    }
                }
            }
            case Union u -> {
                for (Segment part : u.parts()) {
                    apply(part, node, root, out);
                }
            }
            case Filter f -> {
                List<JsonElement> candidates = new ArrayList<>();
                children(node, candidates);
                for (JsonElement c : candidates) {
                    if (truthy(f.expr().eval(c, root))) {
                        out.add(c);
                    }
                }
            }
            case Descendant d -> descend(d.inner(), node, root, out);
        }
    }

    private static int normalize(int i, int len) {
        return i < 0 ? len + i : i;
    }

    private static void children(JsonElement node, List<JsonElement> out) {
        if (node.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : node.getAsJsonObject().entrySet()) {
                out.add(e.getValue());
            }
        } else if (node.isJsonArray()) {
            for (JsonElement e : node.getAsJsonArray()) {
                out.add(e);
            }
        }
    }

    private static void descend(Segment inner, JsonElement node, JsonElement root, List<JsonElement> out) {
        apply(inner, node, root, out);
        List<JsonElement> kids = new ArrayList<>();
        children(node, kids);
        for (JsonElement k : kids) {
            descend(inner, k, root, out);
        }
    }

    // ------------------------------------------------------------------------------------------------------------ filter expressions

    private interface Expr {
        Object eval(JsonElement current, JsonElement root);
    }

    /** Nothing matched: different from JSON null in comparisons. */
    private static final Object NOTHING = new Object();

    private static boolean truthy(Object v) {
        if (v == NOTHING || v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof JsonElement e) {
            if (e.isJsonNull()) {
                return true; // exists, even though null
            }
            if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean()) {
                return e.getAsBoolean();
            }
            return true;
        }
        return true;
    }

    private static Object value(Object v) {
        if (v instanceof JsonElement e) {
            if (e.isJsonNull()) {
                return null;
            }
            if (e.isJsonPrimitive()) {
                JsonPrimitive p = e.getAsJsonPrimitive();
                if (p.isNumber()) {
                    return new BigDecimal(p.getAsString());
                }
                if (p.isBoolean()) {
                    return p.getAsBoolean();
                }
                return p.getAsString();
            }
            return e;
        }
        if (v instanceof Number n && !(v instanceof BigDecimal)) {
            return new BigDecimal(n.toString());
        }
        return v;
    }

    private static int compare(Object a, Object b) {
        Object x = value(a);
        Object y = value(b);
        if (x instanceof BigDecimal m && y instanceof BigDecimal n) {
            return m.compareTo(n);
        }
        if (x instanceof String s && y instanceof String t) {
            return s.compareTo(t);
        }
        throw new ClassCastException();
    }

    private static boolean equal(Object a, Object b) {
        if (a == NOTHING || b == NOTHING) {
            return a == NOTHING && b == NOTHING;
        }
        Object x = value(a);
        Object y = value(b);
        if (x == null || y == null) {
            return x == y;
        }
        if (x instanceof BigDecimal m && y instanceof BigDecimal n) {
            return m.compareTo(n) == 0;
        }
        return x.equals(y);
    }

    // ------------------------------------------------------------------------------------------------------------ parser

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        List<Segment> parsePath() {
            expect('$');
            List<Segment> list = new ArrayList<>();
            while (i < s.length()) {
                list.add(segment());
            }
            return list;
        }

        /** A relative path inside a filter, after @ or $. */
        List<Segment> parseRelative() {
            List<Segment> list = new ArrayList<>();
            while (i < s.length() && (peek() == '.' || peek() == '[')) {
                if (peek() == '.' && i + 1 < s.length() && Character.isWhitespace(s.charAt(i + 1))) {
                    break;
                }
                list.add(segment());
            }
            return list;
        }

        private Segment segment() {
            char c = peek();
            if (c == '.') {
                i++;
                if (peek() == '.') {
                    i++;
                    if (peek() == '[') {
                        return new Descendant(bracket());
                    }
                    if (peek() == '*') {
                        i++;
                        return new Descendant(new Wildcard());
                    }
                    return new Descendant(new Name(identifier()));
                }
                if (peek() == '*') {
                    i++;
                    return new Wildcard();
                }
                return new Name(identifier());
            }
            if (c == '[') {
                return bracket();
            }
            throw error("Expected . or [ at position " + (i + 1));
        }

        private String identifier() {
            int start = i;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '.' || c == '[' || c == ' ' || c == ')' || c == '=' || c == '!' || c == '<' || c == '>' || c == '&'
                        || c == '|' || c == ',' || c == ']') {
                    break;
                }
                i++;
            }
            if (start == i) {
                throw error("Expected a name at position " + (start + 1));
            }
            String name = s.substring(start, i);
            if (name.endsWith("(") && peek() == ')') {
                i++;
                name = name + ")";
            }
            return name;
        }

        private Segment bracket() {
            expect('[');
            skipSpaces();
            if (peek() == '?') {
                i++;
                skipSpaces();
                boolean paren = peek() == '(' && looksLikeWrappedFilter();
                if (paren) {
                    i++;
                }
                Expr e = orExpr();
                skipSpaces();
                if (paren) {
                    expect(')');
                    skipSpaces();
                }
                expect(']');
                return new Filter(e);
            }
            List<Segment> parts = new ArrayList<>();
            do {
                skipSpaces();
                parts.add(selector());
                skipSpaces();
            } while (tryConsume(','));
            expect(']');
            return parts.size() == 1 ? parts.getFirst() : new Union(parts);
        }

        /** "[?(...)]" wraps the whole filter in parentheses; "[?(@.a) && @.b]" does not. */
        private boolean looksLikeWrappedFilter() {
            int depth = 0;
            boolean inString = false;
            char quote = 0;
            for (int k = i; k < s.length(); k++) {
                char c = s.charAt(k);
                if (inString) {
                    if (c == '\\') {
                        k++;
                    } else if (c == quote) {
                        inString = false;
                    }
                    continue;
                }
                if (c == '\'' || c == '"') {
                    inString = true;
                    quote = c;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        int next = k + 1;
                        while (next < s.length() && s.charAt(next) == ' ') {
                            next++;
                        }
                        return next < s.length() && s.charAt(next) == ']';
                    }
                }
            }
            return false;
        }

        private Segment selector() {
            char c = peek();
            if (c == '*') {
                i++;
                return new Wildcard();
            }
            if (c == '\'' || c == '"') {
                return new Name(string());
            }
            Integer start = optionalInt();
            skipSpaces();
            if (peek() == ':') {
                i++;
                skipSpaces();
                Integer end = optionalInt();
                skipSpaces();
                Integer step = null;
                if (peek() == ':') {
                    i++;
                    skipSpaces();
                    step = optionalInt();
                }
                return new Slice(start, end, step);
            }
            if (start == null) {
                throw error("Expected an index, a name in quotes, * or a filter at position " + (i + 1));
            }
            return new Index(start);
        }

        private Integer optionalInt() {
            int startPos = i;
            if (peek() == '-') {
                i++;
            }
            while (i < s.length() && Character.isDigit(s.charAt(i))) {
                i++;
            }
            if (i == startPos || (i == startPos + 1 && s.charAt(startPos) == '-')) {
                i = startPos;
                return null;
            }
            return Integer.parseInt(s.substring(startPos, i));
        }

        private String string() {
            char quote = s.charAt(i++);
            StringBuilder sb = new StringBuilder();
            while (i < s.length() && s.charAt(i) != quote) {
                char c = s.charAt(i++);
                if (c == '\\' && i < s.length()) {
                    char n = s.charAt(i++);
                    sb.append(switch (n) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        default -> n;
                    });
                } else {
                    sb.append(c);
                }
            }
            if (i >= s.length()) {
                throw error("A quoted name or string is not closed");
            }
            i++;
            return sb.toString();
        }

        private Expr orExpr() {
            Expr left = andExpr();
            while (true) {
                skipSpaces();
                if (tryConsume("||")) {
                    Expr l = left;
                    Expr r = andExpr();
                    left = (cur, root) -> truthy(l.eval(cur, root)) || truthy(r.eval(cur, root));
                } else {
                    return left;
                }
            }
        }

        private Expr andExpr() {
            Expr left = notExpr();
            while (true) {
                skipSpaces();
                if (tryConsume("&&")) {
                    Expr l = left;
                    Expr r = notExpr();
                    left = (cur, root) -> truthy(l.eval(cur, root)) && truthy(r.eval(cur, root));
                } else {
                    return left;
                }
            }
        }

        private Expr notExpr() {
            skipSpaces();
            if (peek() == '!' && (i + 1 >= s.length() || s.charAt(i + 1) != '=')) {
                i++;
                Expr inner = notExpr();
                return (cur, root) -> !truthy(inner.eval(cur, root));
            }
            return comparison();
        }

        private Expr comparison() {
            Expr left = primary();
            skipSpaces();
            for (String op : List.of("==", "!=", "<=", ">=", "=~", "<", ">")) {
                if (tryConsume(op)) {
                    skipSpaces();
                    Expr right = primary();
                    return switch (op) {
                        case "==" -> (cur, root) -> equal(left.eval(cur, root), right.eval(cur, root));
                        case "!=" -> (cur, root) -> !equal(left.eval(cur, root), right.eval(cur, root));
                        case "=~" -> (cur, root) -> {
                            Object v = value(left.eval(cur, root));
                            Object re = value(right.eval(cur, root));
                            if (!(v instanceof String text) || !(re instanceof String regex)) {
                                return false;
                            }
                            try {
                                return Pattern.compile(regex).matcher(text).find();
                            } catch (PatternSyntaxException e) {
                                return false;
                            }
                        };
                        default -> (cur, root) -> {
                            try {
                                int c = compare(left.eval(cur, root), right.eval(cur, root));
                                return switch (op) {
                                    case "<" -> c < 0;
                                    case "<=" -> c <= 0;
                                    case ">" -> c > 0;
                                    default -> c >= 0;
                                };
                            } catch (ClassCastException mixedTypes) {
                                return false;
                            }
                        };
                    };
                }
            }
            return left;
        }

        private Expr primary() {
            skipSpaces();
            char c = peek();
            if (c == '(') {
                i++;
                Expr e = orExpr();
                skipSpaces();
                expect(')');
                return e;
            }
            if (c == '@' || c == '$') {
                boolean fromRoot = c == '$';
                i++;
                List<Segment> path = parseRelative();
                boolean length = false;
                if (!path.isEmpty() && path.getLast() instanceof Name n && (n.name().equals("length()") || n.name().equals("size()"))) {
                    path = path.subList(0, path.size() - 1);
                    length = true;
                }
                if (tryConsume(".length()") || tryConsume(".size()")) {
                    length = true;
                }
                List<Segment> segs = List.copyOf(path);
                boolean len = length;
                return (cur, root) -> {
                    List<JsonElement> found = new ArrayList<>(List.of(fromRoot ? root : cur));
                    for (Segment seg : segs) {
                        List<JsonElement> next = new ArrayList<>();
                        for (JsonElement n : found) {
                            apply(seg, n, root, next);
                        }
                        found = next;
                    }
                    if (found.isEmpty()) {
                        return NOTHING;
                    }
                    JsonElement first = found.getFirst();
                    if (len) {
                        if (first.isJsonArray()) {
                            return new JsonPrimitive(first.getAsJsonArray().size());
                        }
                        if (first.isJsonObject()) {
                            return new JsonPrimitive(first.getAsJsonObject().size());
                        }
                        if (first.isJsonPrimitive() && first.getAsJsonPrimitive().isString()) {
                            return new JsonPrimitive(first.getAsString().length());
                        }
                        return NOTHING;
                    }
                    return first;
                };
            }
            if (c == '\'' || c == '"') {
                String text = string();
                return (cur, root) -> text;
            }
            if (c == '/') {
                // /regex/flags, as in some dialects: turned into a plain regex string
                i++;
                int start = i;
                while (i < s.length() && s.charAt(i) != '/') {
                    if (s.charAt(i) == '\\') {
                        i++;
                    }
                    i++;
                }
                String regex = s.substring(start, Math.min(i, s.length()));
                i++;
                StringBuilder flags = new StringBuilder();
                while (i < s.length() && Character.isLetter(s.charAt(i))) {
                    flags.append(s.charAt(i++));
                }
                String full = (flags.indexOf("i") >= 0 ? "(?i)" : "") + regex;
                return (cur, root) -> full;
            }
            if (s.startsWith("true", i)) {
                i += 4;
                return (cur, root) -> true;
            }
            if (s.startsWith("false", i)) {
                i += 5;
                return (cur, root) -> false;
            }
            if (s.startsWith("null", i)) {
                i += 4;
                return (cur, root) -> JsonNull.INSTANCE;
            }
            int start = i;
            if (peek() == '-') {
                i++;
            }
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.' || s.charAt(i) == 'e' || s.charAt(i) == 'E'
                    || ((s.charAt(i) == '+' || s.charAt(i) == '-') && (s.charAt(i - 1) == 'e' || s.charAt(i - 1) == 'E')))) {
                i++;
            }
            if (start == i) {
                throw error("Unexpected \"" + (i < s.length() ? s.charAt(i) : "end") + "\" in the filter at position " + (i + 1));
            }
            BigDecimal number;
            try {
                number = new BigDecimal(s.substring(start, i));
            } catch (NumberFormatException e) {
                throw error("Invalid number in the filter: " + s.substring(start, i));
            }
            return (cur, root) -> number;
        }

        private char peek() {
            return i < s.length() ? s.charAt(i) : '\0';
        }

        private void skipSpaces() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        private boolean tryConsume(char c) {
            if (peek() == c) {
                i++;
                return true;
            }
            return false;
        }

        private boolean tryConsume(String t) {
            if (s.startsWith(t, i)) {
                i += t.length();
                return true;
            }
            return false;
        }

        private void expect(char c) {
            if (peek() != c) {
                throw error("Expected \"" + c + "\" at position " + (i + 1) + (i < s.length() ? " but found \"" + s.charAt(i) + "\"" : ""));
            }
            i++;
        }

        private PathException error(String message) {
            return new PathException(message + " in " + s);
        }
    }

    /** A plain text form of a value for comparing and showing: strings unquoted, everything else as JSON. */
    public static String text(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "null";
        }
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            return e.getAsString();
        }
        return e.toString();
    }

    /** The JSON type name of a value: string, number, boolean, object, array, null. */
    public static String typeOf(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return "null";
        }
        if (e.isJsonObject()) {
            return "object";
        }
        if (e.isJsonArray()) {
            return "array";
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        return p.isNumber() ? "number" : p.isBoolean() ? "boolean" : "string";
    }

}
