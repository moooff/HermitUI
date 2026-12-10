package tracker.repository;

import tracker.model.Issue;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class IssueRepository {
    private final Db db;

    public IssueRepository(Db db) {
        this.db = db;
    }

    public Issue create(long projectId, String title, String description, String priority) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "INSERT INTO issues (project_id, title, description, priority, status) VALUES (?, ?, ?, ?, 'open')",
                java.sql.Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, priority);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return byId(keys.getLong(1));
            }
        }
    }

    public List<Issue> listByProject(long projectId, String status, String priority, String q,
                                     int limit, int offset) throws SQLException {
        StringBuilder sql = new StringBuilder(
                "SELECT id, project_id, title, description, priority, status, created_at FROM issues WHERE project_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            args.add(status.trim());
        }
        if (priority != null && !priority.isBlank()) {
            sql.append(" AND priority = ?");
            args.add(priority.trim());
        }
        if (q != null && !q.isBlank()) {
            sql.append(" AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
            String like = "%" + escapeLike(q.trim()) + "%";
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY id LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);

        List<Issue> out = new ArrayList<>();
        try (PreparedStatement ps = db.conn().prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) {
                Object a = args.get(i);
                if (a instanceof Number n) ps.setLong(i + 1, n.longValue());
                else ps.setString(i + 1, a.toString());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(map(rs));
            }
        }
        return out;
    }

    public Issue byId(long id) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT id, project_id, title, description, priority, status, created_at FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public boolean update(long id, String title, String description, String priority) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "UPDATE issues SET title = ?, description = ?, priority = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority);
            ps.setLong(4, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean setStatus(long id, String status) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "UPDATE issues SET status = ? WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean delete(long id) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public Map<String, Long> countByStatus(long projectId) throws SQLException {
        Map<String, Long> counts = new HashMap<>();
        counts.put("open", 0L);
        counts.put("in_progress", 0L);
        counts.put("done", 0L);
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT status, COUNT(*) FROM issues WHERE project_id = ? GROUP BY status")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) counts.put(rs.getString(1), (long) rs.getLong(2));
            }
        }
        return counts;
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Issue map(ResultSet rs) throws SQLException {
        return new Issue(rs.getLong("id"), rs.getLong("project_id"), rs.getString("title"),
                rs.getString("description"), rs.getString("priority"), rs.getString("status"),
                rs.getString("created_at"));
    }
}
