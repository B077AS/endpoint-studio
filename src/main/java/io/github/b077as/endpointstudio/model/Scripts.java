package io.github.b077as.endpointstudio.model;

/** JavaScript run before the request and after the response (in the page's sandboxed worker). */
public record Scripts(String pre, String post) {

    public static final Scripts NONE = new Scripts("", "");

    public Scripts {
        pre = pre == null ? "" : pre;
        post = post == null ? "" : post;
    }
}
