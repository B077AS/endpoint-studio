package io.github.b077as.endpointstudio.http.body;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.http.wire.BodySource;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a (variable-resolved) {@link Body} into bytes to send and the Content-Type its mode implies. Files are not read here: they
 * become streams opened while sending, so a 2 GB upload never sits in memory.
 */
public final class BodyEncoder {

    private BodyEncoder() {}

    /** A body that cannot be built; the message is for the user. */
    public static final class BodyException extends IllegalArgumentException {
        public BodyException(String message) {
            super(message);
        }
    }

    /**
     * @param source      null for no body
     * @param contentType the implied Content-Type, or null when the mode implies none
     * @param preview     a short text of what is sent for files and multipart (the "what was sent" view), or null to show the bytes
     */
    public record Encoded(BodySource source, String contentType, String preview) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String BOUNDARY_CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    public static Encoded encode(Body body) {
        return encode(body, newBoundary());
    }

    /** With a fixed boundary (tests). */
    public static Encoded encode(Body body, String boundary) {
        String override = body.contentType() == null || body.contentType().isBlank() ? null : body.contentType().strip();
        return switch (body.mode()) {
            case "none" -> new Encoded(null, null, null);
            case "json" -> text(body.text(), override, "application/json");
            case "xml" -> text(body.text(), override, "application/xml");
            case "text" -> text(body.text(), override, "text/plain");
            case "html" -> text(body.text(), override, "text/html");
            case "javascript" -> text(body.text(), override, "application/javascript");
            case "form" -> form(body.form(), body.spaceAsPlus(), override);
            case "multipart" -> multipart(body.multipart(), boundary, override);
            case "binary" -> binary(body.file(), override);
            case "graphql" -> graphql(body.graphql(), override);
            default -> throw new BodyException("Unknown body type \"" + body.mode() + "\"");
        };
    }

    private static Encoded text(String text, String override, String implied) {
        return new Encoded(BodySource.ofBytes(text.getBytes(StandardCharsets.UTF_8)), override != null ? override : implied, null);
    }

