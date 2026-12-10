package issuetracker.repository;

import issuetracker.model.Issue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class IssueRepository {
    private final Database db;

    public IssueRepository(Database db) {
        this.db = db;
    }

    public long create(long projectId, String title, String description,
                       String priority, String status, String createdAt) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO issues (project_id, title, description, priority, status, created_at) " +
                 "VALUES (?, ?, ?, ?, ?, ?)",
                 Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, priority);
            ps.setString(5, status);
            ps.setString(6, createdAt);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public Optional<Issue> findById(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id, project_id, title, description, priority, status, created_at " +
                 "FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Optional.of(row(rs));
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public List<Issue> list(long projectId, String status, String priority, String q,
                            int limit, int offset) {
        StringBuilder sql = new StringBuilder(
            "SELECT id, project_id, title, description, priority, status, created_at FROM issues WHERE project_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        if (status != null && !status.isEmpty()) {
            sql.append(" AND status = ?");
            params.add(status);
        }
        if (priority != null && !priority.isEmpty()) {
            sql.append(" AND priority = ?");
            params.add(priority);
        }
        if (q != null && !q.isEmpty()) {
            sql.append(" AND (title LIKE ? OR description LIKE ?)");
            params.add("%" + q + "%");
            params.add("%" + q + "%");
        }
        sql.append(" ORDER BY id LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object p = params.get(i);
                if (p instanceof Integer) ps.setInt(i + 1, (Integer) p);
                else if (p instanceof Long) ps.setLong(i + 1, (Long) p);
                else ps.setString(i + 1, (String) p);
            }
            try (ResultSet rs = ps.executeQuery()) {
                List<Issue> out = new ArrayList<>();
                while (rs.next()) out.add(row(rs));
                return out;
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void update(long id, String title, String description, String priority) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE issues SET title = ?, description = ?, priority = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority);
            ps.setLong(4, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void setStatus(long id, String status) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("UPDATE issues SET status = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void delete(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public long countByStatus(long projectId) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status = 'open'")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private static Issue row(ResultSet rs) throws SQLException {
        return new Issue(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                          rs.getString(5), rs.getString(6), rs.getString(7));
    }
}
