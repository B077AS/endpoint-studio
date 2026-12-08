package io.github.b077as.endpointstudio;

import io.github.b077as.endpointstudio.auth.AuthException;
import io.github.b077as.endpointstudio.checks.JsonPath;
import io.github.b077as.endpointstudio.checks.XmlSupport;
import io.github.b077as.endpointstudio.http.body.BodyEncoder;
import io.github.b077as.endpointstudio.http.tls.TlsFactory;
import io.github.b077as.endpointstudio.http.url.UrlParts;
import io.github.b077as.endpointstudio.store.Json;
import io.github.b077as.endpointstudio.store.NotFoundException;
import io.github.b077as.jolt.JsonCodec;
import io.github.b077as.jolt.Rpc;
import io.github.b077as.jolt.RpcException;
import io.github.b077as.jolt.RpcOptions;

/**
 * Makes the {@link Rpc} a window talks to Java through. JSON is the shared Gson ({@link Json#GSON}), so records reach the page exactly as
 * {@code api.ts} describes them (nulls left out).
 *
 * <p>Errors: exceptions whose message was written for the user ({@link UserFacingException}, and the domain exceptions that carry such
 * sentences: not found, bad URL, auth, TLS configuration, JSONPath/XPath syntax, body problems) reach the page as the code
 * {@code problem}. Anything else is a bug: the page gets Jolt's generic {@code internal} and Jolt logs the stack trace. With
 * {@code -Dstudio.dev=true} the page gets the real message of bugs too.
 */
final class StudioRpc {

    static final String PROBLEM = "problem";

    private StudioRpc() {}

    static Rpc create(boolean dev) {
        Rpc rpc = Rpc.create(RpcOptions.defaults().withCodec(JsonCodec.of(Json.GSON::toJson, (json, type) -> Json.GSON.fromJson(json, type))))
                .onException(UserFacingException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(NotFoundException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(UrlParts.BadUrlException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(AuthException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(TlsFactory.TlsConfigException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(JsonPath.PathException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(XmlSupport.XmlException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()))
                .onException(BodyEncoder.BodyException.class, (call, e) -> new RpcException(PROBLEM, e.getMessage()));
        if (dev) {
            rpc.onException(Throwable.class, (call, e) -> RpcException.exposing(e));
        }
        return rpc;
    }
}
