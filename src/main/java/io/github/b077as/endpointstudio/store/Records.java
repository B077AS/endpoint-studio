package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonElement;
import io.github.b077as.endpointstudio.model.Variable;

import java.util.List;

/** What the stores hand out. JSON documents stay {@link JsonElement}s: the page gets them as they are. */
public final class Records {

    private Records() {}

    public record Workspace(String id, String name, double sort, List<Variable> globals, long created, long updated) {}

    /** One row of the sidebar tree. {@code dirty}: there are unsaved edits. */
    public record TreeItem(String id, String parentId, String kind, String protocol, String name, String method, double sort, boolean dirty) {}

    /** An item with its saved document and its draft (unsaved edits, or null). */
    public record Item(String id, String workspaceId, String parentId, String kind, String protocol, String name, double sort,
                       JsonElement data, JsonElement draft, long created, long updated) {}

    public record Environment(String id, String workspaceId, String name, String color, boolean isProtected, double sort,
                              List<Variable> variables) {}

    public record HistorySummary(String id, String itemId, String protocol, String method, String url, int status, String error,
                                 double timeMs, long size, long at) {}

    public record HistoryEntry(HistorySummary summary, JsonElement request, JsonElement response, byte[] body, boolean bodyTruncated) {}
}
