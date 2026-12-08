package io.github.b077as.endpointstudio.http.body;

import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BodyEncoderTest {

    private static String text(BodyEncoder.Encoded e) throws IOException {
        try (InputStream in = e.source().open()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void rawModesImplyTheirContentType() throws IOException {
        BodyEncoder.Encoded json = BodyEncoder.encode(Body.raw("json", "{\"a\":\"é\"}"));
        assertEquals("application/json", json.contentType());
        assertEquals("{\"a\":\"é\"}", text(json));
        assertEquals(10, json.source().length(), "UTF-8 bytes, not characters");
        assertEquals("application/xml", BodyEncoder.encode(Body.raw("xml", "<a/>")).contentType());
        assertEquals("text/plain", BodyEncoder.encode(Body.raw("text", "x")).contentType());
        Body custom = new Body("json", "{}", "application/vnd.api+json", null, null, null, null, null);
        assertEquals("application/vnd.api+json", BodyEncoder.encode(custom).contentType());
        assertNull(BodyEncoder.encode(Body.NONE).source());
    }

    @Test
    void textIsSentExactlyLineEndingsIncluded() throws IOException {
        assertEquals("a\nb\r\nc", text(BodyEncoder.encode(Body.raw("text", "a\nb\r\nc"))));
    }

    @Test
    void urlEncodedForms() throws IOException {
        List<KeyValue> fields = List.of(KeyValue.of("name", "Ana Ferreira"), KeyValue.of("tags[]", "a&b"),
                new KeyValue("skip", "x", false, null), KeyValue.of("", ""), KeyValue.of("emoji", "✓"));
        Body plus = new Body("form", "", null, fields, null, null, null, null);
        assertEquals("name=Ana+Ferreira&tags%5B%5D=a%26b&emoji=%E2%9C%93", text(BodyEncoder.encode(plus)));
        Body percent = new Body("form", "", null, fields, null, null, null, false);
        assertTrue(text(BodyEncoder.encode(percent)).startsWith("name=Ana%20Ferreira"));
        assertEquals("application/x-www-form-urlencoded", BodyEncoder.encode(plus).contentType());
    }

    @Test
    void multipartWithTextAndFilesAndUnicodeNames(@TempDir Path dir) throws IOException {
        Path png = dir.resolve("Grüße.png");
        Files.write(png, new byte[] {1, 2, 3});
        Path txt = dir.resolve("notes.txt");
        Files.writeString(txt, "hello");
        List<MultipartPart> parts = List.of(
                new MultipartPart("title", "text", "Hi \"there\"", null, null, null, true, null),
                new MultipartPart("meta", "text", "{\"x\":1}", null, "application/json", null, true, null),
                new MultipartPart("files", "file", "", List.of(new FileRef(png.toString(), null), new FileRef(txt.toString(), null)),
                        null, null, true, null),
                new MultipartPart("off", "text", "nope", null, null, null, false, null));
        BodyEncoder.Encoded e = BodyEncoder.encode(new Body("multipart", "", null, null, parts, null, null, null), "BOUND");
        assertEquals("multipart/form-data; boundary=BOUND", e.contentType());
        String expected = "--BOUND\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\nHi \"there\"\r\n"
                + "--BOUND\r\nContent-Disposition: form-data; name=\"meta\"\r\nContent-Type: application/json\r\n\r\n{\"x\":1}\r\n"
                + "--BOUND\r\nContent-Disposition: form-data; name=\"files\"; filename=\"Gru_e.png\"; filename*=UTF-8''Gr%C3%BC%C3%9Fe.png\r\n"
                + "Content-Type: image/png\r\n\r\n\u0001\u0002\u0003\r\n"
                + "--BOUND\r\nContent-Disposition: form-data; name=\"files\"; filename=\"notes.txt\"\r\nContent-Type: text/plain\r\n\r\nhello\r\n"
                + "--BOUND--\r\n";
        assertEquals(expected, text(e));
        assertEquals(expected.getBytes(StandardCharsets.UTF_8).length, e.source().length(), "the length is known before sending");
        assertTrue(e.preview().contains("<file notes.txt, 5 bytes>"));
    }

    @Test
    void aPartNameWithQuotesIsEscaped() throws IOException {
        List<MultipartPart> parts = List.of(new MultipartPart("a\"b", "text", "v", null, null, null, true, null));
        assertTrue(text(BodyEncoder.encode(new Body("multipart", "", null, null, parts, null, null, null), "B"))
                .contains("name=\"a%22b\""));
    }

    @Test
    void binaryFilesAndMissingFiles(@TempDir Path dir) throws IOException {
        Path pdf = dir.resolve("doc.pdf");
        Files.write(pdf, new byte[] {'%', 'P', 'D', 'F'});
        BodyEncoder.Encoded e = BodyEncoder.encode(new Body("binary", "", null, null, null, new FileRef(pdf.toString(), null), null, null));
        assertEquals("application/pdf", e.contentType());
        assertEquals(4, e.source().length());
        BodyEncoder.BodyException missing = assertThrows(BodyEncoder.BodyException.class, () -> BodyEncoder.encode(
                new Body("binary", "", null, null, null, new FileRef(dir.resolve("gone.bin").toString(), null), null, null)));
        assertTrue(missing.getMessage().contains("no longer exists"), missing.getMessage());
    }

    @Test
    void graphqlBodies() throws IOException {
        Body ok = new Body("graphql", "", null, null, null, null, new Body.Graphql("query Q($id: ID!) { user(id: $id) { name } }",
                "{\"id\": \"7\"}", "Q"), null);
        assertEquals("{\"query\":\"query Q($id: ID!) { user(id: $id) { name } }\",\"variables\":{\"id\":\"7\"},\"operationName\":\"Q\"}",
                text(BodyEncoder.encode(ok)));
        Body bad = new Body("graphql", "", null, null, null, null, new Body.Graphql("{ a }", "{nope", null), null);
        assertThrows(BodyEncoder.BodyException.class, () -> BodyEncoder.encode(bad));
    }

    @Test
    void mimeTypes() {
        assertEquals("image/jpeg", MimeTypes.forFileName("PHOTO.JPG"));
        assertEquals("application/octet-stream", MimeTypes.forFileName("archive.unknownext"));
        assertEquals("application/octet-stream", MimeTypes.forFileName("noext"));
        assertEquals("json", MimeTypes.extensionFor(MediaType.parse("application/hal+json")));
        assertEquals("png", MimeTypes.extensionFor(MediaType.parse("image/png")));
    }
}
