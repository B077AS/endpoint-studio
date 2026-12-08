package io.github.b077as.endpointstudio.model;

import java.util.List;

/**
 * A saved request (the {@code data} of an item with kind {@code request}). HTTP and SOAP share it: a SOAP request has {@code soap}
 * set, its envelope in {@code body.text} and its method is always POST. New protocols add their own optional part here.
 *
 * @param url      as typed, without the query (the query lives in {@code params}); may contain variables and {@code :path} variables
 */
public record RequestSpec(Integer v, String method, String url, List<KeyValue> params, List<KeyValue> pathVars, List<KeyValue> headers,
                          Body body, Auth auth, RequestSettings settings, List<Check> checks, List<Capture> captures, Scripts scripts,
                          String description, SoapSpec soap, WsSecurity wsSecurity) {

    public static final int VERSION = 1;

    public RequestSpec {
        v = v == null ? VERSION : v;
        method = method == null || method.isBlank() ? "GET" : method.strip();
        url = url == null ? "" : url;
        params = params == null ? List.of() : List.copyOf(params);
        pathVars = pathVars == null ? List.of() : List.copyOf(pathVars);
        headers = headers == null ? List.of() : List.copyOf(headers);
        body = body == null ? Body.NONE : body;
        auth = auth == null ? Auth.INHERIT : auth;
        settings = settings == null ? RequestSettings.DEFAULTS : settings;
        checks = checks == null ? List.of() : List.copyOf(checks);
        captures = captures == null ? List.of() : List.copyOf(captures);
        scripts = scripts == null ? Scripts.NONE : scripts;
        description = description == null ? "" : description;
    }

    public static RequestSpec http(String method, String url) {
        return new RequestSpec(VERSION, method, url, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public RequestSpec withUrl(String newUrl, List<KeyValue> newParams) {
        return new RequestSpec(v, method, newUrl, newParams, pathVars, headers, body, auth, settings, checks, captures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withHeaders(List<KeyValue> newHeaders) {
        return new RequestSpec(v, method, url, params, pathVars, newHeaders, body, auth, settings, checks, captures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withBody(Body newBody) {
        return new RequestSpec(v, method, url, params, pathVars, headers, newBody, auth, settings, checks, captures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withAuth(Auth newAuth) {
        return new RequestSpec(v, method, url, params, pathVars, headers, body, newAuth, settings, checks, captures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withMethod(String newMethod) {
        return new RequestSpec(v, newMethod, url, params, pathVars, headers, body, auth, settings, checks, captures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withSettings(RequestSettings newSettings) {
        return new RequestSpec(v, method, url, params, pathVars, headers, body, auth, newSettings, checks, captures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withChecks(List<Check> newChecks, List<Capture> newCaptures) {
        return new RequestSpec(v, method, url, params, pathVars, headers, body, auth, settings, newChecks, newCaptures, scripts,
                description, soap, wsSecurity);
    }

    public RequestSpec withSoap(SoapSpec newSoap, WsSecurity newWsSecurity) {
        return new RequestSpec(v, method, url, params, pathVars, headers, body, auth, settings, checks, captures, scripts,
                description, newSoap, newWsSecurity);
    }

    public boolean isSoap() {
        return soap != null;
    }
}
