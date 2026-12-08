package io.github.b077as.endpointstudio.http.body;

import io.airlift.compress.zstd.ZstdOutputStream;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BodyDecodingTest {

    private static final String TEXT = "Grüße aus Endpoint Studio! ".repeat(20);
    /** brotli of TEXT, made with Node's zlib.brotliCompressSync (Java has no brotli encoder). */
    private static final String BROTLI = "G0MCSCwSeM7UOUX1zx6YD4K1HCY7SpCyuvrkraKwDnGTm5OELERZcY5Vko+L3fhwAA==";

    private static byte[] gzip(byte[] in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(in);
        }
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] in, boolean raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream d = new DeflaterOutputStream(out, new Deflater(Deflater.DEFAULT_COMPRESSION, raw))) {
            d.write(in);
        }
        return out.toByteArray();
    }

    private static byte[] zstd(byte[] in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZstdOutputStream z = new ZstdOutputStream(out)) {
            z.write(in);
        }
        return out.toByteArray();
    }

    private static String decodeText(byte[] raw, String... encodings) throws IOException {
        ContentDecoder.Result r = ContentDecoder.decode(BodyStore.of(raw), ContentDecoder.parse(List.of(encodings)), 1 << 20);
        assertNull(r.warning(), r.warning());
        return new String(r.body().bytes(), StandardCharsets.UTF_8);
    }

    @Test
    void everySupportedEncodingDecodes() throws IOException {
        byte[] plain = TEXT.getBytes(StandardCharsets.UTF_8);
        assertEquals(TEXT, decodeText(gzip(plain), "gzip"));
        assertEquals(TEXT, decodeText(gzip(plain), "x-gzip"));
        assertEquals(TEXT, decodeText(deflate(plain, false), "deflate"));
        assertEquals(TEXT, decodeText(deflate(plain, true), "deflate"), "raw deflate without the zlib wrapper");
        assertEquals(TEXT, decodeText(Base64.getDecoder().decode(BROTLI), "br"));
        assertEquals(TEXT, decodeText(zstd(plain), "zstd"));
    }

    @Test
    void stackedEncodingsAreUndoneInReverseOrder() throws IOException {
        byte[] plain = TEXT.getBytes(StandardCharsets.UTF_8);
        byte[] twice = zstd(gzip(plain)); // gzip applied first, then zstd
        assertEquals(TEXT, decodeText(twice, "gzip, zstd"));
        assertEquals(TEXT, decodeText(twice, "gzip", "identity", "zstd"));
    }

    @Test
    void aLyingContentEncodingKeepsTheRawBody() throws IOException {
        BodyStore raw = BodyStore.of("not gzip at all".getBytes(StandardCharsets.UTF_8));
        ContentDecoder.Result r = ContentDecoder.decode(raw, List.of("gzip"), 1024);
        assertSame(raw, r.body());
        assertNotNull(r.warning());
        assertTrue(r.warning().contains("could not be decoded"), r.warning());
        ContentDecoder.Result unknown = ContentDecoder.decode(raw, List.of("compress"), 1024);
        assertTrue(unknown.warning().contains("compress"));
    }

    @Test
    void contentTypeParsing() {
        MediaType t = MediaType.parse("Multipart/Form-Data; Boundary=\"a;b\"; charset=UTF-8");
        assertEquals("multipart/form-data", t.essence());
        assertEquals("a;b", t.param("boundary"));
        assertEquals("UTF-8", t.param("charset"));
        assertTrue(MediaType.parse("application/problem+json").isJson());
        assertTrue(MediaType.parse("application/soap+xml; action=x").isXml());
        assertTrue(MediaType.parse("application/javascript").isText());
        assertFalse(MediaType.parse("image/png").isText());
        assertTrue(MediaType.parse("image/svg+xml").isText());
    }

    @Test
    void charsetDetectionOrder() {
        byte[] latin = "café".getBytes(Charset.forName("windows-1252"));
        assertEquals("windows-1252", Charsets.detect(MediaType.parse("text/plain; charset=ISO-8859-1"), latin).charset().name());
        assertEquals(StandardCharsets.UTF_8, Charsets.detect(MediaType.parse("application/json"), latin).charset(), "JSON is UTF-8 by rule");
        byte[] xml = "<?xml version='1.0' encoding='Shift_JIS'?><a/>".getBytes(StandardCharsets.US_ASCII);
        assertEquals("Shift_JIS", Charsets.detect(MediaType.parse("text/xml"), xml).charset().name());
        byte[] html = "<html><head><meta charset=\"windows-1251\">".getBytes(StandardCharsets.US_ASCII);
        assertEquals("windows-1251", Charsets.detect(MediaType.parse("text/html"), html).charset().name());
        assertEquals("windows-1252", Charsets.detect(MediaType.parse("text/plain"), latin).charset().name(), "invalid UTF-8 → 1252");
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'h', 'i'};
        Charsets.Detected d = Charsets.detect(null, bom);
        assertEquals(StandardCharsets.UTF_8, d.charset());
        assertEquals("hi", Charsets.decode(bom, d));
        byte[] utf16 = {(byte) 0xFF, (byte) 0xFE, 'h', 0, 'i', 0};
        assertEquals("hi", Charsets.decode(utf16, Charsets.detect(MediaType.parse("text/plain"), utf16)));
    }

    @Test
    void utf8ValidationToleratesACutOffEnding() {
        byte[] euro = "a€".getBytes(StandardCharsets.UTF_8); // 61 E2 82 AC
        assertTrue(Charsets.isValidUtf8(euro));
        assertTrue(Charsets.isValidUtf8(java.util.Arrays.copyOf(euro, 3)), "a prefix may end inside a character");
        assertFalse(Charsets.isValidUtf8(new byte[] {(byte) 0xC3, 'a'}));
        assertTrue(Charsets.looksLikeText("{\"a\":1}\n".getBytes()));
        assertFalse(Charsets.looksLikeText(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 1}));
    }

    @Test
    void bodyStoreSpillsToDiskAndReadsRanges() throws IOException {
        try (BodyStore store = new BodyStore(10)) {
            store.write("0123456789ABCDEF".getBytes(StandardCharsets.US_ASCII));
            store.finish();
            assertTrue(store.onDisk());
            assertEquals(16, store.size());
            assertArrayEquals("ABC".getBytes(), store.range(10, 3));
            assertArrayEquals("EF".getBytes(), store.range(14, 10));
            assertEquals(0, store.range(99, 3).length);
        }
    }
}
