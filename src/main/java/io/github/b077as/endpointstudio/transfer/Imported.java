package io.github.b077as.endpointstudio.transfer;

import io.github.b077as.endpointstudio.model.ContainerSpec;
import io.github.b077as.endpointstudio.model.RequestSpec;
import io.github.b077as.endpointstudio.model.Variable;

import java.util.ArrayList;
import java.util.List;

/** What an importer produces before it is written to the workspace: collections of folders and requests, environments, notes. */
public final class Imported {

    private Imported() {}

    /** A folder (children) or a request (spec). */
    public record Node(String kind, String name, String protocol, RequestSpec request, ContainerSpec container, List<Node> children) {

        public static Node request(String name, RequestSpec spec) {
            return new Node("request", name, spec.isSoap() ? "soap" : "http", spec, null, List.of());
        }

        public static Node folder(String name, ContainerSpec container, List<Node> children) {
            return new Node("folder", name, null, null, container, List.copyOf(children));
        }
    }

    public record Collection(String name, ContainerSpec spec, List<Node> items) {}

    public record Environment(String name, String color, List<Variable> variables) {}

    /** Everything one import brings. {@code single} is set for a lone request (cURL). */
    public static final class Result {
        public final String format;
        public final List<Collection> collections = new ArrayList<>();
        public final List<Environment> environments = new ArrayList<>();
        public final List<Variable> globals = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public RequestSpec single;
        public String singleName;

        public Result(String format) {
            this.format = format;
        }

        public int requestCount() {
            int n = 0;
            for (Collection c : collections) {
                n += count(c.items());
            }
            return n + (single != null ? 1 : 0);
        }

        private static int count(List<Node> nodes) {
            int n = 0;
            for (Node node : nodes) {
                n += node.kind().equals("request") ? 1 : count(node.children());
            }
            return n;
        }
    }
}
