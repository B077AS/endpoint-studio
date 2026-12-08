package io.github.b077as.endpointstudio.transfer;

import io.github.b077as.endpointstudio.http.url.UrlEncoder;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;
import io.github.b077as.endpointstudio.model.RequestSettings;
import io.github.b077as.endpointstudio.model.RequestSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a curl command into a request. Understands the quoting of bash (single, double, $'…' and backslash), Windows cmd (^ and "") and
 * PowerShell (backtick line continuations), as copied from browsers' "Copy as cURL" and from documentation, and the options people
 * actually use: -X, -H, -d and its variants, --data-urlencode, -F, -u, -b, -A, -e, -G, -I, -k, -L, --max-redirs, -m, --connect-timeout,
 * --http2, --json, --oauth2-bearer, --digest, --url.
 */
public final class CurlParser {

    private CurlParser() {}

    /** The request and a name derived from it, plus notes about options that were ignored. */
    public record Result(RequestSpec request, String name, List<String> warnings) {}

    public static boolean looksLikeCurl(String text) {
        return text != null && text.stripLeading().toLowerCase(Locale.ROOT).matches("^curl(\\.exe)?\\s[\\s\\S]*");
    }

    public static Result parse(String command) {
        List<String> args = tokenize(command);
        if (args.isEmpty() || !args.getFirst().toLowerCase(Locale.ROOT).matches("curl(\\.exe)?")) {
            throw new IllegalArgumentException("This is not a curl command");
        }
        String method = null;
        String url = null;
        List<KeyValue> headers = new ArrayList<>();
        List<String> data = new ArrayList<>();
        boolean dataIsFile = false;
        String dataFile = null;
        List<MultipartPart> form = new ArrayList<>();
        Auth auth = Auth.INHERIT;
        boolean get = false;
        boolean head = false;
        boolean digest = false;
        String user = null;
        Boolean verifyTls = null;
        Boolean follow = null;
        Integer maxRedirects = null;
        Integer timeout = null;
        String httpVersion = null;
        boolean json = false;
        List<String> warnings = new ArrayList<>();

        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            String value = null;
            // --opt=value and -Xvalue forms
            if (a.startsWith("--") && a.contains("=")) {
                value = a.substring(a.indexOf('=') + 1);
                a = a.substring(0, a.indexOf('='));
            }
            switch (a) {
                case "-X", "--request" -> method = value != null ? value : next(args, ++i, a);
                case "-H", "--header" -> {
                    String h = value != null ? value : next(args, ++i, a);
                    int colon = h.indexOf(':');
                    if (colon > 0) {
                        headers.add(KeyValue.of(h.substring(0, colon).strip(), h.substring(colon + 1).strip()));
                    } else if (h.endsWith(";")) {
                        headers.add(KeyValue.of(h.substring(0, h.length() - 1).strip(), "")); // curl's way to send an empty header
                    }
                }
                case "-d", "--data", "--data-ascii", "--data-raw", "--data-binary" -> {
                    String d = value != null ? value : next(args, ++i, a);
                    if (d.startsWith("@") && !a.equals("--data-raw")) {
                        dataIsFile = true;
                        dataFile = d.substring(1);
                    } else {
                        data.add(a.equals("--data-binary") || a.equals("--data-raw") ? d : d.replace("\r", "").replace("\n", ""));
                    }
                }
                case "--data-urlencode" -> {
                    String d = value != null ? value : next(args, ++i, a);
                    int eq = d.indexOf('=');
                    data.add(eq < 0 ? UrlEncoder.form(d, true) : d.substring(0, eq) + "=" + UrlEncoder.form(d.substring(eq + 1), true));
                }
                case "--json" -> {
                    data.add(value != null ? value : next(args, ++i, a));
                    json = true;
                }
                case "-F", "--form", "--form-string" -> {
                    String f = value != null ? value : next(args, ++i, a);
                    form.add(formPart(f, a.equals("--form-string")));
                }
                case "-u", "--user" -> user = value != null ? value : next(args, ++i, a);
                case "--digest" -> digest = true;
                case "--basic" -> { }
                case "--oauth2-bearer" -> auth = new Auth("bearer", Map.of("token", value != null ? value : next(args, ++i, a)));
                case "-b", "--cookie" -> {
                    String c = value != null ? value : next(args, ++i, a);
                    if (c.contains("=")) {
                        headers.add(KeyValue.of("Cookie", c));
                    } else {
                        warnings.add("The cookie file " + c + " was not read");
                    }
                }
                case "-A", "--user-agent" -> headers.add(KeyValue.of("User-Agent", value != null ? value : next(args, ++i, a)));
                case "-e", "--referer" -> headers.add(KeyValue.of("Referer", value != null ? value : next(args, ++i, a)));
                case "-G", "--get" -> get = true;
                case "-I", "--head" -> head = true;
                case "-k", "--insecure" -> verifyTls = false;
                case "-L", "--location" -> follow = true;
                case "--max-redirs" -> maxRedirects = parseInt(value != null ? value : next(args, ++i, a));
                case "-m", "--max-time" -> timeout = (int) (parseDouble(value != null ? value : next(args, ++i, a)) * 1000);
                case "--connect-timeout" -> next(args, ++i, a);
                case "--http2", "--http2-prior-knowledge" -> httpVersion = "2";
                case "--http1.1", "--http1.0" -> httpVersion = "1.1";
                case "--url" -> url = value != null ? value : next(args, ++i, a);
                case "--compressed", "-s", "--silent", "-S", "--show-error", "-v", "--verbose", "-i", "--include", "-f", "--fail",
                     "--fail-with-body", "-#", "--progress-bar", "-N", "--no-buffer", "--path-as-is", "-g", "--globoff" -> { }
                case "-o", "--output", "-w", "--write-out", "--retry", "--limit-rate", "-T", "--upload-file", "-c", "--cookie-jar",
                     "--resolve", "--cacert", "--cert", "--key", "-E" -> {
                    String v = value != null ? value : next(args, ++i, a);
                    if (a.equals("-T") || a.equals("--upload-file")) {
                        dataIsFile = true;
                        dataFile = v;
                        if (method == null) {
                            method = "PUT";
                        }
                    } else if (!a.equals("-o") && !a.equals("--output") && !a.equals("-w") && !a.equals("--write-out")) {
                        warnings.add("The option " + a + " " + v + " was not imported");
                    }
                }
                case "-x", "--proxy" -> warnings.add("The proxy " + (value != null ? value : next(args, ++i, a)) + " was not imported; set it in Settings → Network");
                default -> {
                    if (a.startsWith("-") && a.length() > 1 && !a.startsWith("--") && a.length() > 2) {
                        // combined short options like -sSL or -XPOST
                        String flag = a.substring(0, 2);
                        String rest = a.substring(2);
                        switch (flag) {
                            case "-X" -> method = rest;
                            case "-H" -> {
                                int colon = rest.indexOf(':');
                                if (colon > 0) {
                                    headers.add(KeyValue.of(rest.substring(0, colon).strip(), rest.substring(colon + 1).strip()));
                                }
                            }
                            case "-d" -> data.add(rest);
                            case "-u" -> user = rest;
                            default -> {
                                for (char c : rest.toCharArray()) {
                                    if (c == 'k') {
                                        verifyTls = false;
                                    } else if (c == 'L') {
                                        follow = true;
                                    } else if (c == 'I') {
                                        head = true;
                                    } else if (c == 'G') {
                                        get = true;
                                    }
                                }
                                if (flag.equals("-k")) {
                                    verifyTls = false;
                                } else if (flag.equals("-L")) {
                                    follow = true;
                                }
                            }
                        }
                    } else if (a.startsWith("-")) {
                        warnings.add("The option " + a + " was not recognised");
                    } else if (url == null) {
                        url = a;
                    }
                }
            }
        }
        if (url == null) {
            throw new IllegalArgumentException("The curl command has no URL");
        }
        if (user != null) {
            int colon = user.indexOf(':');
            String u = colon < 0 ? user : user.substring(0, colon);
            String p = colon < 0 ? "" : user.substring(colon + 1);
            auth = new Auth(digest ? "digest" : "basic", Map.of("username", u, "password", p));
        }

