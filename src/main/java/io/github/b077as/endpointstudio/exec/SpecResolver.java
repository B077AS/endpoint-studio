package io.github.b077as.endpointstudio.exec;

import io.github.b077as.endpointstudio.model.Auth;
import io.github.b077as.endpointstudio.model.Body;
import io.github.b077as.endpointstudio.model.FileRef;
import io.github.b077as.endpointstudio.model.KeyValue;
import io.github.b077as.endpointstudio.model.MultipartPart;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.SoapSpec;
import io.github.b077as.endpointstudio.model.WsSecurity;
import io.github.b077as.endpointstudio.vars.VariableResolver;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Resolves variables in every text field of a request (URL, tables, body, auth, SOAP), giving a copy with plain values. */
final class SpecResolver {

    private SpecResolver() {}

    static RequestSpec resolve(RequestSpec s, VariableResolver v) {
        return new RequestSpec(s.v(), v.resolve(s.method()), v.resolve(s.url()), rows(s.params(), v), rows(s.pathVars(), v),
                rows(s.headers(), v), body(s.body(), v), auth(s.auth(), v), s.settings(), s.checks(), s.captures(), s.scripts(),
                s.description(), soap(s.soap(), v), ws(s.wsSecurity(), v));
    }

    static List<KeyValue> rows(List<KeyValue> rows, VariableResolver v) {
        return rows.stream().filter(KeyValue::isEnabled)
                .map(r -> new KeyValue(v.resolve(r.key()), v.resolve(r.value()), true, r.description())).toList();
    }

    static Auth auth(Auth a, VariableResolver v) {
        Map<String, String> fields = new LinkedHashMap<>();
        a.fields().forEach((k, val) -> fields.put(k, v.resolve(val)));
        return new Auth(a.type(), fields);
    }

    private static Body body(Body b, VariableResolver v) {
        List<MultipartPart> parts = b.multipart().stream().filter(MultipartPart::isEnabled)
                .map(p -> new MultipartPart(v.resolve(p.key()), p.kind(), v.resolve(p.value()),
                        p.files().stream().map(f -> new FileRef(v.resolve(f.path()), f.name())).toList(),
                        v.resolve(p.contentType()), v.resolve(p.fileName()), true, p.description()))
                .toList();
        Body.Graphql g = b.graphql() == null ? null
                : new Body.Graphql(v.resolve(b.graphql().query()), v.resolve(b.graphql().variables()), v.resolve(b.graphql().operationName()));
        FileRef file = b.file() == null ? null : new FileRef(v.resolve(b.file().path()), b.file().name());
        return new Body(b.mode(), v.resolve(b.text()), v.resolve(b.contentType()), rows(b.form(), v), parts, file, g, b.formSpaceAsPlus());
    }

    private static SoapSpec soap(SoapSpec s, VariableResolver v) {
        return s == null ? null : new SoapSpec(s.version(), v.resolve(s.action()), s.wsdlId(), s.service(), s.port(), s.operation());
    }

    private static WsSecurity ws(WsSecurity w, VariableResolver v) {
        return w == null ? null : new WsSecurity(w.type(), v.resolve(w.username()), v.resolve(w.password()), w.digest(), w.nonce(),
                w.created(), w.timestampTtl(), w.mustUnderstand());
    }
}
