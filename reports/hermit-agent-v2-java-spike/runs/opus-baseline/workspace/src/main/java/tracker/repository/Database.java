package tracker.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * One SQLite connection, used by one caller at a time. SQLite serialises writes anyway,
 * and a single connection keeps transactions simple: {@link #tx} runs a unit of work
 * atomically and rolls it back on any exception.
 */
public final class Database implements AutoCloseable {
    @FunctionalInterface
    public interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private final Connection conn;

    public Database(String path) {
        try {
            conn = DriverManager.getConnection("jdbc:sqlite:" + path);
            try (Statement st = conn.createStatement()) {
                st.execute("PRAGMA foreign_keys = ON");
                st.execute("PRAGMA busy_timeout = 5000");
            }
            createSchema();
        } catch (SQLException e) {
            throw new DataException("cannot open database " + path, e);
        }
    }

    private void createSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS projects (
                  id         INTEGER PRIMARY KEY AUTOINCREMENT,
                  name       TEXT NOT NULL UNIQUE,
                  created_at TEXT NOT NULL
                )""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS issues (
                  id          INTEGER PRIMARY KEY AUTOINCREMENT,
                  project_id  INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                  title       TEXT NOT NULL,
                  description TEXT NOT NULL DEFAULT '',
                  priority    TEXT NOT NULL CHECK (priority IN ('low','medium','high')),
                  status      TEXT NOT NULL CHECK (status IN ('open','in_progress','done')),
                  created_at  TEXT NOT NULL,
                  updated_at  TEXT NOT NULL
                )""");
            st.execute("CREATE INDEX IF NOT EXISTS issues_project ON issues(project_id, status)");
            st.execute("""
                CREATE TABLE IF NOT EXISTS comments (
                  id         INTEGER PRIMARY KEY AUTOINCREMENT,
                  issue_id   INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                  body       TEXT NOT NULL,
                  created_at TEXT NOT NULL
                )""");
            st.execute("CREATE INDEX IF NOT EXISTS comments_issue ON comments(issue_id)");
        }
    }

    public synchronized <T> T tx(Work<T> work) {
        try {
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new DataException(e.getMessage(), e);
        }
    }

    @Override
    public synchronized void close() {
        try { conn.close(); } catch (SQLException ignored) { }
    }
}
