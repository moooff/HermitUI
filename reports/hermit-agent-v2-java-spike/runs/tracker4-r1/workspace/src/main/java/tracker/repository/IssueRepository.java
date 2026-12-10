package tracker.repository;

import tracker.model.Issue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class IssueRepository {
    private final Connection conn;

    public IssueRepository(Db db) { this.conn = db.conn(); }

    public Issue create(long projectId, String title, String description,
                        String priority, String status, long now) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO issues (project_id, title, description, priority, status, created_at)"
                + " VALUES (?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, priority);
            ps.setString(5, status);
            ps.setLong(6, now);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return new Issue(keys.getLong(1), projectId, title, description,
                        priority, status, now);
            }
        }
    }

    public List<Issue> list(long projectId, String status, String priority,
                            String q, int limit, int offset) throws SQLException {
        StringBuilder sql = new StringBuilder(
            "SELECT id, project_id, title, description, priority, status, created_at FROM issues WHERE project_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            params.add(status);
        }
        if (priority != null && !priority.isBlank()) {
            sql.append(" AND priority = ?");
            params.add(priority);
        }
        if (q != null && !q.isBlank()) {
            sql.append(" AND (title LIKE ? OR description LIKE ?)");
            params.add("%" + q + "%");
            params.add("%" + q + "%");
        }
        sql.append(" ORDER BY id LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object p = params.get(i);
                if (p instanceof Number n) ps.setLong(i + 1, n.longValue());
                else ps.setString(i + 1, (String) p);
            }
            return readAll(ps);
        }
    }

    public Issue byId(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, project_id, title, description, priority, status, created_at"
                + " FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            List<Issue> out = readAll(ps);
            return out.isEmpty() ? null : out.get(0);
        }
    }

    public boolean update(long id, String title, String description,
                          String priority) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE issues SET title = ?, description = ?, priority = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority);
            ps.setLong(4, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean setStatus(long id, String status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE issues SET status = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean delete(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public long countByStatus(long projectId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ?")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    public long countByStatus(long projectId, String status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status = ?")) {
            ps.setLong(1, projectId);
            ps.setString(2, status);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private static List<Issue> readAll(PreparedStatement ps) throws SQLException {
        List<Issue> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Issue(rs.getLong("id"), rs.getLong("project_id"),
                        rs.getString("title"), rs.getString("description"),
                        rs.getString("priority"), rs.getString("status"),
                        rs.getLong("created_at")));
            }
        }
        return out;
    }
}
