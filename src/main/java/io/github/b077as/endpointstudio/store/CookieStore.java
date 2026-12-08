package io.github.b077as.endpointstudio.store;

import io.github.b077as.endpointstudio.cookies.Cookie;
import io.github.b077as.endpointstudio.cookies.CookieJar;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One {@link CookieJar} per workspace, loaded from the database on first use and written back after every change. Session cookies
 * (no expiry) are stored too, so a restart keeps a logged-in session, which is what people testing APIs expect.
 */
public final class CookieStore {

    private final Database db;
    private final Map<String, CookieJar> jars = new ConcurrentHashMap<>();

    public CookieStore(Database db) {
        this.db = db;
    }

    public CookieJar jar(String workspaceId) {
        return jars.computeIfAbsent(workspaceId, id -> {
            CookieJar jar = new CookieJar(load(id));
            jar.onChange(list -> save(id, list));
            return jar;
        });
    }

    private List<Cookie> load(String workspaceId) {
        return db.read(c -> {
            List<Cookie> list = new ArrayList<>();
            try (PreparedStatement p = c.prepareStatement("SELECT name, value, domain, host_only, path, expires, secure, http_only, same_site, "
                    + "created FROM cookies WHERE workspace_id = ?")) {
                p.setString(1, workspaceId);
                try (ResultSet rs = p.executeQuery()) {
                    while (rs.next()) {
                        long expiresValue = rs.getLong(6);
                        Long expires = rs.wasNull() ? null : expiresValue; // wasNull must follow the getLong it is about
                        list.add(new Cookie(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) != 0, rs.getString(5),
                                expires, rs.getInt(7) != 0, rs.getInt(8) != 0, rs.getString(9), rs.getLong(10)));
                    }
                }
            }
            return list;
        });
    }

    private void save(String workspaceId, List<Cookie> cookies) {
        db.transaction(c -> {
            try (PreparedStatement p = c.prepareStatement("DELETE FROM cookies WHERE workspace_id = ?")) {
                p.setString(1, workspaceId);
                p.executeUpdate();
            }
            try (PreparedStatement p = c.prepareStatement("INSERT OR REPLACE INTO cookies (workspace_id, domain, path, name, value, host_only, expires, "
                    + "secure, http_only, same_site, created) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                for (Cookie k : cookies) {
                    p.setString(1, workspaceId);
                    p.setString(2, k.domain());
                    p.setString(3, k.path());
                    p.setString(4, k.name());
                    p.setString(5, k.value());
                    p.setInt(6, k.hostOnly() ? 1 : 0);
                    if (k.expires() == null) {
                        p.setNull(7, java.sql.Types.INTEGER);
                    } else {
                        p.setLong(7, k.expires());
                    }
                    p.setInt(8, k.secure() ? 1 : 0);
                    p.setInt(9, k.httpOnly() ? 1 : 0);
                    p.setString(10, k.sameSite());
                    p.setLong(11, k.created());
                    p.addBatch();
                }
                p.executeBatch();
            }
            return null;
        });
    }

    /** Forgets the cached jar of a workspace (after it was deleted). */
    public void forget(String workspaceId) {
        jars.remove(workspaceId);
    }
}
