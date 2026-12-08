package io.github.b077as.endpointstudio.http.body;

import java.util.Locale;
import java.util.Map;

/**
 * Content types for file extensions, for binary bodies and multipart file parts. A fixed table rather than
 * {@code Files.probeContentType}, which answers differently (or not at all) on Windows and Linux.
 */
public final class MimeTypes {

    private MimeTypes() {}

    private static final Map<String, String> BY_EXTENSION = Map.ofEntries(
            Map.entry("json", "application/json"), Map.entry("xml", "application/xml"), Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"), Map.entry("tsv", "text/tab-separated-values"), Map.entry("html", "text/html"),
            Map.entry("htm", "text/html"), Map.entry("css", "text/css"), Map.entry("js", "text/javascript"),
            Map.entry("mjs", "text/javascript"), Map.entry("md", "text/markdown"), Map.entry("yaml", "application/yaml"),
            Map.entry("yml", "application/yaml"), Map.entry("pdf", "application/pdf"), Map.entry("zip", "application/zip"),
            Map.entry("gz", "application/gzip"), Map.entry("tar", "application/x-tar"), Map.entry("7z", "application/x-7z-compressed"),
            Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"), Map.entry("svg", "image/svg+xml"), Map.entry("ico", "image/x-icon"),
            Map.entry("bmp", "image/bmp"), Map.entry("tif", "image/tiff"), Map.entry("tiff", "image/tiff"), Map.entry("avif", "image/avif"),
            Map.entry("heic", "image/heic"), Map.entry("mp3", "audio/mpeg"), Map.entry("wav", "audio/wav"), Map.entry("ogg", "audio/ogg"),
            Map.entry("flac", "audio/flac"), Map.entry("mp4", "video/mp4"), Map.entry("webm", "video/webm"), Map.entry("mov", "video/quicktime"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("wsdl", "application/xml"), Map.entry("xsd", "application/xml"), Map.entry("graphql", "application/graphql"),
            Map.entry("proto", "text/plain"), Map.entry("wasm", "application/wasm"), Map.entry("woff2", "font/woff2"),
            Map.entry("ttf", "font/ttf"), Map.entry("otf", "font/otf"), Map.entry("bin", "application/octet-stream"));

    /** The content type for a file name, application/octet-stream when unknown. */
    public static String forFileName(String fileName) {
        if (fileName == null) {
            return "application/octet-stream";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "application/octet-stream";
        }
        return BY_EXTENSION.getOrDefault(fileName.substring(dot + 1).toLowerCase(Locale.ROOT), "application/octet-stream");
    }

    /** A file extension for a content type, for "Save as" suggestions, or "bin". */
    public static String extensionFor(MediaType type) {
        if (type == null) {
            return "bin";
        }
        if (type.isJson()) {
            return "json";
        }
        if (type.isHtml()) {
            return "html";
        }
        if (type.isXml()) {
            return "xml";
        }
        String essence = type.essence();
        for (Map.Entry<String, String> e : BY_EXTENSION.entrySet()) {
            if (e.getValue().equals(essence) && !e.getKey().equals("htm") && !e.getKey().equals("jpeg") && !e.getKey().equals("yml")) {
                return e.getKey();
            }
        }
        return type.type().equals("text") ? "txt" : "bin";
    }
}
