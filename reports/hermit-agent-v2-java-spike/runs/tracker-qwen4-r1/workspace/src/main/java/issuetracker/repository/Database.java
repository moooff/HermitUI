package issuetracker.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.nio.file.Path;

/** Opens the SQLite database and creates the schema. */
public class Database {
    private final String url;

    public Database(String file) {
        if (file == null || file.isBlank()) throw new IllegalArgumentException("database file must not be empty");
        this.url = "jdbc:sqlite:" + file;
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("SQLite JDBC driver missing", e);
        }
    }

    public Connection open() throws SQLException {
        Connection c = DriverManager.getConnection(url);
        c.createStatement().executeUpdate("PRAGMA foreign_keys = ON");
        return c;
    }

    public void initSchema() throws SQLException {
        try (Connection c = open(); Statement st = c.createStatement()) {
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS projects (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE,
                    created_at TEXT NOT NULL DEFAULT (datetime('now'))
                )""");
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS issues (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                    title TEXT NOT NULL,
                    description TEXT NOT NULL DEFAULT '',
                    priority TEXT NOT NULL DEFAULT 'MEDIUM',
                    status TEXT NOT NULL DEFAULT 'OPEN',
                    created_at TEXT NOT NULL DEFAULT (datetime('now'))
                )""");
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_issues_project ON issues(project_id)");
            st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS comments (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                    author TEXT NOT NULL DEFAULT '',
                    body TEXT NOT NULL,
                    created_at TEXT NOT NULL DEFAULT (datetime('now'))
                )""");
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_comments_issue ON comments(issue_id)");
        }
    }

    /** Creates a database in a temp folder (used by tests). */
    public static Database temp() throws Exception {
        Path p = Path.of(System.getProperty("java.io.tmpdir"),
                "issuetracker-test-" + System.nanoTime() + ".db");
        return new Database(p.toString());
    }
}
