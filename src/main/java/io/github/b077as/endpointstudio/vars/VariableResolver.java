package io.github.b077as.endpointstudio.vars;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Replaces {@code {{name}}} with variable values. Scopes are searched narrowest first (local, data, environment, collection, globals),
 * then the dynamic {@code $} variables. A value may itself contain variables; they are resolved too, and a cycle ({@code a → b → a})
 * stops with an error instead of hanging. Names that are not defined are left as typed and reported, so the UI can warn before sending.
 *
 * <p>Not thread-safe: make one per request (it records what was used).
 */
public final class VariableResolver {

    /** One scope: its name (for "defined in staging") and its values. Secret names are tracked so their values can be masked. */
    public record Scope(String name, Map<String, String> values, Set<String> secrets) {
        public Scope {
            Objects.requireNonNull(name, "name");
            values = values == null ? Map.of() : Map.copyOf(values);
            secrets = secrets == null ? Set.of() : Set.copyOf(secrets);
        }

        public static Scope of(String name, Map<String, String> values) {
            return new Scope(name, values, Set.of());
        }
    }

    /** Thrown when variables refer to each other in a circle. */
    public static final class CycleException extends IllegalStateException {
        public CycleException(String message) {
            super(message);
        }
    }

    private static final int MAX_DEPTH = 16;

    private final List<Scope> scopes;
    private final DynamicVariables dynamic;
    private final Set<String> unresolved = new LinkedHashSet<>();
    private final Set<String> secretValues = new LinkedHashSet<>();
    private final Map<String, String> used = new LinkedHashMap<>();

    public VariableResolver(List<Scope> scopesNarrowestFirst, DynamicVariables dynamic) {
        this.scopes = List.copyOf(scopesNarrowestFirst);
        this.dynamic = dynamic;
    }

    /** The text with every resolvable variable replaced. Null stays null. */
    public String resolve(String text) {
        if (text == null || text.indexOf("{{") < 0) {
            return text;
        }
        return resolve(text, new ArrayDeque<>());
    }

    private String resolve(String text, Deque<String> stack) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf("{{", i);
            if (open < 0) {
                out.append(text, i, text.length());
                break;
            }
            int close = text.indexOf("}}", open + 2);
            if (close < 0) {
                out.append(text, i, text.length());
                break;
            }
            // "{{{x}}}" means a literal brace followed by {{x}}: start at the last of a run of opening braces
            while (open + 2 < close && text.charAt(open + 2) == '{') {
                open++;
            }
            out.append(text, i, open);
            String raw = text.substring(open + 2, close);
            String name = raw.strip();
            String value = name.isEmpty() || name.indexOf('{') >= 0 ? null : lookup(name, stack);
            if (value == null) {
                out.append(text, open, close + 2);
            } else {
                out.append(value);
            }
            i = close + 2;
        }
        return out.toString();
    }

    private String lookup(String name, Deque<String> stack) {
        if (name.startsWith("$")) {
            String v = dynamic == null ? null : dynamic.value(name);
            if (v == null) {
                unresolved.add(name);
            } else {
                used.put(name, v);
            }
            return v;
        }
        for (Scope scope : scopes) {
            String v = scope.values().get(name);
            if (v != null) {
                if (stack.contains(name)) {
                    List<String> chain = new ArrayList<>(stack);
                    java.util.Collections.reverse(chain);
                    chain.add(name);
                    throw new CycleException("Variables refer to each other in a circle: " + String.join(" → ", chain));
                }
                if (stack.size() >= MAX_DEPTH) {
                    throw new CycleException("Variables are nested more than " + MAX_DEPTH + " levels deep at " + name);
                }
                stack.push(name);
                String resolved = v.indexOf("{{") >= 0 ? resolve(v, stack) : v;
                stack.pop();
                if (scope.secrets().contains(name) && !resolved.isEmpty()) {
                    secretValues.add(resolved);
                }
                used.put(name, resolved);
                return resolved;
            }
        }
        unresolved.add(name);
        return null;
    }

    /** Names that appeared but are defined nowhere, in order of first use. */
    public Set<String> unresolved() {
        return Set.copyOf(unresolved);
    }

    /** Values of secret variables that were used, to be masked in history and the "what was sent" view. */
    public Set<String> secretValues() {
        return Set.copyOf(secretValues);
    }

    /** Every variable used and its resolved value. */
    public Map<String, String> used() {
        return Map.copyOf(used);
    }

    /** Which scope defines a name (for the hover card), or null. */
    public String scopeOf(String name) {
        for (Scope scope : scopes) {
            if (scope.values().containsKey(name)) {
                return scope.name();
            }
        }
        return name.startsWith("$") && dynamic != null && dynamic.value(name) != null ? "built-in" : null;
    }

    /** The variable names in a text, without resolving anything. */
    public static List<String> namesIn(String text) {
        List<String> names = new ArrayList<>();
        if (text == null) {
            return names;
        }
        int i = 0;
        while (true) {
            int open = text.indexOf("{{", i);
            if (open < 0) {
                break;
            }
            int close = text.indexOf("}}", open + 2);
            if (close < 0) {
                break;
            }
            String name = text.substring(open + 2, close).strip();
            if (!name.isEmpty() && name.indexOf('{') < 0) {
                names.add(name);
            }
            i = close + 2;
        }
        return names;
    }

    /** Replaces every occurrence of a secret value with {@code •••}. Values shorter than 3 characters are left (too many false hits). */
    public static String mask(String text, Set<String> secrets) {
        if (text == null || secrets.isEmpty()) {
            return text;
        }
        String result = text;
        List<String> ordered = new ArrayList<>(secrets);
        ordered.sort((a, b) -> b.length() - a.length()); // longest first, so a secret containing another is masked whole
        for (String s : ordered) {
            if (s.length() >= 3) {
                result = result.replace(s, "•••");
            }
        }
        return result;
    }
}
