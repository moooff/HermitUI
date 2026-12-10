package issue.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Owns the single SQLite connection, creates the schema on startup and offers small helpers so
 * the repositories only write SQL with prepared statements.
 *
 * <p>All helper methods are {@code synchronized}: the HTTP server runs a thread pool, and SQLite
 * here is used with one connection shared by those threads. Timestamps are stored as UTC text
 * ({@code 2026-01-01T12:34:56Z}), which sorts correctly in lexicographic order.</p>
 */
public final class Database implements AutoCloseable {

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final Connection connection;
    private final String url;

    public Database(String path) throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not on the classpath", e);
        }
        this.url = ":memory:".equals(path) ? "jdbc:sqlite::memory:" : "jdbc:sqlite:" + path;
        this.connection = DriverManager.getConnection(url);
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON");
            st.execute("PRAGMA busy_timeout = 5000");
            // The rollback journal keeps the file portable (no shared-memory mapping, which some
            // sandboxes and network filesystems do not support) and still gives full transactions.
            st.execute("PRAGMA journal_mode = DELETE");
        }
        createSchema();
    }

    /** Creates the tables and indexes. Idempotent, so an existing database is left untouched. */
    private void createSchema() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS projects (
                        id         INTEGER PRIMARY KEY AUTOINCREMENT,
                        name       TEXT NOT NULL UNIQUE COLLATE NOCASE,
                        created_at TEXT NOT NULL
                    )
                    """);
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS issues (
                        id          INTEGER PRIMARY KEY AUTOINCREMENT,
                        project_id  INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                        title       TEXT NOT NULL,
                        description TEXT NOT NULL DEFAULT '',
                        priority    TEXT NOT NULL,
                        status      TEXT NOT NULL,
                        created_at  TEXT NOT NULL,
                        updated_at  TEXT NOT NULL
                    )
                    """);
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_issues_project ON issues(project_id)");
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_issues_status ON issues(project_id, status)");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS comments (
                        id         INTEGER PRIMARY KEY AUTOINCREMENT,
                        issue_id   INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                        body       TEXT NOT NULL,
                        author     TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                    """);
            st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_comments_issue ON comments(issue_id)");
        }
    }

    /** A row mapper: turn the current row of a {@link ResultSet} into an object. */
    public interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    /** Runs a prepared statement with parameters and maps the first row, or returns {@code null}. */
    public synchronized <T> T queryFirst(String sql, RowMapper<T> mapper, Object... params)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapper.map(rs) : null;
            }
        }
    }

    /** Runs a prepared statement with parameters and maps every row. */
    public synchronized <T> java.util.List<T> queryAll(String sql, RowMapper<T> mapper, Object... params)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                java.util.List<T> out = new java.util.ArrayList<>();
                while (rs.next()) {
                    out.add(mapper.map(rs));
                }
                return out;
            }
        }
    }

    /** Runs an insert/update/delete and returns the number of affected rows. */
    public synchronized int update(String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        }
    }

    /** Runs an insert and returns the generated row id. */
    public synchronized long insertReturningId(String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, params);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
            return -1;
        }
    }

    /** Runs {@code work} inside a transaction; a thrown exception rolls everything back. */
    public synchronized <T> T inTransaction(SqlWork<T> work) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            T result = work.run();
            connection.commit();
            return result;
        } catch (RuntimeException | SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    /** Body of a transaction. */
    public interface SqlWork<T> {
        T run() throws SQLException;
    }

    private static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p instanceof Integer n) {
                ps.setInt(i + 1, n);
            } else if (p instanceof Long n) {
                ps.setLong(i + 1, n);
            } else if (p == null) {
                ps.setNull(i + 1, java.sql.Types.NULL);
            } else {
                ps.setObject(i + 1, p);
            }
        }
    }

    /** Current time as UTC text the database stores. */
    public static String now() {
        return TS.format(Instant.now());
    }

    public String url() {
        return url;
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
