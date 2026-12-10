package tracker.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** Owns the single SQLite connection and creates the schema on startup. */
public class Db {
    public static final String DRIVER = "org.sqlite.JDBC";

    private final Connection conn;

    public Db(String dbFile) throws SQLException {
        try { Class.forName(DRIVER); } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not on classpath", e);
        }
        String url = dbFile == null || dbFile.isBlank() ? "jdbc:sqlite::memory:" : "jdbc:sqlite:" + dbFile;
        this.conn = DriverManager.getConnection(url);
        this.conn.setAutoCommit(true);
        createSchema();
    }

    public Connection conn() { return conn; }

    public void close() throws SQLException { conn.close(); }

    private void createSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS projects (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE,
                    created_at INTEGER NOT NULL
                )""");
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS issues (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                    title TEXT NOT NULL,
                    description TEXT NOT NULL DEFAULT '',
                    priority TEXT NOT NULL DEFAULT 'medium' CHECK (priority IN ('low','medium','high')),
                    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open','in_progress','done')),
                    created_at INTEGER NOT NULL
                )""");
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS comments (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                    body TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )""");
        } catch (SQLException e) {
            throw e;
        }
    }
}
