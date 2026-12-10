package issuetracker.repository;

import issuetracker.model.*;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class IssueRepository {
    private final Database db;

    public IssueRepository(Database db) { this.db = db; }

    /** Filter object for listing issues of a project. null / blank values mean "no filter". */
    public record Filter(Status status, Priority priority, String q, int limit, int offset) {
        public static Filter of(Status status, Priority priority, String q, int limit, int offset) {
            return new Filter(status, priority, (q == null || q.isBlank()) ? null : q.trim(),
                    limit < 0 ? 50 : Math.min(limit, 500), Math.max(offset, 0));
        }
    }

    public List<Issue> findFiltered(long projectId, Filter f) throws SQLException {
        StringBuilder sql = new StringBuilder(
            "SELECT * FROM issues WHERE project_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        if (f.status() != null) { sql.append(" AND status = ?"); args.add(f.status().name()); }
        if (f.priority() != null) { sql.append(" AND priority = ?"); args.add(f.priority().name()); }
        if (f.q() != null) {
            sql.append(" AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
            String like = "%" + escape(f.q()) + "%";
            args.add(like); args.add(like);
        }
        sql.append(" ORDER BY id DESC LIMIT ? OFFSET ?");
        args.add(f.limit()); args.add(f.offset());

        List<Issue> out = new ArrayList<>();
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(map(rs));
            }
        }
        return out;
    }

    public int countFiltered(long projectId, Filter f) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM issues WHERE project_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        if (f.status() != null) { sql.append(" AND status = ?"); args.add(f.status().name()); }
        if (f.priority() != null) { sql.append(" AND priority = ?"); args.add(f.priority().name()); }
        if (f.q() != null) {
            sql.append(" AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
            String like = "%" + escape(f.q()) + "%";
            args.add(like); args.add(like);
        }
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    public Issue findById(long id) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public Issue insert(long projectId, String title, String description, Priority priority) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO issues(project_id,title,description,priority,status) VALUES(?,?,?,?,'OPEN')",
                 Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description == null ? "" : description);
            ps.setString(4, priority.name());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return findById(keys.getLong(1));
            }
        }
    }

    public Issue update(long id, String title, String description, Priority priority) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE issues SET title = ?, description = ?, priority = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description == null ? "" : description);
            ps.setString(3, priority.name());
            ps.setLong(4, id);
            return ps.executeUpdate() > 0 ? findById(id) : null;
        }
    }

    public Issue updateStatus(long id, Status status) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement("UPDATE issues SET status = ? WHERE id = ?")) {
            ps.setString(1, status.name());
            ps.setLong(2, id);
            return ps.executeUpdate() > 0 ? findById(id) : null;
        }
    }

    public boolean delete(long id) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public int countByStatus(long projectId, Status status) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status = ?")) {
            ps.setLong(1, projectId);
            ps.setString(2, status.name());
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }

    public int countNotDone(long projectId) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status <> 'DONE'")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Issue map(ResultSet rs) throws SQLException {
        Issue i = new Issue();
        i.setId(rs.getLong("id"));
        i.setProjectId(rs.getLong("project_id"));
        i.setTitle(rs.getString("title"));
        i.setDescription(rs.getString("description"));
        i.setPriority(Priority.valueOf(rs.getString("priority")));
        i.setStatus(Status.valueOf(rs.getString("status")));
        String ca = rs.getString("created_at");
        i.setCreatedAt(ca == null ? null : Instant.parse(ca.replace(' ', 'T') + "Z"));
        return i;
    }
}
