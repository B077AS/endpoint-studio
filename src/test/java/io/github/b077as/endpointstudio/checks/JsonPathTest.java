package io.github.b077as.endpointstudio.checks;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonPathTest {

    /** Goessner's bookstore. */
    private static final JsonElement STORE = JsonParser.parseString("""
            { "store": {
                "book": [
                  { "category": "reference", "author": "Nigel Rees", "title": "Sayings of the Century", "price": 8.95 },
                  { "category": "fiction", "author": "Evelyn Waugh", "title": "Sword of Honour", "price": 12.99 },
                  { "category": "fiction", "author": "Herman Melville", "title": "Moby Dick", "isbn": "0-553-21311-3", "price": 8.99 },
                  { "category": "fiction", "author": "J. R. R. Tolkien", "title": "The Lord of the Rings", "isbn": "0-395-19395-8", "price": 22.99 }
                ],
                "bicycle": { "color": "red", "price": 399 }
              },
              "odd key": { "with.dot": 1 },
              "nil": null
            }""");

    private static List<String> eval(String path) {
        return JsonPath.compile(path).evaluate(STORE).stream().map(JsonPath::text).toList();
    }

    @Test
    void basics() {
        assertEquals(List.of("Nigel Rees"), eval("$.store.book[0].author"));
        assertEquals(List.of("Nigel Rees"), eval("store.book[0].author"), "the leading $ is optional");
        assertEquals(List.of("J. R. R. Tolkien"), eval("$.store.book[-1].author"));
        assertEquals(List.of("1"), eval("$['odd key']['with.dot']"));
        assertEquals(List.of("1"), eval("$[\"odd key\"][\"with.dot\"]"));
        assertEquals(List.of("null"), eval("$.nil"));
        assertEquals(List.of(), eval("$.missing.deeper"));
        assertEquals(List.of("4"), eval("$.store.book.length"));
    }

    @Test
    void wildcardsDescentUnionsAndSlices() {
        assertEquals(List.of("Nigel Rees", "Evelyn Waugh", "Herman Melville", "J. R. R. Tolkien"), eval("$.store.book[*].author"));
        assertEquals(List.of("Nigel Rees", "Evelyn Waugh", "Herman Melville", "J. R. R. Tolkien"), eval("$..author"));
        assertEquals(5, eval("$.store..price").size());
        assertEquals(List.of("Sayings of the Century", "Moby Dick"), eval("$.store.book[0,2].title"));
        assertEquals(List.of("Sword of Honour", "Moby Dick"), eval("$.store.book[1:3].title"));
        assertEquals(List.of("Sayings of the Century", "Moby Dick"), eval("$.store.book[::2].title"));
        assertEquals(List.of("The Lord of the Rings", "Moby Dick"), eval("$.store.book[-1:-3:-1].title"));
        assertEquals(List.of("The Lord of the Rings"), eval("$.store.book[-1:].title"));
        assertEquals(2, eval("$.store.*").size());
    }

    @Test
    void filters() {
        assertEquals(List.of("Sayings of the Century", "Moby Dick"), eval("$.store.book[?(@.price < 10)].title"));
        assertEquals(List.of("Moby Dick", "The Lord of the Rings"), eval("$..book[?(@.isbn)].title"));
        assertEquals(List.of("Sayings of the Century", "Sword of Honour"), eval("$..book[?(!@.isbn)].title"));
        assertEquals(List.of("Moby Dick"), eval("$..book[?(@.category == 'fiction' && @.price < 10)].title"));
        assertEquals(List.of("Sayings of the Century", "The Lord of the Rings"),
                eval("$..book[?(@.price > 20 || @.category == \"reference\")].title"));
        assertEquals(List.of("Herman Melville"), eval("$..book[?(@.author =~ 'Mel.*')].author"));
        assertEquals(List.of("Herman Melville"), eval("$..book[?(@.author =~ /melville/i)].author"));
        assertEquals(List.of("Sword of Honour"), eval("$..book[?@.price == 12.99].title"), "RFC 9535 filters need no parentheses");
        assertEquals(List.of("Sayings of the Century"), eval("$..book[?(@.title.length() > 21)].title"));
        assertEquals(List.of("Sword of Honour"), eval("$..book[?(@.price == $.store.book[1].price)].title"), "$ inside a filter is the root");
        assertEquals(4, eval("$..book[?(@.price >= 8.95)]").size());
        assertEquals(List.of(), eval("$..book[?(@.price < 'x')]"), "mixed types never match");
    }

    @Test
    void invalidPathsHaveMessages() {
        assertThrows(JsonPath.PathException.class, () -> JsonPath.compile("$.store.book[?(@.price < ]"));
        assertThrows(JsonPath.PathException.class, () -> JsonPath.compile("$.store.book['unclosed]"));
        assertThrows(JsonPath.PathException.class, () -> JsonPath.compile("$.store.book[abc]"));
    }

    @Test
    void helpers() {
        assertTrue(JsonPath.compile("$.a[0].b").isSingular());
        assertFalse(JsonPath.compile("$..b").isSingular());
        assertEquals("array", JsonPath.typeOf(JsonParser.parseString("[1]")));
        assertEquals("number", JsonPath.typeOf(JsonParser.parseString("1.5")));
        assertEquals("{\"a\":1}", JsonPath.text(JsonParser.parseString("{\"a\":1}")));
        assertEquals(List.of("{\"a\":1}"), JsonPath.compile("$").evaluate(JsonParser.parseString("{\"a\":1}")).stream().map(JsonPath::text).toList());
    }
}
