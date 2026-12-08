package io.github.b077as.endpointstudio.model;

/**
 * Per-request overrides of the defaults in Settings → Requests. Null means "use the default".
 *
 * @param httpVersion     "1.1" or "2"
 * @param encodeUrl       encode illegal characters in the URL (see UrlEncoder); false sends it byte for byte
 * @param cookieJar       send matching cookies from the jar and store received ones
 * @param keepMethodOnRedirect keep POST on 301/302 instead of switching to GET (browsers switch)
 * @param forwardAuthOnRedirect keep the Authorization header when a redirect goes to another host
 * @param autoHeaders     turn individual automatic headers off: comma-separated names (e.g. "User-Agent,Accept")
 */
public record RequestSettings(Integer timeoutMs, Boolean followRedirects, Integer maxRedirects, Boolean verifyTls, String httpVersion,
                              Boolean encodeUrl, Boolean cookieJar, Boolean keepMethodOnRedirect, Boolean forwardAuthOnRedirect,
                              String autoHeaders) {

    public static final RequestSettings DEFAULTS = new RequestSettings(null, null, null, null, null, null, null, null, null, null);
}
