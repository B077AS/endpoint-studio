package io.github.b077as.endpointstudio.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The SQLite file that holds workspaces, collections, environments, history and cookies. Connections are opened per piece of work
 * (cheap for SQLite); WAL lets the UI read while a send writes history. The schema is versioned with {@code PRAGMA user_version} and
 * upgraded in order by {@link #migrate()}: only ever add migrations at the end.
 */
public final class Database {

    private static final String[] MIGRATIONS = {
            // 1: everything
            """
            CREATE TABLE workspaces (
              id      TEXT PRIMARY KEY,
              name    TEXT NOT NULL,
              sort    REAL NOT NULL,
              data    TEXT NOT NULL DEFAULT '{}',
              created INTEGER NOT NULL,
              updated INTEGER NOT NULL
            );
            CREATE TABLE items (
              id           TEXT PRIMARY KEY,
              workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
              parent_id    TEXT REFERENCES items(id) ON DELETE CASCADE,
              kind         TEXT NOT NULL,
              protocol     TEXT,
              name         TEXT NOT NULL,
              method       TEXT,
              sort         REAL NOT NULL,
              data         TEXT NOT NULL DEFAULT '{}',
              draft        TEXT,
              created      INTEGER NOT NULL,
              updated      INTEGER NOT NULL
            );
            CREATE INDEX items_tree ON items(workspace_id, parent_id, sort);
            CREATE TABLE environments (
              id           TEXT PRIMARY KEY,
              workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
              name         TEXT NOT NULL,
              color        TEXT,
              protected    INTEGER NOT NULL DEFAULT 0,
              sort         REAL NOT NULL,
              data         TEXT NOT NULL DEFAULT '{}',
              created      INTEGER NOT NULL,
              updated      INTEGER NOT NULL
            );
            CREATE INDEX environments_ws ON environments(workspace_id, sort);
            CREATE TABLE history (
              id             TEXT PRIMARY KEY,
              workspace_id   TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
              item_id        TEXT,
              protocol       TEXT NOT NULL,
              method         TEXT NOT NULL,
              url            TEXT NOT NULL,
              status         INTEGER NOT NULL,
              error          TEXT,
              time_ms        REAL NOT NULL,
              size           INTEGER NOT NULL,
              at             INTEGER NOT NULL,
              request        TEXT NOT NULL,
              response       TEXT NOT NULL,
              body           BLOB,
              body_truncated INTEGER NOT NULL DEFAULT 0
            );
            CREATE INDEX history_ws ON history(workspace_id, at DESC);
            CREATE INDEX history_item ON history(item_id, at DESC);
            CREATE TABLE cookies (
              workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
              domain       TEXT NOT NULL,
              path         TEXT NOT NULL,
              name         TEXT NOT NULL,
              value        TEXT NOT NULL,
              host_only    INTEGER NOT NULL,
              expires      INTEGER,
              secure       INTEGER NOT NULL,
              http_only    INTEGER NOT NULL,
              same_site    TEXT,
              created      INTEGER NOT NULL,
              PRIMARY KEY (workspace_id, domain, path, name)
            );
            CREATE TABLE wsdls (
              id           TEXT PRIMARY KEY,
              workspace_id TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
              url          TEXT NOT NULL,
              fetched      INTEGER NOT NULL,
              documents    TEXT NOT NULL
            );
            CREATE TABLE kv (
              key   TEXT PRIMARY KEY,
              value TEXT NOT NULL
            );
            """,
    };

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] BASE32 = "abcdefghijkmnpqrstuvwxyz23456789".toCharArray();

    private final String url;

    public Database(Path file) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create the folder for " + file, e);
        }
        this.url = "jdbc:sqlite:" + file.toAbsolutePath();
        migrate();
    }

    /** A connection with foreign keys on; the caller closes it. */
    public Connection open() throws SQLException {
        Connection c = DriverManager.getConnection(url);
        try (Statement s = c.createStatement()) {
            s.execute("PRAGMA foreign_keys = ON");
            s.execute("PRAGMA busy_timeout = 5000");
        }
        return c;
    }

    private void migrate() {
        try (Connection c = open(); Statement s = c.createStatement()) {
            s.execute("PRAGMA journal_mode = WAL");
            int version;
            try (var rs = s.executeQuery("PRAGMA user_version")) {
                version = rs.next() ? rs.getInt(1) : 0;
            }
            if (version > MIGRATIONS.length) {
                throw new IllegalStateException("The database was written by a newer version of Endpoint Studio (schema " + version
                        + "); update the app to open it");
            }
            for (int v = version; v < MIGRATIONS.length; v++) {
                c.setAutoCommit(false);
                try {
                    for (String statement : MIGRATIONS[v].split(";\\s*\\n")) {
                        if (!statement.isBlank()) {
                            s.execute(statement);
                        }
                    }
                    s.execute("PRAGMA user_version = " + (v + 1));
                    c.commit();
                } catch (SQLException e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(true);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not open the database: " + e.getMessage(), e);
        }
    }

    /** A random id: 16 characters of an unambiguous base-32 alphabet. */
    public static String newId() {
        char[] id = new char[16];
        for (int i = 0; i < id.length; i++) {
            id[i] = BASE32[RANDOM.nextInt(BASE32.length)];
        }
        return new String(id);
    }

    /** Runs work in one transaction. */
    public <T> T transaction(SqlWork<T> work) {
        try (Connection c = open()) {
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new StoreException("Database error: " + e.getMessage(), e);
        }
    }

    /** Runs work without an explicit transaction (single statements). */
    public <T> T read(SqlWork<T> work) {
        try (Connection c = open()) {
            return work.run(c);
        } catch (SQLException e) {
            throw new StoreException("Database error: " + e.getMessage(), e);
        }
    }

    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection c) throws SQLException;
    }

    /** A database failure. Not a message for the user: the RPC layer reports it as an internal error. */
    public static final class StoreException extends RuntimeException {
        public StoreException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
