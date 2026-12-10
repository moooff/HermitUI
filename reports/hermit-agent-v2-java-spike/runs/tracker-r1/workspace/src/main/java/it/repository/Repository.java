package it.repository;

import it.model.Models.Comment;
import it.model.Models.Issue;
import it.model.Models.Project;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** All database access. Prepared statements only. */
public class Repository implements AutoCloseable {
    private final Connection conn;

    public Repository(Connection conn) {
        this.conn = conn;
    }

    public static void createSchema(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS projects (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE,
                    created_at TEXT NOT NULL
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS issues (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    project_id INTEGER NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                    title TEXT NOT NULL,
                    description TEXT NOT NULL DEFAULT '',
                    priority TEXT NOT NULL CHECK (priority IN ('low','medium','high')),
                    status TEXT NOT NULL CHECK (status IN ('open','in_progress','done')),
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                )""");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS comments (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    issue_id INTEGER NOT NULL REFERENCES issues(id) ON DELETE CASCADE,
                    body TEXT NOT NULL,
                    created_at TEXT NOT NULL
                )""");
        }
    }

    // ---------- projects ----------

    public Project createProject(String name, Instant at) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "INSERT INTO projects (name, created_at) VALUES (?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            p.setString(1, name);
            p.setString(2, at.toString());
            p.executeUpdate();
            try (ResultSet k = p.getGeneratedKeys()) {
                k.next();
                Project pr = new Project();
                pr.id = k.getLong(1);
                pr.name = name;
                pr.createdAt = at;
                return pr;
            }
        }
    }

    public List<Project> listProjects() throws SQLException {
        List<Project> out = new ArrayList<>();
        try (PreparedStatement p = conn.prepareStatement(
                "SELECT id, name, created_at FROM projects ORDER BY id")) {
            readProjects(p.executeQuery(), out);
        }
        return out;
    }

    public Optional<Project> findProject(long id) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "SELECT id, name, created_at FROM projects WHERE id = ?")) {
            p.setLong(1, id);
            List<Project> out = new ArrayList<>();
            readProjects(p.executeQuery(), out);
            return out.isEmpty() ? Optional.empty() : Optional.of(out.get(0));
        }
    }

    public Optional<Project> findProjectByName(String name) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "SELECT id, name, created_at FROM projects WHERE name = ?")) {
            p.setString(1, name);
            List<Project> out = new ArrayList<>();
            readProjects(p.executeQuery(), out);
            return out.isEmpty() ? Optional.empty() : Optional.of(out.get(0));
        }
    }

    public boolean renameProject(long id, String name) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "UPDATE projects SET name = ? WHERE id = ?")) {
            p.setString(1, name);
            p.setLong(2, id);
            return p.executeUpdate() == 1;
        }
    }

    public boolean deleteProject(long id) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement("DELETE FROM projects WHERE id = ?")) {
            p.setLong(1, id);
            return p.executeUpdate() == 1;
        }
    }

    private static void readProjects(ResultSet rs, List<Project> out) throws SQLException {
        while (rs.next()) {
            Project pr = new Project();
            pr.id = rs.getLong("id");
            pr.name = rs.getString("name");
            pr.createdAt = Instant.parse(rs.getString("created_at"));
            out.add(pr);
        }
    }

    // ---------- issues ----------

    public Issue createIssue(long projectId, String title, String description,
                             String priority, Instant at) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "INSERT INTO issues (project_id, title, description, priority, status, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, 'open', ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            p.setLong(1, projectId);
            p.setString(2, title);
            p.setString(3, description);
            p.setString(4, priority);
            p.setString(5, at.toString());
            p.setString(6, at.toString());
            p.executeUpdate();
            try (ResultSet k = p.getGeneratedKeys()) {
                k.next();
                Issue i = new Issue();
                i.id = k.getLong(1);
                i.projectId = projectId;
                i.title = title;
                i.description = description;
                i.priority = priority;
                i.status = "open";
                i.createdAt = at;
                i.updatedAt = at;
                return i;
            }
        }
    }

    public Optional<Issue> findIssue(long id) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "SELECT * FROM issues WHERE id = ?")) {
            p.setLong(1, id);
            List<Issue> out = new ArrayList<>();
            readIssues(p.executeQuery(), out);
            return out.isEmpty() ? Optional.empty() : Optional.of(out.get(0));
        }
    }

    /** List a project's issues with optional filters and paging. */
    public List<Issue> listIssues(long projectId, String status, String priority,
                                  String q, int limit, int offset) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT * FROM issues WHERE project_id = ?");
        if (status != null) sql.append(" AND status = ?");
        if (priority != null) sql.append(" AND priority = ?");
        if (q != null) sql.append(" AND (title LIKE ? OR description LIKE ?)");
        sql.append(" ORDER BY id LIMIT ? OFFSET ?");
        try (PreparedStatement p = conn.prepareStatement(sql.toString())) {
            int n = 1;
            p.setLong(n++, projectId);
            if (status != null) p.setString(n++, status);
            if (priority != null) p.setString(n++, priority);
            if (q != null) { p.setString(n++, "%" + q + "%"); p.setString(n++, "%" + q + "%"); }
            p.setInt(n, limit);
            p.setInt(n + 1, offset);
            List<Issue> out = new ArrayList<>();
            readIssues(p.executeQuery(), out);
            return out;
        }
    }

    public int countIssues(long projectId, String status, String priority, String q) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM issues WHERE project_id = ?");
        if (status != null) sql.append(" AND status = ?");
        if (priority != null) sql.append(" AND priority = ?");
        if (q != null) sql.append(" AND (title LIKE ? OR description LIKE ?)");
        try (PreparedStatement p = conn.prepareStatement(sql.toString())) {
            int n = 1;
            p.setLong(n++, projectId);
            if (status != null) p.setString(n++, status);
            if (priority != null) p.setString(n++, priority);
            if (q != null) { p.setString(n++, "%" + q + "%"); p.setString(n, "%" + q + "%"); }
            try (ResultSet rs = p.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public int countIssuesByStatus(long projectId, String status) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status = ?")) {
            p.setLong(1, projectId);
            p.setString(2, status);
            try (ResultSet rs = p.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public boolean updateIssue(long id, String title, String description,
                               String priority, Instant at) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "UPDATE issues SET title = ?, description = ?, priority = ?, updated_at = ? WHERE id = ?")) {
            p.setString(1, title);
            p.setString(2, description);
            p.setString(3, priority);
            p.setString(4, at.toString());
            p.setLong(5, id);
            return p.executeUpdate() == 1;
        }
    }

    public boolean setIssueStatus(long id, String status, Instant at) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "UPDATE issues SET status = ?, updated_at = ? WHERE id = ?")) {
            p.setString(1, status);
            p.setString(2, at.toString());
            p.setLong(3, id);
            return p.executeUpdate() == 1;
        }
    }

    public boolean deleteIssue(long id) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            p.setLong(1, id);
            return p.executeUpdate() == 1;
        }
    }

    private static void readIssues(ResultSet rs, List<Issue> out) throws SQLException {
        while (rs.next()) {
            Issue i = new Issue();
            i.id = rs.getLong("id");
            i.projectId = rs.getLong("project_id");
            i.title = rs.getString("title");
            i.description = rs.getString("description");
            i.priority = rs.getString("priority");
            i.status = rs.getString("status");
            i.createdAt = Instant.parse(rs.getString("created_at"));
            i.updatedAt = Instant.parse(rs.getString("updated_at"));
            out.add(i);
        }
    }

    // ---------- comments ----------

    public Comment addComment(long issueId, String body, Instant at) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(
                "INSERT INTO comments (issue_id, body, created_at) VALUES (?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            p.setLong(1, issueId);
            p.setString(2, body);
            p.setString(3, at.toString());
            p.executeUpdate();
            try (ResultSet k = p.getGeneratedKeys()) {
                k.next();
                Comment c = new Comment();
                c.id = k.getLong(1);
                c.issueId = issueId;
                c.body = body;
                c.createdAt = at;
                return c;
            }
        }
    }

    public List<Comment> listComments(long issueId) throws SQLException {
        List<Comment> out = new ArrayList<>();
        try (PreparedStatement p = conn.prepareStatement(
                "SELECT id, issue_id, body, created_at FROM comments WHERE issue_id = ? ORDER BY id")) {
            p.setLong(1, issueId);
            ResultSet rs = p.executeQuery();
            while (rs.next()) {
                Comment c = new Comment();
                c.id = rs.getLong("id");
                c.issueId = rs.getLong("issue_id");
                c.body = rs.getString("body");
                c.createdAt = Instant.parse(rs.getString("created_at"));
                out.add(c);
            }
            return out;
        }
    }

    @Override
    public void close() throws SQLException {
        conn.close();
    }
}
