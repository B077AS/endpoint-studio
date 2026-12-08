package io.github.b077as.endpointstudio;

/**
 * The page shown with {@code loadHtml} when the app's own interface cannot be: it failed to load or keeps crashing. Self-contained, in the
 * Graphite or Paper colours, because nothing of the real page is available.
 */
final class ErrorPage {

    private ErrorPage() {}

    static String html(boolean dark, String title, String text, String retryUrl) {
        String background = dark ? "#161616" : "#ffffff";
        String foreground = dark ? "#ededed" : "#1c1917";
        String muted = dark ? "#a3a3a3" : "#57534e";
        String retry = retryUrl == null ? "" : "<p><a href=\"" + escape(retryUrl) + "\">Try again</a></p>";
        return """
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Endpoint Studio</title><style>
                html,body{height:100%%;margin:0}
                body{display:grid;place-content:center;text-align:center;padding:0 24px;background:%s;color:%s;
                font:13px/1.5 system-ui,'Segoe UI','Noto Sans',sans-serif}
                h1{font-size:17px;font-weight:600;margin:0 0 8px}
                p{margin:4px 0;color:%s;max-width:560px;overflow-wrap:anywhere}
                a{color:%s}
                </style></head><body><h1>%s</h1><p>%s</p>%s</body></html>
                """.formatted(background, foreground, muted, foreground, escape(title), escape(text), retry);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
