package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.secrets.SecretStore;

import java.lang.reflect.Type;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** Workspaces and their global variables (secret values live in the {@link SecretStore}). */
public final class WorkspaceStore {

    private static final Type VARIABLES = new TypeToken<List<Variable>>() {}.getType();

    private final Database db;
    private final SecretStore secrets;

    public WorkspaceStore(Database db, SecretStore secrets) {
        this.db = db;
        this.secrets = secrets;
    }

    public List<Records.Workspace> list() {
        return db.read(c -> {
            List<Records.Workspace> list = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement("SELECT id, name, sort, data, created, updated FROM workspaces ORDER BY sort");
                 ResultSet rs = s.executeQuery()) {
                while (rs.next()) {
                    list.add(map(rs));
                }
            }
            return list;
        });
    }

    public Records.Workspace get(String id) {
        return db.read(c -> {
            try (PreparedStatement s = c.prepareStatement("SELECT id, name, sort, data, created, updated FROM workspaces WHERE id = ?")) {
                s.setString(1, id);
                try (ResultSet rs = s.executeQuery()) {
                    if (!rs.next()) {
                        throw new NotFoundException("The workspace no longer exists");
                    }
                    return map(rs);
                }
            }
        });
    }

    private Records.Workspace map(ResultSet rs) throws java.sql.SQLException {
        String id = rs.getString(1);
        JsonObject data = Json.object(rs.getString(4));
        List<Variable> globals = data.has("globals") ? Json.GSON.fromJson(data.get("globals"), VARIABLES) : List.of();
        return new Records.Workspace(id, rs.getString(2), rs.getDouble(3), withSecrets(id, globals), rs.getLong(5), rs.getLong(6));
    }

    private List<Variable> withSecrets(String workspaceId, List<Variable> vars) {
        List<Variable> out = new ArrayList<>();
        for (Variable v : vars) {
            out.add(v.isSecret() ? v.withValue(secrets.get(SecretStore.globalKey(workspaceId, v.key())).orElse("")) : v);
        }
        return out;
    }

    public Records.Workspace create(String name) {
        String id = Database.newId();
        long now = System.currentTimeMillis();
        db.transaction(c -> {
            double sort;
            try (PreparedStatement s = c.prepareStatement("SELECT COALESCE(MAX(sort), 0) + 1 FROM workspaces"); ResultSet rs = s.executeQuery()) {
                sort = rs.next() ? rs.getDouble(1) : 1;
            }
            try (PreparedStatement s = c.prepareStatement("INSERT INTO workspaces (id, name, sort, data, created, updated) VALUES (?, ?, ?, '{}', ?, ?)")) {
                s.setString(1, id);
                s.setString(2, name);
                s.setDouble(3, sort);
                s.setLong(4, now);
                s.setLong(5, now);
                s.executeUpdate();
            }
            return null;
        });
        return get(id);
    }

    /** The first workspace, created ("My workspace") when there is none. */
    public Records.Workspace ensureOne() {
        List<Records.Workspace> all = list();
        return all.isEmpty() ? create("My workspace") : all.getFirst();
    }

    public void rename(String id, String name) {
        update(id, "UPDATE workspaces SET name = ?, updated = ? WHERE id = ?", name);
    }

    public void setGlobals(String id, List<Variable> globals) {
        List<Variable> stored = new ArrayList<>();
        for (Variable v : globals) {
            if (v.isSecret()) {
                secrets.put(SecretStore.globalKey(id, v.key()), v.value());
                stored.add(v.withValue(""));
            } else {
                secrets.delete(SecretStore.globalKey(id, v.key()));
                stored.add(v);
            }
        }
        db.transaction(c -> {
            JsonObject data;
            try (PreparedStatement s = c.prepareStatement("SELECT data FROM workspaces WHERE id = ?")) {
                s.setString(1, id);
                try (ResultSet rs = s.executeQuery()) {
                    if (!rs.next()) {
                        throw new NotFoundException("The workspace no longer exists");
                    }
                    data = Json.object(rs.getString(1));
                }
            }
            data.add("globals", Json.GSON.toJsonTree(stored));
            try (PreparedStatement s = c.prepareStatement("UPDATE workspaces SET data = ?, updated = ? WHERE id = ?")) {
                s.setString(1, data.toString());
                s.setLong(2, System.currentTimeMillis());
                s.setString(3, id);
                s.executeUpdate();
            }
            return null;
        });
    }

    public void delete(String id) {
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("DELETE FROM workspaces WHERE id = ?")) {
                s.setString(1, id);
                s.executeUpdate();
            }
            return null;
        });
    }

    private void update(String id, String sql, String value) {
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(sql)) {
                s.setString(1, value);
                s.setLong(2, System.currentTimeMillis());
                s.setString(3, id);
                if (s.executeUpdate() == 0) {
                    throw new NotFoundException("The workspace no longer exists");
                }
            }
            return null;
        });
    }
}
