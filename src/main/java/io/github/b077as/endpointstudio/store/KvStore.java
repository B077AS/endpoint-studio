package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.sql.PreparedStatement;
import java.sql.ResultSet;

/** Small pieces of app state as JSON by key: the open requests, the last workspace, the active environment, expanded folders. */
public final class KvStore {

    private final Database db;

    public KvStore(Database db) {
        this.db = db;
    }

    public JsonElement get(String key) {
        return db.read(c -> {
            try (PreparedStatement p = c.prepareStatement("SELECT value FROM kv WHERE key = ?")) {
                p.setString(1, key);
                try (ResultSet rs = p.executeQuery()) {
                    return rs.next() ? JsonParser.parseString(rs.getString(1)) : null;
                }
            }
        });
    }

    public void put(String key, JsonElement value) {
        db.transaction(c -> {
            if (value == null || value.isJsonNull()) {
                try (PreparedStatement p = c.prepareStatement("DELETE FROM kv WHERE key = ?")) {
                    p.setString(1, key);
                    p.executeUpdate();
                }
            } else {
                try (PreparedStatement p = c.prepareStatement("INSERT INTO kv (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value")) {
                    p.setString(1, key);
                    p.setString(2, value.toString());
                    p.executeUpdate();
                }
            }
            return null;
        });
    }
}
