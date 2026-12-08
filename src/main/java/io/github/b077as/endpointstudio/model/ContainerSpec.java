package io.github.b077as.endpointstudio.model;

import java.util.List;

/**
 * What a collection or folder passes down to the requests inside it: auth (requests with {@code inherit} use the nearest parent's),
 * headers (added before the request's own), variables (collections only) and scripts (run outermost first).
 */
public record ContainerSpec(Auth auth, List<KeyValue> headers, List<Variable> variables, Scripts scripts, String description) {

    public static final ContainerSpec EMPTY = new ContainerSpec(null, null, null, null, null);

    public ContainerSpec {
        auth = auth == null ? Auth.INHERIT : auth;
        headers = headers == null ? List.of() : List.copyOf(headers);
        variables = variables == null ? List.of() : List.copyOf(variables);
        scripts = scripts == null ? Scripts.NONE : scripts;
        description = description == null ? "" : description;
    }
}
