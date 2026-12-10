package it.repository;

import it.model.Comment;
import it.model.Issue;
import it.model.Project;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Thin JDBC layer over SQLite. All SQL uses prepared statements. */
public class Db {

    private final Connection conn;

    public Db(String dbFile) throws SQLException {
        String url = "jdbc:sqlite:" + dbFile;
        this.conn = DriverManager.getConnection(url);
        conn.createStatement().execute("PRAGMA foreign_keys = ON");
    }

    public void close() throws SQLException {
        conn.close();
    }

    /** Creates the schema (idempotent). */
    public void createSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS projects (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
                );""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS issues (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                    title TEXT NOT NULL,
                    description TEXT NOT NULL DEFAULT '',
                    priority TEXT NOT NULL CHECK (priority IN ('low','medium','high')),
                    status TEXT NOT NULL CHECK (status IN ('open','in_progress','done')),
                    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
                );""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS comments (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                    body TEXT NOT NULL,
                    created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
                );""");
            st.execute("CREATE INDEX IF NOT EXISTS idx_issues_project ON issues(project_id, status);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_comments_issue ON comments(issue_id);");
        }
    }

    // ---------- projects ----------

    public Project createProject(String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO projects (name) VALUES (?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return projectById(keys.getLong(1)).orElseThrow();
            }
        }
    }

    public Optional<Project> projectById(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Optional.of(rowProject(rs));
                return Optional.empty();
            }
        }
    }

    public Optional<Project> projectByName(String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM projects WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Optional.of(rowProject(rs));
                return Optional.empty();
            }
        }
    }

    public List<Project> listProjects() throws SQLException {
        List<Project> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM projects ORDER BY id")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rowProject(rs));
            }
        }
        return out;
    }

    public boolean renameProject(long id, String newName) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE projects SET name = ? WHERE id = ?")) {
            ps.setString(1, newName);
            ps.setLong(2, id);
            return ps.executeUpdate() == 1;
        }
    }

    public boolean deleteProject(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() == 1;
        }
    }

    public long countUndoneIssues(long projectId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status != 'done'")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    public Map<String, Long> issueStatusCounts(long projectId) throws SQLException {
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        counts.put(Issue.STATUS_OPEN, 0L);
        counts.put(Issue.STATUS_IN_PROGRESS, 0L);
        counts.put(Issue.STATUS_DONE, 0L);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT status, COUNT(*) FROM issues WHERE project_id = ? GROUP BY status")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) counts.put(rs.getString(1), rs.getLong(2));
            }
        }
        return counts;
    }

    // ---------- issues ----------

    public Issue createIssue(long projectId, String title, String description, String priority, String status)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO issues (project_id, title, description, priority, status) VALUES (?,?,?,?,?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, priority);
            ps.setString(5, status);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return issueById(keys.getLong(1)).orElseThrow();
            }
        }
    }

    public Optional<Issue> issueById(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Optional.of(rowIssue(rs));
                return Optional.empty();
            }
        }
    }

    public List<Issue> listIssues(long projectId, String status, String priority, String q,
                                  int limit, int offset) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT * FROM issues WHERE project_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        if (status != null && !status.isEmpty()) {
            sql.append(" AND status = ?");
            args.add(status);
        }
        if (priority != null && !priority.isEmpty()) {
            sql.append(" AND priority = ?");
            args.add(priority);
        }
        if (q != null && !q.isEmpty()) {
            sql.append(" AND (title LIKE ? OR description LIKE ?)");
            String like = "%" + q + "%";
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);

        List<Issue> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) {
                Object a = args.get(i);
                if (a instanceof String s) ps.setString(i + 1, s);
                else ps.setLong(i + 1, ((Number) a).longValue());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rowIssue(rs));
            }
        }
        return out;
    }

    public boolean updateIssue(long id, String title, String description, String priority) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE issues SET title = ?, description = ?, priority = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority);
            ps.setLong(4, id);
            return ps.executeUpdate() == 1;
        }
    }

    public boolean setStatus(long id, String status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE issues SET status = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, id);
            return ps.executeUpdate() == 1;
        }
    }

    public boolean deleteIssue(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() == 1;
        }
    }

    // ---------- comments ----------

    public Comment addComment(long issueId, String body) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO comments (issue_id, body) VALUES (?,?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, issueId);
            ps.setString(2, body);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return commentById(keys.getLong(1)).orElseThrow();
            }
        }
    }

    public Optional<Comment> commentById(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM comments WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Optional.of(rowComment(rs));
                return Optional.empty();
            }
        }
    }

    public List<Comment> listComments(long issueId) throws SQLException {
        List<Comment> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM comments WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rowComment(rs));
            }
        }
        return out;
    }

    // ---------- rows ----------

    private static Project rowProject(ResultSet rs) throws SQLException {
        return new Project(rs.getLong("id"), rs.getString("name"), rs.getString("created_at"));
    }

    private static Issue rowIssue(ResultSet rs) throws SQLException {
        return new Issue(rs.getLong("id"), rs.getLong("project_id"), rs.getString("title"),
                rs.getString("description"), rs.getString("priority"), rs.getString("status"),
                rs.getString("created_at"));
    }

    private static Comment rowComment(ResultSet rs) throws SQLException {
        return new Comment(rs.getLong("id"), rs.getLong("issue_id"), rs.getString("body"),
                rs.getString("created_at"));
    }
}
