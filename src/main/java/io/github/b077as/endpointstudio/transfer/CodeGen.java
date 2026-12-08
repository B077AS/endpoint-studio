package io.github.b077as.endpointstudio.transfer;

import io.github.b077as.endpointstudio.http.PreparedRequest;
import io.github.b077as.endpointstudio.http.wire.Header;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.MultipartPart;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Code for a request in other tools and languages, from the fully prepared request (variables resolved, auth applied). Headers that
 * every client adds by itself (Host, Connection, Content-Length, Accept-Encoding, our User-Agent) are left out; everything else is as
 * Endpoint Studio would send it. Each target uses its own quoting rules (bash single quotes, cmd double quotes and ^, PowerShell…).
 */
public final class CodeGen {

    private CodeGen() {}

    public record Language(String id, String label) {}

    public static final List<Language> LANGUAGES = List.of(
            new Language("curl", "cURL (bash)"), new Language("curl-cmd", "cURL (Windows cmd)"), new Language("powershell", "PowerShell"),
            new Language("wget", "wget"), new Language("httpie", "HTTPie"), new Language("fetch", "JavaScript fetch"),
            new Language("axios", "JavaScript axios"), new Language("python", "Python requests"), new Language("java", "Java HttpClient"),
            new Language("okhttp", "Java OkHttp"), new Language("csharp", "C# HttpClient"), new Language("go", "Go net/http"),
            new Language("php", "PHP cURL"), new Language("ruby", "Ruby Net::HTTP"), new Language("rust", "Rust reqwest"),
            new Language("http", "Raw HTTP"));

    private static final Set<String> SKIP = Set.of("host", "connection", "content-length", "accept-encoding");

    /** What generators work with: the request plus the body as the user described it (for multipart and files). */
    private record Model(String method, String url, List<Header> headers, String bodyText, Body body) {

        boolean multipart() {
            return body.mode().equals("multipart");
        }

        boolean binary() {
            return body.mode().equals("binary") && body.file() != null;
        }

        boolean hasBody() {
            return bodyText != null || multipart() || binary();
        }
    }

