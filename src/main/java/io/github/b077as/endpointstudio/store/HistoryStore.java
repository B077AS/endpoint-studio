package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** Every send: a summary row for the list, the request and response documents, and the body up to a limit. Trimmed to a maximum count. */
public final class HistoryStore {

    /** Bodies larger than this are stored cut (the UI says so). */
    public static final int MAX_BODY = 1024 * 1024;

    private final Database db;

    public HistoryStore(Database db) {
        this.db = db;
    }

    public void add(String workspaceId, Records.HistorySummary s, JsonElement request, JsonElement response, byte[] body, boolean truncated, int keep) {
        db.transaction(c -> {
            try (PreparedStatement p = c.prepareStatement("INSERT INTO history (id, workspace_id, item_id, protocol, method, url, status, error, "
                    + "time_ms, size, at, request, response, body, body_truncated) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                p.setString(1, s.id());
                p.setString(2, workspaceId);
                p.setString(3, s.itemId());
                p.setString(4, s.protocol());
                p.setString(5, s.method());
                p.setString(6, s.url());
                p.setInt(7, s.status());
                p.setString(8, s.error());
                p.setDouble(9, s.timeMs());
                p.setLong(10, s.size());
                p.setLong(11, s.at());
                p.setString(12, request.toString());
                p.setString(13, response.toString());
                p.setBytes(14, body);
                p.setInt(15, truncated ? 1 : 0);
                p.executeUpdate();
            }
            if (keep > 0) {
                try (PreparedStatement p = c.prepareStatement("DELETE FROM history WHERE workspace_id = ? AND id NOT IN "
                        + "(SELECT id FROM history WHERE workspace_id = ? ORDER BY at DESC LIMIT ?)")) {
                    p.setString(1, workspaceId);
                    p.setString(2, workspaceId);
                    p.setInt(3, keep);
                    p.executeUpdate();
                }
            }
            return null;
        });
    }

    /**
     * Newest first.
     *
     * @param itemId only the runs of this request, or null for all
     * @param search text that must appear in the URL or method, or null
     */
    public List<Records.HistorySummary> list(String workspaceId, String itemId, String search, int limit, int offset) {
        return db.read(c -> {
            StringBuilder sql = new StringBuilder("SELECT id, item_id, protocol, method, url, status, error, time_ms, size, at FROM history WHERE workspace_id = ?");
            if (itemId != null) {
                sql.append(" AND item_id = ?");
            }
            if (search != null && !search.isBlank()) {
                sql.append(" AND (url LIKE ? ESCAPE '\\' OR method LIKE ? ESCAPE '\\' OR CAST(status AS TEXT) = ?)");
            }
            sql.append(" ORDER BY at DESC LIMIT ? OFFSET ?");
            try (PreparedStatement p = c.prepareStatement(sql.toString())) {
                int i = 1;
                p.setString(i++, workspaceId);
                if (itemId != null) {
                    p.setString(i++, itemId);
                }
                if (search != null && !search.isBlank()) {
                    String like = "%" + search.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                    p.setString(i++, like);
                    p.setString(i++, like);
                    p.setString(i++, search.strip());
                }
                p.setInt(i++, limit);
                p.setInt(i, offset);
                List<Records.HistorySummary> list = new ArrayList<>();
                try (ResultSet rs = p.executeQuery()) {
                    while (rs.next()) {
                        list.add(new Records.HistorySummary(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getInt(6), rs.getString(7), rs.getDouble(8), rs.getLong(9), rs.getLong(10)));
                    }
                }
                return list;
            }
        });
    }

    public Records.HistoryEntry get(String id) {
        return db.read(c -> {
            try (PreparedStatement p = c.prepareStatement("SELECT id, item_id, protocol, method, url, status, error, time_ms, size, at, request, "
                    + "response, body, body_truncated FROM history WHERE id = ?")) {
                p.setString(1, id);
                try (ResultSet rs = p.executeQuery()) {
                    if (!rs.next()) {
                        throw new NotFoundException("This history entry no longer exists");
                    }
                    Records.HistorySummary s = new Records.HistorySummary(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getInt(6), rs.getString(7), rs.getDouble(8), rs.getLong(9), rs.getLong(10));
                    return new Records.HistoryEntry(s, JsonParser.parseString(rs.getString(11)), JsonParser.parseString(rs.getString(12)),
                            rs.getBytes(13), rs.getInt(14) != 0);
                }
            }
        });
    }

    /** The previous run of a request before the given one (for "compare with the previous response"), or null. */
    public Records.HistoryEntry previous(String itemId, long before) {
        String id = db.read(c -> {
            try (PreparedStatement p = c.prepareStatement("SELECT id FROM history WHERE item_id = ? AND at < ? AND error IS NULL ORDER BY at DESC LIMIT 1")) {
                p.setString(1, itemId);
                p.setLong(2, before);
                try (ResultSet rs = p.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
        return id == null ? null : get(id);
    }

    public void delete(String id) {
        db.transaction(c -> {
            try (PreparedStatement p = c.prepareStatement("DELETE FROM history WHERE id = ?")) {
                p.setString(1, id);
                p.executeUpdate();
            }
            return null;
        });
    }

    public void clear(String workspaceId) {
        db.transaction(c -> {
            try (PreparedStatement p = c.prepareStatement("DELETE FROM history WHERE workspace_id = ?")) {
                p.setString(1, workspaceId);
                p.executeUpdate();
            }
            return null;
        });
    }
}
