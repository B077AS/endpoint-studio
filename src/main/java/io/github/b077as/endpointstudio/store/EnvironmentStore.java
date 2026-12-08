package io.github.b077as.endpointstudio.store;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import io.github.b077as.endpointstudio.model.Variable;
import io.github.b077as.endpointstudio.secrets.SecretStore;

import java.lang.reflect.Type;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Environments of a workspace. Secret variable values go to the {@link SecretStore}; the database keeps the name with an empty value. */
public final class EnvironmentStore {

    private static final Type VARIABLES = new TypeToken<List<Variable>>() {}.getType();

    private final Database db;
    private final SecretStore secrets;

    public EnvironmentStore(Database db, SecretStore secrets) {
        this.db = db;
        this.secrets = secrets;
    }

    public List<Records.Environment> list(String workspaceId) {
        return db.read(c -> {
            List<Records.Environment> list = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT id, workspace_id, name, color, protected, sort, data FROM environments WHERE workspace_id = ? ORDER BY sort")) {
                s.setString(1, workspaceId);
                try (ResultSet rs = s.executeQuery()) {
                    while (rs.next()) {
                        list.add(map(rs));
                    }
                }
            }
            return list;
        });
    }

    public Records.Environment get(String id) {
        return db.read(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "SELECT id, workspace_id, name, color, protected, sort, data FROM environments WHERE id = ?")) {
                s.setString(1, id);
                try (ResultSet rs = s.executeQuery()) {
                    if (!rs.next()) {
                        throw new NotFoundException("The environment no longer exists");
                    }
                    return map(rs);
                }
            }
        });
    }

    private Records.Environment map(ResultSet rs) throws java.sql.SQLException {
        String id = rs.getString(1);
        JsonObject data = Json.object(rs.getString(7));
        List<Variable> vars = data.has("variables") ? Json.GSON.fromJson(data.get("variables"), VARIABLES) : List.of();
        List<Variable> filled = new ArrayList<>();
        for (Variable v : vars) {
            filled.add(v.isSecret() ? v.withValue(secrets.get(SecretStore.envKey(id, v.key())).orElse("")) : v);
        }
        return new Records.Environment(id, rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5) != 0, rs.getDouble(6), filled);
    }

    public Records.Environment create(String workspaceId, String name, String color, List<Variable> variables) {
        String id = Database.newId();
        long now = System.currentTimeMillis();
        db.transaction(c -> {
            double sort;
            try (PreparedStatement s = c.prepareStatement("SELECT COALESCE(MAX(sort), 0) + 1 FROM environments WHERE workspace_id = ?")) {
                s.setString(1, workspaceId);
                try (ResultSet rs = s.executeQuery()) {
                    sort = rs.next() ? rs.getDouble(1) : 1;
                }
            }
            try (PreparedStatement s = c.prepareStatement("INSERT INTO environments (id, workspace_id, name, color, protected, sort, data, created, "
                    + "updated) VALUES (?, ?, ?, ?, 0, ?, '{}', ?, ?)")) {
                s.setString(1, id);
                s.setString(2, workspaceId);
                s.setString(3, name);
                s.setString(4, color);
                s.setDouble(5, sort);
                s.setLong(6, now);
                s.setLong(7, now);
                s.executeUpdate();
            }
            return null;
        });
        if (variables != null && !variables.isEmpty()) {
            update(id, name, color, false, variables);
        }
        return get(id);
    }

    /** Replaces name, colour, protection and the variables. Secrets that were removed or made non-secret leave the keystore. */
    public Records.Environment update(String id, String name, String color, boolean isProtected, List<Variable> variables) {
        Records.Environment before = get(id);
        Set<String> secretNow = new HashSet<>();
        List<Variable> stored = new ArrayList<>();
        for (Variable v : variables) {
            if (v.isSecret()) {
                secrets.put(SecretStore.envKey(id, v.key()), v.value());
                secretNow.add(v.key());
                stored.add(v.withValue(""));
            } else {
                stored.add(v);
            }
        }
        for (Variable old : before.variables()) {
            if (old.isSecret() && !secretNow.contains(old.key())) {
                secrets.delete(SecretStore.envKey(id, old.key()));
            }
        }
        JsonObject data = new JsonObject();
        data.add("variables", Json.GSON.toJsonTree(stored));
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement(
                    "UPDATE environments SET name = ?, color = ?, protected = ?, data = ?, updated = ? WHERE id = ?")) {
                s.setString(1, name);
                s.setString(2, color);
                s.setInt(3, isProtected ? 1 : 0);
                s.setString(4, data.toString());
                s.setLong(5, System.currentTimeMillis());
                s.setString(6, id);
                s.executeUpdate();
            }
            return null;
        });
        return get(id);
    }

    /** Sets one variable (captures, scripts), adding it when it is new. Keeps its secret flag. */
    public void setVariable(String id, String key, String value) {
        Records.Environment env = get(id);
        List<Variable> vars = new ArrayList<>(env.variables());
        boolean found = false;
        for (int i = 0; i < vars.size(); i++) {
            if (vars.get(i).key().equals(key)) {
                vars.set(i, vars.get(i).withValue(value));
                found = true;
            }
        }
        if (!found) {
            vars.add(new Variable(key, value, true, false, null));
        }
        update(id, env.name(), env.color(), env.isProtected(), vars);
    }

    public Records.Environment duplicate(String id) {
        Records.Environment env = get(id);
        Records.Environment copy = create(env.workspaceId(), env.name() + " copy", env.color(), env.variables());
        return update(copy.id(), copy.name(), env.color(), env.isProtected(), env.variables());
    }

    public void delete(String id) {
        Records.Environment env = get(id);
        for (Variable v : env.variables()) {
            if (v.isSecret()) {
                secrets.delete(SecretStore.envKey(id, v.key()));
            }
        }
        db.transaction(c -> {
            try (PreparedStatement s = c.prepareStatement("DELETE FROM environments WHERE id = ?")) {
                s.setString(1, id);
                s.executeUpdate();
            }
            return null;
        });
    }
}
