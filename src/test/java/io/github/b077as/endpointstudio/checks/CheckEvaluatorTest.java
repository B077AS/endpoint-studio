package io.github.b077as.endpointstudio.checks;

import com.google.gson.JsonParser;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Capture;
import io.github.b077as.endpointstudio.model.Check;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckEvaluatorTest {

    private static final String JSON = """
            {"id":"ch_3Pq9","status":"requires_action","amount":4999,"ok":true,"tags":["a","b"],"meta":{},
             "items":[{"sku":"X","qty":2},{"sku":"Y","qty":1}],"note":null}""";

    private static final ResponseView JSON_RESPONSE = new ResponseView(201, 318, 1234,
            List.of(new Header("Content-Type", "application/json; charset=utf-8"), new Header("X-Request-Id", "r-1"),
                    new Header("Location", "/v1/charges/ch_3Pq9")),
            Map.of("session", "abc"), JSON);

    private static CheckEvaluator.CheckResult check(String source, String path, String op, String expected) {
        return check(JSON_RESPONSE, source, path, op, expected);
    }

    private static CheckEvaluator.CheckResult check(ResponseView r, String source, String path, String op, String expected) {
        return CheckEvaluator.evaluate(List.of(new Check("c", true, source, path, op, expected)), r, s -> s.replace("{{amount}}", "4999"))
                .getFirst();
    }

    @Test
    void statusTimeAndSize() {
        assertTrue(check("status", "", "equals", "201").passed());
        assertTrue(check("status", "", "between", "200..299").passed());
        assertFalse(check("status", "", "between", "300,399").passed());
        assertTrue(check("status", "", "in", "200, 201, 204").passed());
        assertTrue(check("time", "", "lt", "500").passed());
        assertFalse(check("time", "", "gt", "500").passed());
        assertTrue(check("size", "", "gte", "1234").passed());
        assertEquals("Write the range as low..high, for example 200..299", check("status", "", "between", "x").message());
    }

    @Test
    void headersAndCookies() {
        assertTrue(check("header", "content-type", "contains", "application/json").passed());
        assertTrue(check("header", "X-Request-Id", "exists", "").passed());
        assertTrue(check("header", "X-Missing", "notExists", "").passed());
        CheckEvaluator.CheckResult missing = check("header", "X-Missing", "equals", "1");
        assertFalse(missing.passed());
        assertEquals("The header X-Missing was not found", missing.message());
        assertTrue(check("cookie", "session", "equals", "abc").passed());
    }

    @Test
    void jsonValues() {
        CheckEvaluator.CheckResult failed = check("jsonBody", "$.status", "equals", "succeeded");
        assertFalse(failed.passed());
        assertEquals("requires_action", failed.actual());
        assertTrue(check("jsonBody", "amount", "equals", "{{amount}}").passed(), "variables in expected values");
        assertTrue(check("jsonBody", "$.amount", "equals", "4999.00").passed(), "numbers compare by value");
        assertTrue(check("jsonBody", "$.ok", "equals", "true").passed());
        assertTrue(check("jsonBody", "$.tags", "contains", "b").passed(), "contains on an array means an element");
        assertTrue(check("jsonBody", "$.tags", "notContains", "c").passed());
        assertTrue(check("jsonBody", "$.tags", "lengthIs", "2").passed());
        assertTrue(check("jsonBody", "$.items", "equals", "[{\"qty\":2,\"sku\":\"X\"},{\"sku\":\"Y\",\"qty\":1}]").passed(), "key order ignored");
        assertTrue(check("jsonBody", "$.meta", "empty", "").passed());
        assertTrue(check("jsonBody", "$.note", "exists", "").passed(), "null still exists");
        assertTrue(check("jsonBody", "$.note", "empty", "").passed());
        assertTrue(check("jsonBody", "$.amount", "typeIs", "integer").passed());
        assertTrue(check("jsonBody", "$.items[?(@.qty > 1)].sku", "equals", "X").passed());
        assertTrue(check("jsonBody", "$.id", "matches", "^ch_[A-Za-z0-9]+$").passed());
        assertFalse(check("jsonBody", "$.missing", "equals", "x").passed());
        assertTrue(check("jsonBody", "$.missing", "notExists", "").passed());
        assertEquals("\"requires_action\" is not a number", check("jsonBody", "$.status", "lt", "3").message());
    }

    @Test
    void jsonSchemaChecks() {
        String schema = """
                {"type":"object","required":["id","amount","items"],
                 "properties":{"id":{"type":"string","pattern":"^ch_"},"amount":{"type":"integer","minimum":1},
                   "items":{"type":"array","minItems":1,"items":{"$ref":"#/definitions/item"}}},
                 "definitions":{"item":{"type":"object","required":["sku","qty"],"properties":{"qty":{"type":"integer","maximum":1}}}}}""";
        CheckEvaluator.CheckResult r = check("jsonSchema", "", "valid", schema);
        assertFalse(r.passed());
        assertEquals("at $.items[0].qty: must be at most 1 but is 2", r.message());
        assertTrue(check("jsonSchema", "$.items[1]", "valid", "{\"type\":\"object\",\"additionalProperties\":{\"type\":[\"string\",\"integer\"]}}").passed());
    }

    @Test
    void schemaKeywords() {
        assertTrue(JsonSchema.validate(JsonParser.parseString("{\"oneOf\":[{\"type\":\"string\"},{\"type\":\"number\"}]}"),
                JsonParser.parseString("1")).isEmpty());
        assertEquals(1, JsonSchema.validate(JsonParser.parseString("{\"enum\":[\"a\",\"b\"]}"), JsonParser.parseString("\"c\"")).size());
        assertEquals(1, JsonSchema.validate(JsonParser.parseString("{\"type\":\"array\",\"uniqueItems\":true}"),
                JsonParser.parseString("[1,2,1]")).size());
        assertTrue(JsonSchema.validate(JsonParser.parseString("{\"format\":\"date-time\"}"), JsonParser.parseString("\"2026-12-08T10:00:00Z\"")).isEmpty());
        assertEquals(1, JsonSchema.validate(JsonParser.parseString("{\"additionalProperties\":false,\"properties\":{\"a\":{}}}"),
                JsonParser.parseString("{\"a\":1,\"b\":2}")).size());
        assertTrue(JsonSchema.validate(JsonParser.parseString("{\"if\":{\"properties\":{\"t\":{\"const\":\"x\"}}},\"then\":{\"required\":[\"x\"]}}"),
                JsonParser.parseString("{\"t\":\"y\"}")).isEmpty());
    }

    @Test
    void xmlAndSoapFaults() {
        String fault = """
                <soap:Envelope xmlns:soap="http://www.w3.org/2003/05/soap-envelope" xmlns:ledger="urn:ledger">
                  <soap:Body><soap:Fault><soap:Code><soap:Value>soap:Sender</soap:Value></soap:Code>
                  <soap:Reason><soap:Text xml:lang="en">Journal entry is not balanced</soap:Text></soap:Reason>
                  <soap:Detail><ledger:Imbalance debit="500.00" credit="499.00"/></soap:Detail></soap:Fault></soap:Body>
                </soap:Envelope>""";
        ResponseView r = new ResponseView(500, 96, 744, List.of(), Map.of(), fault);
        assertTrue(check(r, "soapFault", "", "exists", "").passed());
        assertEquals("Journal entry is not balanced", check(r, "soapFault", "", "exists", "").actual());
        assertTrue(check(r, "xmlBody", "//ledger:Imbalance/@debit", "equals", "500.00").passed(), "document prefixes work in XPath");
        assertTrue(check(r, "xmlBody", "count(//soap:Fault)", "equals", "1").passed());
        String defaultNs = "<Order xmlns=\"urn:orders\"><Id>7</Id></Order>";
        ResponseView d = new ResponseView(200, 1, 1, List.of(), Map.of(), defaultNs);
        assertTrue(check(d, "xmlBody", "/d:Order/d:Id", "equals", "7").passed(), "the default namespace is d");
        assertTrue(check(d, "xmlBody", "//*[local-name()='Id']", "equals", "7").passed());
        ResponseView notXml = new ResponseView(200, 1, 1, List.of(), Map.of(), "<html><body>oops</body>");
        assertTrue(check(notXml, "xmlBody", "//body", "equals", "x").message().startsWith("The body is not well-formed XML"));
    }

    @Test
    void xxeIsRefused() {
        String evil = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>";
        ResponseView r = new ResponseView(200, 1, 1, List.of(), Map.of(), evil);
        CheckEvaluator.CheckResult result = check(r, "xmlBody", "/x", "equals", "");
        assertFalse(result.passed());
        assertTrue(result.message().contains("not well-formed") || result.message().contains("DOCTYPE"), result.message());
    }

    @Test
    void bodiesThatAreNotJsonExplainThemselves() {
        ResponseView html = new ResponseView(502, 1, 1, List.of(), Map.of(), "<html>Bad Gateway</html>");
        assertEquals("The body is not valid JSON", check(html, "jsonBody", "$.id", "equals", "1").message());
        assertTrue(check(html, "body", "", "contains", "Bad Gateway").passed());
        ResponseView binary = new ResponseView(200, 1, 1, List.of(), Map.of(), null);
        assertEquals("The body is binary, not JSON", check(binary, "jsonBody", "$.id", "equals", "1").message());
    }

    @Test
    void disabledChecksAreSkipped() {
        assertTrue(CheckEvaluator.evaluate(List.of(new Check("x", false, "status", "", "equals", "999")), JSON_RESPONSE, null).isEmpty());
    }

    @Test
    void captures() {
        List<CheckEvaluator.CaptureResult> results = CheckEvaluator.capture(List.of(
                new Capture("1", true, "jsonBody", "$.id", "chargeId", "environment"),
                new Capture("2", true, "header", "Location", "chargeUrl", "collection"),
                new Capture("3", true, "body", "\"amount\":(\\d+)", "amount", "local"),
                new Capture("4", true, "jsonBody", "$.items[0]", "firstItem", null),
                new Capture("5", true, "jsonBody", "$.nope", "nope", "global"),
                new Capture("6", true, "status", "", "code", "local")), JSON_RESPONSE);
        assertEquals("ch_3Pq9", results.get(0).value());
        assertEquals("/v1/charges/ch_3Pq9", results.get(1).value());
        assertEquals("collection", results.get(1).scope());
        assertEquals("4999", results.get(2).value());
        assertEquals("{\"sku\":\"X\",\"qty\":2}", results.get(3).value());
        assertEquals("environment", results.get(3).scope());
        assertNull(results.get(4).value());
        assertEquals("JSON $.nope was not found", results.get(4).message());
        assertEquals("201", results.get(5).value());
    }
}