        Body body = Body.NONE;
        String contentType = headers.stream().filter(h -> h.key().equalsIgnoreCase("Content-Type")).map(KeyValue::value).findFirst().orElse(null);
        List<KeyValue> query = new ArrayList<>();
        if (get && !data.isEmpty()) {
            for (String d : data) {
                for (String pair : d.split("&")) {
                    int eq = pair.indexOf('=');
                    query.add(eq < 0 ? KeyValue.of(pair, "") : KeyValue.of(pair.substring(0, eq), pair.substring(eq + 1)));
                }
            }
            data.clear();
        }
        if (!form.isEmpty()) {
            body = new Body("multipart", "", null, null, form, null, null, null);
        } else if (dataIsFile) {
            body = new Body("binary", "", null, null, null, new FileRef(dataFile, null), null, null);
        } else if (!data.isEmpty()) {
            String joined = String.join("&", data);
            String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
            if (json || type.contains("json")) {
                body = Body.raw("json", joined);
                if (json && contentType == null) {
                    headers.add(KeyValue.of("Content-Type", "application/json"));
                    headers.add(KeyValue.of("Accept", "application/json"));
                }
            } else if (type.contains("xml")) {
                body = Body.raw("xml", joined);
            } else if (type.isEmpty() || type.contains("x-www-form-urlencoded")) {
                List<KeyValue> fields = new ArrayList<>();
                boolean parseable = true;
                for (String pair : joined.split("&")) {
                    if (pair.isEmpty()) {
                        continue;
                    }
                    int eq = pair.indexOf('=');
                    if (eq <= 0 && !pair.matches("[\\w.%-]+")) {
                        parseable = false;
                        break;
                    }
                    fields.add(eq < 0 ? KeyValue.of(UrlEncoder.decode(pair, true), "")
                            : KeyValue.of(UrlEncoder.decode(pair.substring(0, eq), true), UrlEncoder.decode(pair.substring(eq + 1), true)));
                }
                body = parseable && !joined.strip().startsWith("{") && !joined.strip().startsWith("[")
                        ? new Body("form", "", null, fields, null, null, null, null)
                        : new Body(joined.strip().startsWith("{") || joined.strip().startsWith("[") ? "json" : "text", joined,
                                type.isEmpty() ? "application/x-www-form-urlencoded" : null, null, null, null, null, null);
            } else {
                body = Body.raw("text", joined);
            }
        }
        // the body type sets Content-Type itself; drop the header when it matches what the mode implies
        if (body.mode().equals("multipart")) {
            headers.removeIf(h -> h.key().equalsIgnoreCase("Content-Type") && h.value().toLowerCase(Locale.ROOT).startsWith("multipart/form-data"));
        }
        if (method == null) {
            method = head ? "HEAD" : (!body.mode().equals("none") ? "POST" : "GET");
        }

