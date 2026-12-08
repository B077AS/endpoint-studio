package io.github.b077as.endpointstudio.model;

/**
 * An assertion from the check builder.
 *
 * @param source   status, time, size, header, cookie, jsonBody, xmlBody, body, jsonSchema, soapFault
 * @param path     the header/cookie name, JSONPath, XPath, or empty
 * @param op       equals, notEquals, contains, notContains, matches, lt, lte, gt, gte, between, exists, notExists, empty, notEmpty,
 *                 typeIs, lengthIs, in
 * @param expected the expected value (variables allowed); for between "a..b", for in a comma-separated list
 */
public record Check(String id, Boolean enabled, String source, String path, String op, String expected) {

    public boolean isEnabled() {
        return enabled == null || enabled;
    }
}
