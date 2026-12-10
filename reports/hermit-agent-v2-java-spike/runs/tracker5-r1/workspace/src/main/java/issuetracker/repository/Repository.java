package issuetracker.repository;

import issuetracker.model.Comment;
import issuetracker.model.Issue;
import issuetracker.model.Project;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * JDBC access to the SQLite database. All statements are prepared.
 * Throws {@link NotFound} when a row is missing and {@link Conflict}
 * when a unique constraint is violated.
 */
public class Repository {
    private final Connection conn;

    public Repository(Connection conn) {
        this.conn = conn;
    }

    // ------------------------------------------------------------------ setup

    public void createSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS projects (
                    id    INTEGER PRIMARY KEY AUTOINCREMENT,
                    name  TEXT NOT NULL UNIQUE
                )""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS issues (
                    id          INTEGER PRIMARY KEY AUTOINCREMENT,
                    project_id  INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                    title       TEXT NOT NULL,
                    description TEXT NOT NULL DEFAULT '',
                    priority    TEXT NOT NULL DEFAULT 'medium'
                        CHECK (priority IN ('low','medium','high')),
                    status      TEXT NOT NULL DEFAULT 'open'
                        CHECK (status IN ('open','in_progress','done')),
                    created_at  INTEGER NOT NULL
                )""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS comments (
                    id         INTEGER PRIMARY KEY AUTOINCREMENT,
                    issue_id   INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                    author     TEXT NOT NULL,
                    body       TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )""");
        }
    }

    // ---------------------------------------------------------------- projects

    public long createProject(String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO projects (name) VALUES (?)")) {
            ps.setString(1, name);
            ps.executeUpdate();
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                throw new Conflict("A project named \"" + name + "\" already exists");
            }
            throw e;
        }
        return lastInsertId("projects", "name", name);
    }

    public Project getProject(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, name FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new NotFound("Project " + id + " not found");
                return new Project(rs.getLong("id"), rs.getString("name"));
            }
        }
    }

    public List<Project> listProjects() throws SQLException {
        List<Project> out = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, name FROM projects ORDER BY id")) {
            while (rs.next()) out.add(new Project(rs.getLong("id"), rs.getString("name")));
        }
        return out;
    }

    public void renameProject(long id, String name) throws SQLException {
        getProject(id); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE projects SET name = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setLong(2, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            if (isUniqueViolation(e)) {
                throw new Conflict("A project named \"" + name + "\" already exists");
            }
            throw e;
        }
    }

    public void deleteProject(long id) throws SQLException {
        getProject(id); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** Number of issues on the project that are not in status 'done'. */
    public long countOpenIssues(long projectId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status <> 'done'")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    // ------------------------------------------------------------------ issues

    public long createIssue(long projectId, String title, String description,
                            String priority) throws SQLException {
        getProject(projectId); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO issues (project_id, title, description, priority, status, created_at)"
                        + " VALUES (?, ?, ?, ?, 'open', ?)")) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description == null ? "" : description);
            ps.setString(4, priority);
            ps.setLong(5, System.currentTimeMillis());
            ps.executeUpdate();
        }
        return lastInsertId("issues", "project_id", projectId);
    }

    public Issue getIssue(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new NotFound("Issue " + id + " not found");
                return readIssue(rs);
            }
        }
    }

    public List<Issue> listIssues(long projectId, String status, String priority,
                                  String q, int limit, int offset) throws SQLException {
        getProject(projectId); // 404 if missing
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
        sql.append(" ORDER BY id LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        List<Issue> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) {
                Object a = args.get(i);
                if (a instanceof Integer || a instanceof Long) ps.setLong(i + 1, ((Number) a).longValue());
                else ps.setString(i + 1, a.toString());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(readIssue(rs));
            }
        }
        return out;
    }

    public void updateIssue(long id, String title, String description, String priority)
            throws SQLException {
        getIssue(id); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE issues SET title = ?, description = ?, priority = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority);
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    public void setIssueStatus(long id, String status) throws SQLException {
        getIssue(id); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE issues SET status = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    public void deleteIssue(long id) throws SQLException {
        getIssue(id); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** Issue counts per status for a project, as status -> count. */
    public Map<String, Long> issueStats(long projectId) throws SQLException {
        getProject(projectId); // 404 if missing
        Map<String, Long> counts = new java.util.LinkedHashMap<>();
        counts.put("open", 0L);
        counts.put("in_progress", 0L);
        counts.put("done", 0L);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT status, COUNT(*) FROM issues WHERE project_id = ? GROUP BY status")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) counts.put(rs.getString("status"), rs.getLong(2));
            }
        }
        return counts;
    }

    // --------------------------------------------------------------- comments

    public long addComment(long issueId, String author, String body) throws SQLException {
        getIssue(issueId); // 404 if missing
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO comments (issue_id, author, body, created_at) VALUES (?, ?, ?, ?)")) {
            ps.setLong(1, issueId);
            ps.setString(2, author == null ? "anonymous" : author);
            ps.setString(3, body);
            ps.setLong(4, System.currentTimeMillis());
            ps.executeUpdate();
        }
        return lastInsertId("comments", "issue_id", issueId);
    }

    public List<Comment> listComments(long issueId) throws SQLException {
        getIssue(issueId); // 404 if missing
        List<Comment> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT * FROM comments WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Comment(rs.getLong("id"), rs.getLong("issue_id"),
                            rs.getString("author"), rs.getString("body"),
                            rs.getLong("created_at")));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private Issue readIssue(ResultSet rs) throws SQLException {
        return new Issue(rs.getLong("id"), rs.getLong("project_id"), rs.getString("title"),
                rs.getString("description"), rs.getString("priority"), rs.getString("status"),
                rs.getLong("created_at"));
    }

    private long lastInsertId(String table, String column, Object key) throws SQLException {
        String sql = "SELECT id FROM " + table + " WHERE " + column + " = ? ORDER BY id DESC LIMIT 1";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (key instanceof Number n) ps.setLong(1, n.longValue());
            else ps.setString(1, String.valueOf(key));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    private static boolean isUniqueViolation(SQLException e) {
        String s = (e.getMessage() == null ? "" : e.getMessage()).toLowerCase();
        return s.contains("unique");
    }
}
