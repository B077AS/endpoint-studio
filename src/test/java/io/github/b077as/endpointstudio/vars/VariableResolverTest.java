package io.github.b077as.endpointstudio.vars;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VariableResolverTest {

    private static VariableResolver resolver(VariableResolver.Scope... scopes) {
        return new VariableResolver(List.of(scopes), new DynamicVariables(new Random(42)));
    }

    @Test
    void narrowestScopeWins() {
        VariableResolver r = resolver(
                VariableResolver.Scope.of("local", Map.of("id", "local-id")),
                VariableResolver.Scope.of("staging", Map.of("id", "env-id", "base", "https://staging.example.com")),
                VariableResolver.Scope.of("globals", Map.of("base", "https://global.example.com", "v", "v1")));
        assertEquals("https://staging.example.com/v1/users/local-id", r.resolve("{{base}}/{{v}}/users/{{id}}"));
        assertEquals("staging", r.scopeOf("base"));
        assertEquals(Map.of("base", "https://staging.example.com", "v", "v1", "id", "local-id"), r.used());
    }

    @Test
    void valuesMayContainVariables() {
        VariableResolver r = resolver(VariableResolver.Scope.of("env", Map.of(
                "host", "api.example.com", "base", "https://{{host}}", "users", "{{base}}/users")));
        assertEquals("https://api.example.com/users/7", r.resolve("{{users}}/7"));
    }

    @Test
    void cyclesAreReportedNotLooped() {
        VariableResolver r = resolver(VariableResolver.Scope.of("env", Map.of("a", "{{b}}", "b", "x{{a}}")));
        VariableResolver.CycleException e = assertThrows(VariableResolver.CycleException.class, () -> r.resolve("{{a}}"));
        assertTrue(e.getMessage().contains("a → b → a"), e.getMessage());
        VariableResolver self = resolver(VariableResolver.Scope.of("env", Map.of("me", "{{me}}")));
        assertThrows(VariableResolver.CycleException.class, () -> self.resolve("{{me}}"));
    }

    @Test
    void unknownNamesStayAsTypedAndAreReported() {
        VariableResolver r = resolver(VariableResolver.Scope.of("env", Map.of("a", "1")));
        assertEquals("1-{{tokn}}-{{ $nope }}", r.resolve("{{a}}-{{tokn}}-{{ $nope }}"));
        assertEquals(Set.of("tokn", "$nope"), r.unresolved());
    }

    @Test
    void spacesBracesAndUnfinishedVariables() {
        VariableResolver r = resolver(VariableResolver.Scope.of("env", Map.of("a", "1")));
        assertEquals("1", r.resolve("{{ a }}"));
        assertEquals("{1}", r.resolve("{{{a}}}"), "a literal brace around a variable");
        assertEquals("{{a", r.resolve("{{a"));
        assertEquals("{{}}", r.resolve("{{}}"));
        assertEquals("{\"json\": {\"nested\": 1}}", r.resolve("{\"json\": {\"nested\": 1}}"), "JSON braces are not variables");
        assertNull(r.resolve(null));
    }

    @Test
    void dynamicVariablesAreFreshEachTime() {
        VariableResolver r = resolver();
        String a = r.resolve("{{$guid}}");
        String b = r.resolve("{{$guid}}");
        assertTrue(a.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"), a);
        assertNotEquals(a, b);
        assertTrue(r.resolve("{{$timestamp}}").matches("\\d{10}"));
        assertTrue(r.resolve("{{$randomEmail}}").matches("[a-z]+\\.[a-z]+\\d+@example\\.(com|org|net)"));
        assertTrue(r.resolve("{{$randomInt}}").matches("\\d{1,4}"));
        assertTrue(new DynamicVariables().names().contains("isoTimestamp"));
    }

    @Test
    void aScopeValueBeatsABuiltInOnlyWhenNamedTheSame() {
        VariableResolver r = resolver(VariableResolver.Scope.of("env", Map.of("guid", "mine")));
        assertEquals("mine", r.resolve("{{guid}}"));
        assertNotEquals("mine", r.resolve("{{$guid}}"));
    }

    @Test
    void secretsAreTrackedAndMasked() {
        VariableResolver r = resolver(new VariableResolver.Scope("env", Map.of("token", "s3cr3t-value", "user", "ana"), Set.of("token")));
        String header = r.resolve("Bearer {{token}} for {{user}}");
        assertEquals(Set.of("s3cr3t-value"), r.secretValues());
        assertEquals("Bearer ••• for ana", VariableResolver.mask(header, r.secretValues()));
        assertEquals("ab", VariableResolver.mask("ab", Set.of("ab")), "very short secrets are not masked");
    }

    @Test
    void namesInText() {
        assertEquals(List.of("base", "id", "$guid"), VariableResolver.namesIn("{{base}}/x/{{ id }}?r={{$guid}}&n={{"));
    }
}