        UrlParts parts;
        try {
            parts = UrlParts.parse(url);
        } catch (UrlParts.BadUrlException e) {
            parts = null;
        }
        String base = url;
        List<KeyValue> params = new ArrayList<>();
        int q = url.indexOf('?');
        if (q >= 0) {
            base = url.substring(0, q);
            String rest = url.substring(q + 1);
            int hash = rest.indexOf('#');
            if (hash >= 0) {
                rest = rest.substring(0, hash);
            }
            for (UrlParts.QueryParam p : UrlParts.parseQuery(rest)) {
                params.add(KeyValue.of(p.key(), p.value()));
            }
        }
        params.addAll(query);
        RequestSettings settings = new RequestSettings(timeout, follow, maxRedirects, verifyTls, httpVersion, null, null, null, null, null);
        RequestSpec spec = new RequestSpec(RequestSpec.VERSION, method.toUpperCase(Locale.ROOT).equals(method) ? method : method, base, params,
                null, headers, body, auth, settings, null, null, null, null, null, null);
        String name = parts == null ? "Imported request" : method.toUpperCase(Locale.ROOT) + " " + lastSegment(parts.path(), parts.host());
        return new Result(spec, name, warnings);
    }

    private static MultipartPart formPart(String spec, boolean literal) {
        int eq = spec.indexOf('=');
        String key = eq < 0 ? spec : spec.substring(0, eq);
        String rest = eq < 0 ? "" : spec.substring(eq + 1);
        if (!literal && (rest.startsWith("@") || rest.startsWith("<"))) {
            String[] bits = rest.substring(1).split(";");
            String path = unquote(bits[0]);
            String type = null;
            String filename = null;
            for (int i = 1; i < bits.length; i++) {
                String b = bits[i].strip();
                if (b.startsWith("type=")) {
                    type = b.substring(5);
                } else if (b.startsWith("filename=")) {
                    filename = unquote(b.substring(9));
                }
            }
            return new MultipartPart(key, "file", "", List.of(new FileRef(path, null)), type, filename, true, null);
        }
        String type = null;
        if (!literal) {
            int semi = rest.indexOf(";type=");
            if (semi >= 0) {
                type = rest.substring(semi + 6);
                rest = rest.substring(0, semi);
            }
        }
        return new MultipartPart(key, "text", unquote(rest), null, type, null, true, null);
    }

    private static String unquote(String s) {
        String t = s.strip();
        return t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"") ? t.substring(1, t.length() - 1) : t;
    }

    private static String lastSegment(String path, String host) {
        String[] parts = path.split("/");
        for (int i = parts.length - 1; i >= 0; i--) {
            if (!parts[i].isBlank()) {
                return UrlEncoder.decode(parts[i], false);
            }
        }
        return host;
    }

    private static String next(List<String> args, int i, String option) {
        if (i >= args.size()) {
            throw new IllegalArgumentException("The option " + option + " needs a value");
        }
        return args.get(i);
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static double parseDouble(String s) {
        try {
            return Double.parseDouble(s.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------------------------------------------------ shell words

    /**
     * Splits a command line into words. Handles bash quoting and escapes, $'…' strings, line continuations with \ (bash), ^ (cmd) and `
     * (PowerShell), and cmd's ^-escapes outside quotes.
     */
    static List<String> tokenize(String command) {
        String s = command.replace("\r\n", "\n");
        boolean cmd = s.contains("^\n") || s.matches("(?s).*\\s\\^\"[^\"]*.*");
        List<String> out = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean inWord = false;
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if ((c == '\\' || c == '^' || c == '`') && i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                i += 2; // a line continuation
                continue;
            }
            if (Character.isWhitespace(c)) {
                if (inWord) {
                    out.add(word.toString());
                    word.setLength(0);
                    inWord = false;
                }
                i++;
                continue;
            }
            inWord = true;
            if (c == '\'' ) {
                int end = s.indexOf('\'', i + 1);
                if (end < 0) {
                    end = s.length();
                }
                word.append(s, i + 1, end);
                i = end + 1;
            } else if (c == '$' && i + 1 < s.length() && s.charAt(i + 1) == '\'') {
                i += 2;
                while (i < s.length() && s.charAt(i) != '\'') {
                    char d = s.charAt(i);
                    if (d == '\\' && i + 1 < s.length()) {
                        char e = s.charAt(i + 1);
                        word.append(switch (e) {
                            case 'n' -> '\n';
                            case 't' -> '\t';
                            case 'r' -> '\r';
                            case '0' -> '\0';
                            default -> e;
                        });
                        i += 2;
                    } else {
                        word.append(d);
                        i++;
                    }
                }
                i++;
            } else if (c == '"') {
                i++;
                while (i < s.length() && s.charAt(i) != '"') {
                    char d = s.charAt(i);
                    if (d == '\\' && i + 1 < s.length() && "\"\\$`\n".indexOf(s.charAt(i + 1)) >= 0 && !cmd) {
                        if (s.charAt(i + 1) != '\n') {
                            word.append(s.charAt(i + 1));
                        }
                        i += 2;
                    } else if (cmd && d == '^' && i + 1 < s.length()) {
                        word.append(s.charAt(i + 1));
                        i += 2;
                    } else if (cmd && d == '"' ) {
                        break;
                    } else {
                        word.append(d);
                        i++;
                    }
                }
                // cmd writes a literal quote as "" inside quotes
                if (cmd && i + 1 < s.length() && s.charAt(i + 1) == '"') {
                    word.append('"');
                    i += 1;
                    continue;
                }
                i++;
            } else if (c == '\\' && i + 1 < s.length() && !cmd) {
                word.append(s.charAt(i + 1));
                i += 2;
            } else if (c == '^' && cmd && i + 1 < s.length()) {
                word.append(s.charAt(i + 1));
                i += 2;
            } else {
                word.append(c);
                i++;
            }
        }
        if (inWord) {
            out.add(word.toString());
        }
        return out;
    }
}