    private static Encoded form(List<KeyValue> fields, boolean spaceAsPlus, String override) {
        StringBuilder sb = new StringBuilder();
        for (KeyValue kv : fields) {
            if (!kv.isEnabled() || kv.isBlank()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(UrlEncoder.form(kv.key(), spaceAsPlus)).append('=').append(UrlEncoder.form(kv.value(), spaceAsPlus));
        }
        return new Encoded(BodySource.ofBytes(sb.toString().getBytes(StandardCharsets.US_ASCII)),
                override != null ? override : "application/x-www-form-urlencoded", null);
    }

    private static Encoded binary(FileRef file, String override) {
        if (file == null || file.path() == null || file.path().isBlank()) {
            return new Encoded(BodySource.EMPTY, override != null ? override : "application/octet-stream", "(no file selected)");
        }
        Path path = Path.of(file.path());
        try {
            BodySource source = BodySource.ofFile(path);
            String name = path.getFileName().toString();
            return new Encoded(source, override != null ? override : MimeTypes.forFileName(name),
                    "<file " + name + ", " + source.length() + " bytes>");
        } catch (IOException e) {
            throw new BodyException("The file " + file.path() + " cannot be read: " + (Files.exists(path) ? e.getMessage() : "it no longer exists"));
        }
    }

    private static Encoded graphql(Body.Graphql graphql, String override) {
        JsonObject json = new JsonObject();
        json.addProperty("query", graphql == null || graphql.query() == null ? "" : graphql.query());
        String variables = graphql == null || graphql.variables() == null ? "" : graphql.variables().strip();
        if (!variables.isEmpty()) {
            try {
                JsonElement parsed = JsonParser.parseString(variables);
                if (!parsed.isJsonObject() && !parsed.isJsonNull()) {
                    throw new BodyException("GraphQL variables must be a JSON object");
                }
                json.add("variables", parsed);
            } catch (JsonSyntaxException e) {
                throw new BodyException("The GraphQL variables are not valid JSON: " + e.getMessage());
            }
        }
        if (graphql != null && graphql.operationName() != null && !graphql.operationName().isBlank()) {
            json.addProperty("operationName", graphql.operationName().strip());
        }
        return new Encoded(BodySource.ofBytes(json.toString().getBytes(StandardCharsets.UTF_8)),
                override != null ? override : "application/json", null);
    }

    // ------------------------------------------------------------------------------------------------------------ multipart

    static String newBoundary() {
        StringBuilder sb = new StringBuilder("----EndpointStudio");
        for (int i = 0; i < 24; i++) {
            sb.append(BOUNDARY_CHARS.charAt(RANDOM.nextInt(BOUNDARY_CHARS.length())));
        }
        return sb.toString();
    }

    private static Encoded multipart(List<MultipartPart> parts, String boundary, String override) {
        List<BodySource> sources = new ArrayList<>();
        StringBuilder preview = new StringBuilder();
        String dash = "--" + boundary;
        for (MultipartPart part : parts) {
            if (!part.isEnabled() || (part.key().isBlank() && part.value().isBlank() && part.files().isEmpty())) {
                continue;
            }
            if (part.isFile()) {
                if (part.files().isEmpty()) {
                    // an empty file field, as browsers send for <input type=file> with nothing chosen
                    String head = dash + "\r\nContent-Disposition: form-data; name=\"" + quote(part.key()) + "\"; filename=\"\"\r\n"
                            + "Content-Type: application/octet-stream\r\n\r\n";
                    sources.add(ascii(head));
                    sources.add(ascii("\r\n"));
                    preview.append(head).append("\r\n");
                    continue;
                }
                for (FileRef file : part.files()) {
                    Path path = Path.of(file.path());
                    BodySource content;
                    try {
                        content = BodySource.ofFile(path);
                    } catch (IOException e) {
                        throw new BodyException("The file " + file.path() + " for part \"" + part.key() + "\" cannot be read: "
                                + (Files.exists(path) ? e.getMessage() : "it no longer exists"));
                    }
                    String fileName = part.fileName() != null && !part.fileName().isBlank() ? part.fileName() : path.getFileName().toString();
                    String type = part.contentType() != null && !part.contentType().isBlank() ? part.contentType() : MimeTypes.forFileName(fileName);
                    String head = dash + "\r\nContent-Disposition: form-data; name=\"" + quote(part.key()) + "\"" + filename(fileName)
                            + "\r\nContent-Type: " + type + "\r\n\r\n";
                    sources.add(utf8(head));
                    sources.add(content);
                    sources.add(ascii("\r\n"));
                    preview.append(head).append("<file ").append(fileName).append(", ").append(content.length()).append(" bytes>\r\n");
                }
            } else {
                if (part.value().contains(dash)) {
                    throw new BodyException("The value of part \"" + part.key() + "\" contains the multipart boundary; send again to get a new one");
                }
                StringBuilder head = new StringBuilder(dash).append("\r\nContent-Disposition: form-data; name=\"").append(quote(part.key())).append('"');
                if (part.contentType() != null && !part.contentType().isBlank()) {
                    head.append("\r\nContent-Type: ").append(part.contentType().strip());
                }
                head.append("\r\n\r\n");
                sources.add(utf8(head + part.value() + "\r\n"));
                preview.append(head).append(part.value()).append("\r\n");
            }
        }
        sources.add(ascii(dash + "--\r\n"));
        preview.append(dash).append("--\r\n");
        String type = override != null ? override : "multipart/form-data; boundary=" + boundary;
        return new Encoded(BodySource.concat(sources), type, preview.toString());
    }

    /** Part names are quoted strings: the HTML standard escapes {@code "} and line breaks as percent sequences. */
    private static String quote(String name) {
        return name.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
    }

    /** A plain filename for every server, plus an RFC 5987 {@code filename*} when the name is not plain ASCII. */
    private static String filename(String name) {
        boolean ascii = name.chars().allMatch(c -> c >= 0x20 && c < 0x7F);
        if (ascii) {
            return "; filename=\"" + quote(name) + "\"";
        }
        String fallback = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^\\x20-\\x7E]", "_");
        return "; filename=\"" + quote(fallback) + "\"; filename*=UTF-8''" + UrlEncoder.strict(name);
    }

    private static BodySource ascii(String s) {
        return BodySource.ofBytes(s.getBytes(StandardCharsets.US_ASCII));
    }

    private static BodySource utf8(String s) {
        return BodySource.ofBytes(s.getBytes(StandardCharsets.UTF_8));
    }
}
