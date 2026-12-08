package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collections, folders and requests: one tree per workspace. A request's saved document is {@code data}; unsaved edits are {@code draft}
 * (kept across restarts, shown as a dot in the sidebar). Collections are the roots; folders and requests sit inside them.
 */
public final class ItemStore {

    public static final Set<String> KINDS = Set.of("collection", "folder", "request");

    private final Database db;

    public ItemStore(Database db) {
        this.db = db;
    }

    public List<Records.TreeItem> tree(String workspaceId) {
        return db.read(c -> {
            List<Records.TreeItem> list = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT id, parent_id, kind, protocol, name, method, sort, draft IS NOT NULL FROM items WHERE workspace_id = ? ORDER BY sort")) {
                s.setString(1, workspaceId);
                try (ResultSet rs = s.executeQuery()) {
                    while (rs.next()) {
                        list.add(new Records.TreeItem(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getString(6), rs.getDouble(7), rs.getBoolean(8)));
                    }
                }
            }
            return list;
        });
    }

    public Records.Item get(String id) {
        return db.read(c -> get(c, id));
    }

    private static Records.Item get(Connection c, String id) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "SELECT id, workspace_id, parent_id, kind, protocol, name, sort, data, draft, created, updated FROM items WHERE id = ?")) {
            s.setString(1, id);
            try (ResultSet rs = s.executeQuery()) {
                if (!rs.next()) {
                    throw new NotFoundException("This item no longer exists (it may have been deleted)");
                }
                String draft = rs.getString(9);
                return new Records.Item(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getDouble(7), JsonParser.parseString(rs.getString(8)), draft == null ? null : JsonParser.parseString(draft),
                        rs.getLong(10), rs.getLong(11));
            }
        }
    }

    /**
     * Creates an item at the end of its parent (or of the workspace's collections), or right after {@code afterId}.
     *
     * @param data the document, may be null for an empty one
     */
    public Records.Item create(String workspaceId, String parentId, String kind, String protocol, String name, JsonElement data, String afterId) {
        if (!KINDS.contains(kind)) {
            throw new IllegalArgumentException("Unknown item kind " + kind);
        }
        String id = Database.newId();
        db.transaction(c -> {
            insert(c, id, workspaceId, parentId, kind, protocol, name, data == null ? new JsonObject() : data, afterId);
            return null;
        });
        return get(id);
    }

    private static void insert(Connection c, String id, String workspaceId, String parentId, String kind, String protocol, String name,
                               JsonElement data, String afterId) throws SQLException {
        if (parentId != null) {
            Records.Item parent = get(c, parentId);
            if (parent.kind().equals("request")) {
                throw new IllegalArgumentException("A request cannot contain other items");
            }
            if (!parent.workspaceId().equals(workspaceId)) {
                throw new IllegalArgumentException("The parent is in another workspace");
            }
        } else if (!kind.equals("collection")) {
            throw new IllegalArgumentException("Folders and requests must be inside a collection");
        }
        if (kind.equals("collection") && parentId != null) {
            throw new IllegalArgumentException("A collection cannot be inside another item");
        }
        double sort = afterId == null ? nextSort(c, workspaceId, parentId) : sortAfter(c, afterId);
        long now = System.currentTimeMillis();
        try (PreparedStatement s = c.prepareStatement("INSERT INTO items (id, workspace_id, parent_id, kind, protocol, name, method, sort, data, "
                + "draft, created, updated) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?)")) {
            s.setString(1, id);
            s.setString(2, workspaceId);
            s.setString(3, parentId);
            s.setString(4, kind);
            s.setString(5, protocol);
            s.setString(6, name);
            s.setString(7, methodOf(kind, protocol, data));
            s.setDouble(8, sort);
            s.setString(9, data.toString());
            s.setLong(10, now);
            s.setLong(11, now);
            s.executeUpdate();
        }
    }

    private static double nextSort(Connection c, String workspaceId, String parentId) throws SQLException {
        String sql = parentId == null
                ? "SELECT COALESCE(MAX(sort), 0) + 1 FROM items WHERE workspace_id = ? AND parent_id IS NULL"
                : "SELECT COALESCE(MAX(sort), 0) + 1 FROM items WHERE parent_id = ?";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, parentId == null ? workspaceId : parentId);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() ? rs.getDouble(1) : 1;
            }
        }
    }

    /** A sort value between {@code afterId} and its next sibling. */
    private static double sortAfter(Connection c, String afterId) throws SQLException {
        Records.Item after = get(c, afterId);
        String sql = after.parentId() == null
                ? "SELECT MIN(sort) FROM items WHERE workspace_id = ? AND parent_id IS NULL AND sort > ?"
                : "SELECT MIN(sort) FROM items WHERE parent_id = ? AND sort > ?";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, after.parentId() == null ? after.workspaceId() : after.parentId());
            s.setDouble(2, after.sort());
            try (ResultSet rs = s.executeQuery()) {
                double next = rs.next() && rs.getObject(1) != null ? rs.getDouble(1) : after.sort() + 2;
                return (after.sort() + next) / 2;
            }
        }
    }

    /** The method shown in the sidebar: the request's method, "SOAP" for SOAP requests, null for containers. */
    static String methodOf(String kind, String protocol, JsonElement data) {
        if (!"request".equals(kind)) {
            return null;
        }
        if ("soap".equals(protocol)) {
            return "SOAP";
        }
        if (data != null && data.isJsonObject() && data.getAsJsonObject().has("method")) {
            return data.getAsJsonObject().get("method").getAsString().toUpperCase(java.util.Locale.ROOT);
        }
        return "GET";
    }

    public void rename(String id, String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("A name cannot be empty");
        }
        exec("UPDATE items SET name = ?, updated = ? WHERE id = ?", name.strip(), id);
    }

    /** Unsaved edits. The sidebar method follows the draft so a changed method shows at once. */
    public void saveDraft(String id, JsonElement draft) {
        db.transaction(c -> {
            Records.Item item = get(c, id);
            try (PreparedStatement s = c.prepareStatement("UPDATE items SET draft = ?, method = ?, updated = ? WHERE id = ?")) {
                s.setString(1, draft == null ? null : draft.toString());
                s.setString(2, methodOf(item.kind(), item.protocol(), draft == null ? item.data() : draft));
                s.setLong(3, System.currentTimeMillis());
                s.setString(4, id);
                s.executeUpdate();
            }
            return null;
        });
    }

    /** Saves: the given document (or the draft) becomes the saved data and the draft is cleared. */
    public Records.Item commit(String id, JsonElement data) {
        db.transaction(c -> {
            Records.Item item = get(c, id);
            JsonElement value = data != null ? data : item.draft() != null ? item.draft() : item.data();
            try (PreparedStatement s = c.prepareStatement("UPDATE items SET data = ?, draft = NULL, method = ?, updated = ? WHERE id = ?")) {
                s.setString(1, value.toString());
                s.setString(2, methodOf(item.kind(), item.protocol(), value));
                s.setLong(3, System.currentTimeMillis());
                s.setString(4, id);
                s.executeUpdate();
            }
            return null;
        });
        return get(id);
    }

    public Records.Item discardDraft(String id) {
        db.transaction(c -> {
            Records.Item item = get(c, id);
            try (PreparedStatement s = c.prepareStatement("UPDATE items SET draft = NULL, method = ? WHERE id = ?")) {
                s.setString(1, methodOf(item.kind(), item.protocol(), item.data()));
                s.setString(2, id);
                s.executeUpdate();
            }
            return null;
        });
        return get(id);
    }

    /**
     * Moves an item under {@code parentId} (null for a collection at the top), before {@code beforeId} (null = at the end).
     * Refuses to put an item inside itself or its own descendants.
     */
    public void move(String id, String parentId, String beforeId) {
        db.transaction(c -> {
            Records.Item item = get(c, id);
            if (item.kind().equals("collection") ? parentId != null : parentId == null) {
                throw new IllegalArgumentException(item.kind().equals("collection") ? "A collection stays at the top level"
                        : "Folders and requests must be inside a collection");
            }
            if (parentId != null) {
                Records.Item parent = get(c, parentId);
                if (parent.kind().equals("request")) {
                    throw new IllegalArgumentException("A request cannot contain other items");
                }
                String cursor = parentId;
                while (cursor != null) {
                    if (cursor.equals(id)) {
                        throw new IllegalArgumentException("An item cannot be moved into itself");
                    }
                    cursor = get(c, cursor).parentId();
                }
            }
            double sort;
            if (beforeId == null) {
                sort = nextSort(c, item.workspaceId(), parentId);
            } else {
                Records.Item before = get(c, beforeId);
                String sql = parentId == null
                        ? "SELECT MAX(sort) FROM items WHERE workspace_id = ? AND parent_id IS NULL AND sort < ? AND id <> ?"
                        : "SELECT MAX(sort) FROM items WHERE parent_id = ? AND sort < ? AND id <> ?";
                try (PreparedStatement s = c.prepareStatement(sql)) {
                    s.setString(1, parentId == null ? item.workspaceId() : parentId);
                    s.setDouble(2, before.sort());
                    s.setString(3, id);
                    try (ResultSet rs = s.executeQuery()) {
                        double prev = rs.next() && rs.getObject(1) != null ? rs.getDouble(1) : before.sort() - 2;
                        sort = (prev + before.sort()) / 2;
                    }
                }
            }
            try (PreparedStatement s = c.prepareStatement("UPDATE items SET parent_id = ?, sort = ?, updated = ? WHERE id = ?")) {
                s.setString(1, parentId);
                s.setDouble(2, sort);
                s.setLong(3, System.currentTimeMillis());
                s.setString(4, id);
                s.executeUpdate();
            }
            return null;
        });
    }

    /** Copies an item and everything inside it, placed right after the original, named "… copy". Returns the copy. */
    public Records.Item duplicate(String id) {
        String copyId = db.transaction(c -> {
            Records.Item item = get(c, id);
            String newId = Database.newId();
            insert(c, newId, item.workspaceId(), item.parentId(), item.kind(), item.protocol(), item.name() + " copy",
                    item.draft() != null ? item.draft() : item.data(), item.id());
            copyChildren(c, item.id(), newId, item.workspaceId());
            return newId;
        });
        return get(copyId);
    }

    private void copyChildren(Connection c, String from, String to, String workspaceId) throws SQLException {
        List<Records.Item> children = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT id FROM items WHERE parent_id = ? ORDER BY sort")) {
            s.setString(1, from);
            try (ResultSet rs = s.executeQuery()) {
                while (rs.next()) {
                    children.add(get(c, rs.getString(1)));
                }
            }
        }
        for (Records.Item child : children) {
            String newId = Database.newId();
            insert(c, newId, workspaceId, to, child.kind(), child.protocol(), child.name(), child.draft() != null ? child.draft() : child.data(), null);
            copyChildren(c, child.id(), newId, workspaceId);
        }
    }

    public void delete(String id) {
        exec1("DELETE FROM items WHERE id = ?", id);
    }

    /** The containers above an item, the collection first and the direct parent last. */
    public List<Records.Item> ancestors(String id) {
        return db.read(c -> {
            List<Records.Item> chain = new ArrayList<>();
            Records.Item item = get(c, id);
            String cursor = item.parentId();
            while (cursor != null) {
                Records.Item parent = get(c, cursor);
                chain.addFirst(parent);
                cursor = parent.parentId();
            }
            return chain;
        });
    }

    /** The collection an item belongs to (the item itself for a collection). */
    public Records.Item collectionOf(String id) {
        List<Records.Item> chain = ancestors(id);
        return chain.isEmpty() ? get(id) : chain.getFirst();
    }

    /** Every request under a container, depth first in sidebar order (what a runner runs). */
    public List<Records.Item> requestsUnder(String id) {
        return db.read(c -> {
            Map<String, List<String[]>> byParent = new HashMap<>();
            Records.Item root = get(c, id);
            try (PreparedStatement s = c.prepareStatement("SELECT id, parent_id, kind FROM items WHERE workspace_id = ? ORDER BY sort")) {
                s.setString(1, root.workspaceId());
                try (ResultSet rs = s.executeQuery()) {
                    while (rs.next()) {
                        byParent.computeIfAbsent(rs.getString(2) == null ? "" : rs.getString(2), k -> new ArrayList<>())
                                .add(new String[] {rs.getString(1), rs.getString(3)});
                    }
                }
            }
            List<Records.Item> out = new ArrayList<>();
            if (root.kind().equals("request")) {
                out.add(root);
                return out;
            }
            walk(c, root.id(), byParent, out);
            return out;
        });
    }

    private static void walk(Connection c, String parent, Map<String, List<String[]>> byParent, List<Records.Item> out) throws SQLException {
        for (String[] child : byParent.getOrDefault(parent, List.of())) {
            if (child[1].equals("request")) {
                out.add(get(c, child[0]));
            } else {
                walk(c, child[0], byParent, out);
            }
        }
    }

    private void exec(String sql, String value, String id) {
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setString(1, value);
                s.setLong(2, System.currentTimeMillis());
                s.setString(3, id);
                if (s.executeUpdate() == 0) {
                    throw new NotFoundException("This item no longer exists (it may have been deleted)");
                }
            }
            return null;
        });
    }

    private void exec1(String sql, String id) {
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setString(1, id);
                s.executeUpdate();
            }
            return null;
        });
    }
}
