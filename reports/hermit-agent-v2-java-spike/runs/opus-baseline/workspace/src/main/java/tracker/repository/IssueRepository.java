package tracker.repository;

import tracker.model.Issue;
import tracker.model.IssueQuery;
import tracker.model.Page;
import tracker.model.Priority;
import tracker.model.Stats;
import tracker.model.Status;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class IssueRepository {
    private static final String COLUMNS =
            "id, project_id, title, description, priority, status, created_at, updated_at";
    /** High priority first, then the oldest issue first. */
    private static final String ORDER =
            " ORDER BY CASE priority WHEN 'high' THEN 0 WHEN 'medium' THEN 1 ELSE 2 END, id";

    public Optional<Issue> findById(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            ResultSet rs = ps.executeQuery();
            return rs.next() ? Optional.of(map(rs)) : Optional.empty();
        }
    }

    public Page<Issue> find(Connection c, long projectId, IssueQuery q) throws SQLException {
        StringBuilder where = new StringBuilder(" FROM issues WHERE project_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        if (q.status() != null) { where.append(" AND status = ?"); args.add(q.status().wire()); }
        if (q.priority() != null) { where.append(" AND priority = ?"); args.add(q.priority().wire()); }
        if (q.text() != null && !q.text().isBlank()) {
            where.append(" AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
            String like = "%" + q.text().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            args.add(like);
            args.add(like);
        }
        int total;
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*)" + where)) {
            bind(ps, args);
            ResultSet rs = ps.executeQuery();
            rs.next();
            total = rs.getInt(1);
        }
        List<Issue> items = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + where + ORDER + " LIMIT ? OFFSET ?")) {
            List<Object> paged = new ArrayList<>(args);
            paged.add(q.limit());
            paged.add(q.offset());
            bind(ps, paged);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) items.add(map(rs));
        }
        return new Page<>(items, total, q.limit(), q.offset());
    }

    public Issue insert(Connection c, long projectId, String title, String description, Priority priority, String now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO issues(project_id, title, description, priority, status, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, projectId);
            ps.setString(2, title);
            ps.setString(3, description);
            ps.setString(4, priority.wire());
            ps.setString(5, Status.OPEN.wire());
            ps.setString(6, now);
            ps.setString(7, now);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return new Issue(keys.getLong(1), projectId, title, description, priority, Status.OPEN, now, now);
        }
    }

    public void update(Connection c, long id, String title, String description, Priority priority, String now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE issues SET title = ?, description = ?, priority = ?, updated_at = ? WHERE id = ?")) {
            ps.setString(1, title);
            ps.setString(2, description);
            ps.setString(3, priority.wire());
            ps.setString(4, now);
            ps.setLong(5, id);
            ps.executeUpdate();
        }
    }

    public void setStatus(Connection c, long id, Status status, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE issues SET status = ?, updated_at = ? WHERE id = ?")) {
            ps.setString(1, status.wire());
            ps.setString(2, now);
            ps.setLong(3, id);
            ps.executeUpdate();
        }
    }

    public void delete(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM issues WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    public Stats stats(Connection c, long projectId) throws SQLException {
        int open = 0, inProgress = 0, done = 0;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT status, COUNT(*) FROM issues WHERE project_id = ? GROUP BY status")) {
            ps.setLong(1, projectId);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                int n = rs.getInt(2);
                switch (Status.parse(rs.getString(1)).orElseThrow()) {
                    case OPEN -> open = n;
                    case IN_PROGRESS -> inProgress = n;
                    case DONE -> done = n;
                }
            }
        }
        return new Stats(projectId, open, inProgress, done);
    }

    private static void bind(PreparedStatement ps, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
    }

    private static Issue map(ResultSet rs) throws SQLException {
        return new Issue(rs.getLong("id"), rs.getLong("project_id"), rs.getString("title"), rs.getString("description"),
                Priority.parse(rs.getString("priority")).orElseThrow(), Status.parse(rs.getString("status")).orElseThrow(),
                rs.getString("created_at"), rs.getString("updated_at"));
    }
}