    /** @param resolvedBody the request's body after variables were resolved (multipart parts and files are taken from it) */
    public static String generate(String language, PreparedRequest r, Body resolvedBody) {
        List<Header> headers = new ArrayList<>();
        for (Header h : r.headers) {
            String n = h.name().toLowerCase(Locale.ROOT);
            if (SKIP.contains(n) || (n.equals("user-agent") && h.value().startsWith("EndpointStudio"))) {
                continue;
            }
            if (n.equals("content-type") && resolvedBody.mode().equals("multipart") && h.value().startsWith("multipart/form-data; boundary=----EndpointStudio")) {
                continue; // every client writes its own boundary
            }
            headers.add(h);
        }
        String text = null;
        if (!resolvedBody.mode().equals("multipart") && !resolvedBody.mode().equals("binary") && r.body != null) {
            try {
                byte[] bytes = r.body.bytesIfSmall(4 * 1024 * 1024);
                if (bytes != null && bytes.length > 0) {
                    text = new String(bytes, StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                text = null;
            }
        }
        Model m = new Model(r.method, r.fullUrl(), headers, text, resolvedBody);
        return switch (language) {
            case "curl" -> curl(m, false);
            case "curl-cmd" -> curl(m, true);
            case "powershell" -> powershell(m);
            case "wget" -> wget(m);
            case "httpie" -> httpie(m);
            case "fetch" -> fetch(m);
            case "axios" -> axios(m);
            case "python" -> python(m);
            case "java" -> java(m);
            case "okhttp" -> okhttp(m);
            case "csharp" -> csharp(m);
            case "go" -> go(m);
            case "php" -> php(m);
            case "ruby" -> ruby(m);
            case "rust" -> rust(m);
            case "http" -> raw(r, text, resolvedBody);
            default -> throw new IllegalArgumentException("Unknown language " + language);
        };
    }

    // ------------------------------------------------------------------------------------------------------------ shells

    private static String sh(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String cmd(String s) {
        return "\"" + s.replace("\"", "\"\"").replace("%", "%%") + "\"";
    }

    private static String curl(Model m, boolean windows) {
        String nl = windows ? " ^\n  " : " \\\n  ";
        StringBuilder sb = new StringBuilder("curl");
        boolean implied = (m.method().equals("GET") && !m.hasBody()) || (m.method().equals("POST") && m.hasBody());
        if (!implied) {
            sb.append(" -X ").append(m.method());
        }
        sb.append(' ').append(windows ? cmd(m.url()) : sh(m.url()));
        for (Header h : m.headers()) {
            String v = h.name() + ": " + h.value();
            sb.append(nl).append("-H ").append(windows ? cmd(v) : sh(v));
        }
        if (m.multipart()) {
            for (MultipartPart p : m.body().multipart()) {
                if (p.isFile()) {
                    for (FileRef f : p.files()) {
                        String v = p.key() + "=@" + f.path() + (p.contentType() != null ? ";type=" + p.contentType() : "");
                        sb.append(nl).append("-F ").append(windows ? cmd(v) : sh(v));
                    }
                } else {
                    String v = p.key() + "=" + p.value();
                    sb.append(nl).append("--form-string ").append(windows ? cmd(v) : sh(v));
                }
            }
        } else if (m.binary()) {
            String v = "@" + m.body().file().path();
            sb.append(nl).append("--data-binary ").append(windows ? cmd(v) : sh(v));
        } else if (m.bodyText() != null) {
            sb.append(nl).append("--data-raw ").append(windows ? cmd(m.bodyText().replace("\r\n", "\n").replace("\n", "\\n")) : sh(m.bodyText()));
        }
        return sb.toString();
    }

    private static String ps(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    private static String powershell(Model m) {
        StringBuilder sb = new StringBuilder("$headers = @{\n");
        for (Header h : m.headers()) {
            if (!h.is("Content-Type")) {
                sb.append("    ").append(ps(h.name())).append(" = ").append(ps(h.value())).append('\n');
            }
        }
        sb.append("}\n");
        String type = Header.first(m.headers(), "Content-Type").orElse(null);
        sb.append("$response = Invoke-WebRequest -Uri ").append(ps(m.url())).append(" -Method ").append(m.method()).append(" -Headers $headers");
        if (type != null) {
            sb.append(" -ContentType ").append(ps(type));
        }
        if (m.multipart()) {
            sb.append(" -Form @{");
            for (MultipartPart p : m.body().multipart()) {
                sb.append("\n    ").append(ps(p.key())).append(" = ").append(p.isFile() && !p.files().isEmpty() ? "Get-Item " + ps(p.files().getFirst().path()) : ps(p.value()));
            }
            sb.append("\n}");
        } else if (m.binary()) {
            sb.append(" -InFile ").append(ps(m.body().file().path()));
        } else if (m.bodyText() != null) {
            sb.append(" -Body ").append(ps(m.bodyText()));
        }
        sb.append("\n$response.Content");
        return sb.toString();
    }

    private static String wget(Model m) {
        StringBuilder sb = new StringBuilder("wget --quiet --output-document=- --method=").append(m.method());
        for (Header h : m.headers()) {
            sb.append(" \\\n  --header=").append(sh(h.name() + ": " + h.value()));
        }
        if (m.binary()) {
            sb.append(" \\\n  --body-file=").append(sh(m.body().file().path()));
        } else if (m.bodyText() != null) {
            sb.append(" \\\n  --body-data=").append(sh(m.bodyText()));
        } else if (m.multipart()) {
            sb.append(" \\\n  # wget cannot build multipart bodies; use curl -F instead");
        }
        sb.append(" \\\n  ").append(sh(m.url()));
        return sb.toString();
    }

    private static String httpie(Model m) {
        StringBuilder sb = new StringBuilder();
        if (m.bodyText() != null) {
            sb.append("printf %s ").append(sh(m.bodyText())).append(" | ");
        }
        sb.append("http ");
        if (m.multipart()) {
            sb.append("--multipart ");
        }
        sb.append(m.method()).append(' ').append(sh(m.url()));
        for (Header h : m.headers()) {
            sb.append(" \\\n  ").append(sh(h.name() + ":" + h.value()));
        }
        if (m.multipart()) {
            for (MultipartPart p : m.body().multipart()) {
                sb.append(" \\\n  ").append(sh(p.key() + (p.isFile() && !p.files().isEmpty() ? "@" + p.files().getFirst().path() : "=" + p.value())));
            }
        } else if (m.binary()) {
            sb.append(" \\\n  < ").append(sh(m.body().file().path()));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------------------------ languages

    /** A string literal for C-like languages (JSON rules: JavaScript, Java, C#, Go, Rust, PHP double-quoted needs $ too). */
    private static String str(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String fetch(Model m) {
        StringBuilder sb = new StringBuilder();
        if (m.multipart()) {
            sb.append("const body = new FormData();\n");
            for (MultipartPart p : m.body().multipart()) {
                sb.append("body.append(").append(str(p.key())).append(", ")
                        .append(p.isFile() ? "fileInput.files[0] /* " + fileNames(p) + " */" : str(p.value())).append(");\n");
            }
            sb.append('\n');
        }
        sb.append("const response = await fetch(").append(str(m.url())).append(", {\n");
        sb.append("  method: ").append(str(m.method())).append(",\n");
        if (!m.headers().isEmpty()) {
            sb.append("  headers: {\n");
            for (Header h : m.headers()) {
                sb.append("    ").append(str(h.name())).append(": ").append(str(h.value())).append(",\n");
            }
            sb.append("  },\n");
        }
        if (m.multipart()) {
            sb.append("  body,\n");
        } else if (m.bodyText() != null) {
            sb.append("  body: ").append(str(m.bodyText())).append(",\n");
        } else if (m.binary()) {
            sb.append("  body: fileInput.files[0], // ").append(m.body().file().path()).append('\n');
        }
        sb.append("});\nconsole.log(response.status, await response.text());");
        return sb.toString();
    }

    private static String axios(Model m) {
        StringBuilder sb = new StringBuilder("import axios from 'axios';\n\n");
        sb.append("const response = await axios.request({\n");
        sb.append("  method: ").append(str(m.method().toLowerCase(Locale.ROOT))).append(",\n");
        sb.append("  url: ").append(str(m.url())).append(",\n");
        if (!m.headers().isEmpty()) {
            sb.append("  headers: {\n");
            for (Header h : m.headers()) {
                sb.append("    ").append(str(h.name())).append(": ").append(str(h.value())).append(",\n");
            }
            sb.append("  },\n");
        }
        if (m.bodyText() != null) {
            sb.append("  data: ").append(str(m.bodyText())).append(",\n");
        }
        sb.append("  responseType: 'text',\n});\nconsole.log(response.status, response.data);");
        return sb.toString();
    }

    private static String py(String s) {
        return str(s);
    }

    private static String python(Model m) {
        StringBuilder sb = new StringBuilder("import requests\n\n");
        sb.append("url = ").append(py(m.url())).append("\n");
        if (!m.headers().isEmpty()) {
            sb.append("headers = {\n");
            for (Header h : m.headers()) {
                sb.append("    ").append(py(h.name())).append(": ").append(py(h.value())).append(",\n");
            }
            sb.append("}\n");
        }
        String extra = "";
        if (m.multipart()) {
            sb.append("files = {\n");
            for (MultipartPart p : m.body().multipart()) {
                if (p.isFile() && !p.files().isEmpty()) {
                    sb.append("    ").append(py(p.key())).append(": open(").append(py(p.files().getFirst().path())).append(", \"rb\"),\n");
                }
            }
            sb.append("}\ndata = {\n");
            for (MultipartPart p : m.body().multipart()) {
                if (!p.isFile()) {
                    sb.append("    ").append(py(p.key())).append(": ").append(py(p.value())).append(",\n");
                }
            }
            sb.append("}\n");
            extra = ", files=files, data=data";
        } else if (m.binary()) {
            sb.append("data = open(").append(py(m.body().file().path())).append(", \"rb\")\n");
            extra = ", data=data";
        } else if (m.bodyText() != null) {
            sb.append("data = ").append(py(m.bodyText())).append("\n");
            extra = ", data=data.encode(\"utf-8\")";
        }
        sb.append("\nresponse = requests.request(").append(py(m.method())).append(", url").append(m.headers().isEmpty() ? "" : ", headers=headers")
                .append(extra).append(")\nprint(response.status_code)\nprint(response.text)");
        return sb.toString();
    }

    private static String java(Model m) {
        StringBuilder sb = new StringBuilder("import java.net.URI;\nimport java.net.http.HttpClient;\nimport java.net.http.HttpRequest;\nimport java.net.http.HttpResponse;\n\n");
        sb.append("HttpClient client = HttpClient.newHttpClient();\n");
        sb.append("HttpRequest request = HttpRequest.newBuilder()\n");
        sb.append("        .uri(URI.create(").append(str(m.url())).append("))\n");
        for (Header h : m.headers()) {
            sb.append("        .header(").append(str(h.name())).append(", ").append(str(h.value())).append(")\n");
        }
        String publisher = m.bodyText() != null ? "HttpRequest.BodyPublishers.ofString(" + str(m.bodyText()) + ")"
                : m.binary() ? "HttpRequest.BodyPublishers.ofFile(java.nio.file.Path.of(" + str(m.body().file().path()) + "))"
                : "HttpRequest.BodyPublishers.noBody()";
        if (m.multipart()) {
            sb.append("        // multipart bodies need a library or a hand-built body in java.net.http\n");
        }
        sb.append("        .method(").append(str(m.method())).append(", ").append(publisher).append(")\n");
        sb.append("        .build();\n");
        sb.append("HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());\n");
        sb.append("System.out.println(response.statusCode() + \" \" + response.body());");
        return sb.toString();
    }

    private static String okhttp(Model m) {
        StringBuilder sb = new StringBuilder("OkHttpClient client = new OkHttpClient();\n\n");
        String type = Header.first(m.headers(), "Content-Type").orElse("text/plain");
        if (m.multipart()) {
            sb.append("RequestBody body = new MultipartBody.Builder().setType(MultipartBody.FORM)\n");
            for (MultipartPart p : m.body().multipart()) {
                if (p.isFile() && !p.files().isEmpty()) {
                    String path = p.files().getFirst().path();
                    sb.append("        .addFormDataPart(").append(str(p.key())).append(", ").append(str(java.nio.file.Path.of(path).getFileName().toString()))
                            .append(", RequestBody.create(new java.io.File(").append(str(path)).append("), MediaType.parse(")
                            .append(str(p.contentType() == null ? "application/octet-stream" : p.contentType())).append(")))\n");
                } else {
                    sb.append("        .addFormDataPart(").append(str(p.key())).append(", ").append(str(p.value())).append(")\n");
                }
            }
            sb.append("        .build();\n");
        } else if (m.bodyText() != null) {
            sb.append("RequestBody body = RequestBody.create(").append(str(m.bodyText())).append(", MediaType.parse(").append(str(type)).append("));\n");
        } else if (m.binary()) {
            sb.append("RequestBody body = RequestBody.create(new java.io.File(").append(str(m.body().file().path())).append("), MediaType.parse(")
                    .append(str(type)).append("));\n");
        } else {
            sb.append("RequestBody body = ").append(m.method().equals("GET") || m.method().equals("HEAD") ? "null" : "RequestBody.create(new byte[0])")
                    .append(";\n");
        }
        sb.append("Request request = new Request.Builder()\n        .url(").append(str(m.url())).append(")\n");
        sb.append("        .method(").append(str(m.method())).append(", body)\n");
        for (Header h : m.headers()) {
            sb.append("        .addHeader(").append(str(h.name())).append(", ").append(str(h.value())).append(")\n");
        }
        sb.append("        .build();\n");
        sb.append("try (Response response = client.newCall(request).execute()) {\n    System.out.println(response.code() + \" \" + response.body().string());\n}");
        if (m.bodyText() != null && (m.method().equals("GET") || m.method().equals("HEAD"))) {
            sb.append("\n// note: OkHttp refuses a body on GET and HEAD");
        }
        return sb.toString();
    }

    private static String csharp(Model m) {
        StringBuilder sb = new StringBuilder("using var client = new HttpClient();\n");
        sb.append("var request = new HttpRequestMessage(new HttpMethod(").append(str(m.method())).append("), ").append(str(m.url())).append(");\n");
        String type = null;
        for (Header h : m.headers()) {
            if (h.is("Content-Type")) {
                type = h.value();
                continue;
            }
            sb.append("request.Headers.TryAddWithoutValidation(").append(str(h.name())).append(", ").append(str(h.value())).append(");\n");
        }
        if (m.multipart()) {
            sb.append("var content = new MultipartFormDataContent();\n");
            for (MultipartPart p : m.body().multipart()) {
                if (p.isFile() && !p.files().isEmpty()) {
                    String path = p.files().getFirst().path();
                    sb.append("content.Add(new StreamContent(File.OpenRead(").append(str(path)).append(")), ").append(str(p.key())).append(", ")
                            .append(str(java.nio.file.Path.of(path).getFileName().toString())).append(");\n");
                } else {
                    sb.append("content.Add(new StringContent(").append(str(p.value())).append("), ").append(str(p.key())).append(");\n");
                }
            }
            sb.append("request.Content = content;\n");
        } else if (m.bodyText() != null) {
            sb.append("request.Content = new StringContent(").append(str(m.bodyText())).append(");\n");
            if (type != null) {
                sb.append("request.Content.Headers.ContentType = System.Net.Http.Headers.MediaTypeHeaderValue.Parse(").append(str(type)).append(");\n");
            }
        } else if (m.binary()) {
            sb.append("request.Content = new StreamContent(File.OpenRead(").append(str(m.body().file().path())).append("));\n");
        }
        sb.append("var response = await client.SendAsync(request);\n");
        sb.append("Console.WriteLine($\"{(int)response.StatusCode} {await response.Content.ReadAsStringAsync()}\");");
        return sb.toString();
    }

    private static String go(Model m) {
        StringBuilder sb = new StringBuilder("package main\n\nimport (\n\t\"fmt\"\n\t\"io\"\n\t\"net/http\"\n");
        if (m.bodyText() != null) {
            sb.append("\t\"strings\"\n");
        }
        if (m.binary()) {
            sb.append("\t\"os\"\n");
        }
        sb.append(")\n\nfunc main() {\n");
        String body = "nil";
        if (m.bodyText() != null) {
            body = "strings.NewReader(" + str(m.bodyText()) + ")";
        } else if (m.binary()) {
            sb.append("\tfile, _ := os.Open(").append(str(m.body().file().path())).append(")\n\tdefer file.Close()\n");
            body = "file";
        }
        sb.append("\treq, err := http.NewRequest(").append(str(m.method())).append(", ").append(str(m.url())).append(", ").append(body).append(")\n");
        sb.append("\tif err != nil {\n\t\tpanic(err)\n\t}\n");
        for (Header h : m.headers()) {
            sb.append("\treq.Header.Add(").append(str(h.name())).append(", ").append(str(h.value())).append(")\n");
        }
        sb.append("\tres, err := http.DefaultClient.Do(req)\n\tif err != nil {\n\t\tpanic(err)\n\t}\n\tdefer res.Body.Close()\n");
        sb.append("\tdata, _ := io.ReadAll(res.Body)\n\tfmt.Println(res.StatusCode, string(data))\n}");
        return sb.toString();
    }

    private static String php(Model m) {
        StringBuilder sb = new StringBuilder("<?php\n$curl = curl_init();\ncurl_setopt_array($curl, [\n");
        sb.append("    CURLOPT_URL => ").append(phpStr(m.url())).append(",\n");
        sb.append("    CURLOPT_RETURNTRANSFER => true,\n");
        sb.append("    CURLOPT_CUSTOMREQUEST => ").append(phpStr(m.method())).append(",\n");
        if (m.bodyText() != null) {
            sb.append("    CURLOPT_POSTFIELDS => ").append(phpStr(m.bodyText())).append(",\n");
        } else if (m.multipart()) {
            sb.append("    CURLOPT_POSTFIELDS => [\n");
            for (MultipartPart p : m.body().multipart()) {
                sb.append("        ").append(phpStr(p.key())).append(" => ").append(p.isFile() && !p.files().isEmpty()
                        ? "new CURLFile(" + phpStr(p.files().getFirst().path()) + ")" : phpStr(p.value())).append(",\n");
            }
            sb.append("    ],\n");
        }
        if (!m.headers().isEmpty()) {
            sb.append("    CURLOPT_HTTPHEADER => [\n");
            for (Header h : m.headers()) {
                sb.append("        ").append(phpStr(h.name() + ": " + h.value())).append(",\n");
            }
            sb.append("    ],\n");
        }
        sb.append("]);\n$response = curl_exec($curl);\necho curl_getinfo($curl, CURLINFO_HTTP_CODE) . \"\\n\" . $response;\ncurl_close($curl);");
        return sb.toString();
    }

    private static String phpStr(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    private static String ruby(Model m) {
        StringBuilder sb = new StringBuilder("require 'net/http'\nrequire 'uri'\n\n");
        sb.append("uri = URI(").append(str(m.url())).append(")\n");
        sb.append("request = Net::HTTPGenericRequest.new(").append(str(m.method())).append(", ").append(m.hasBody()).append(", true, uri.request_uri)\n");
        for (Header h : m.headers()) {
            sb.append("request[").append(str(h.name())).append("] = ").append(str(h.value())).append('\n');
        }
        if (m.bodyText() != null) {
            sb.append("request.body = ").append(str(m.bodyText())).append('\n');
        } else if (m.binary()) {
            sb.append("request.body = File.binread(").append(str(m.body().file().path())).append(")\n");
        }
        sb.append("response = Net::HTTP.start(uri.hostname, uri.port, use_ssl: uri.scheme == 'https') { |http| http.request(request) }\n");
        sb.append("puts response.code, response.body");
        return sb.toString();
    }

    private static String rust(Model m) {
        StringBuilder sb = new StringBuilder("// Cargo.toml: reqwest = { version = \"0.12\", features = [\"blocking\"] }\n");
        sb.append("fn main() -> Result<(), Box<dyn std::error::Error>> {\n");
        sb.append("    let client = reqwest::blocking::Client::new();\n");
        sb.append("    let response = client\n        .request(reqwest::Method::from_bytes(b").append(str(m.method())).append(")?, ").append(str(m.url())).append(")\n");
        for (Header h : m.headers()) {
            sb.append("        .header(").append(str(h.name())).append(", ").append(str(h.value())).append(")\n");
        }
        if (m.bodyText() != null) {
            sb.append("        .body(").append(str(m.bodyText())).append(")\n");
        } else if (m.binary()) {
            sb.append("        .body(std::fs::read(").append(str(m.body().file().path())).append(")?)\n");
        }
        sb.append("        .send()?;\n");
        sb.append("    println!(\"{} {}\", response.status(), response.text()?);\n    Ok(())\n}");
        return sb.toString();
    }

    private static String raw(PreparedRequest r, String text, Body body) {
        StringBuilder sb = new StringBuilder(r.method).append(' ').append(r.target()).append(" HTTP/1.1\n");
        for (Header h : r.headers) {
            sb.append(h.name()).append(": ").append(h.value()).append('\n');
        }
        sb.append('\n');
        if (r.bodyPreview != null) {
            sb.append(r.bodyPreview.replace("\r\n", "\n"));
        } else if (text != null) {
            sb.append(text);
        } else if (body.mode().equals("binary") && body.file() != null) {
            sb.append("<contents of ").append(body.file().path()).append('>');
        }
        return sb.toString();
    }

    private static String fileNames(MultipartPart p) {
        List<String> names = new ArrayList<>();
        p.files().forEach(f -> names.add(f.path()));
        return String.join(", ", names);
    }
}
