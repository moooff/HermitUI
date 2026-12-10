package issue.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import issue.model.Issue;
import issue.model.IssueQuery;
import issue.model.Priority;
import issue.model.Status;

/**
 * Issues table access, including the filtered and paged listing used by
 * {@code GET /api/projects/{id}/issues}.
 */
public class IssueRepository {

    private static final String COLUMNS =
            "id, project_id, title, description, priority, status, created_at, updated_at";

    private final Database db;

    public IssueRepository(Database db) {
        this.db = db;
    }

    private Issue map(ResultSet rs) throws SQLException {
        return new Issue(
                rs.getLong("id"),
                rs.getLong("project_id"),
                rs.getString("title"),
                rs.getString("description"),
                Priority.parse(rs.getString("priority")),
                Status.parse(rs.getString("status")),
                rs.getString("created_at"),
                rs.getString("updated_at"));
    }

    /**
     * Issues of a project, ordered by priority (high first), status and id.
     *
     * <p>The {@code ?status=}, {@code ?priority=} and {@code ?q=} filters are appended as bound
     * parameters; {@code LIMIT ? OFFSET ?} does the paging. {@code q} is matched case-insensitively
     * in title and description.</p>
     */
    public List<Issue> findFiltered(long projectId, IssueQuery query) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM issues WHERE project_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        if (query.status() != null) {
            sql.append(" AND status = ?");
            params.add(query.status().value());
        }
        if (query.priority() != null) {
            sql.append(" AND priority = ?");
            params.add(query.priority().value());
        }
        if (query.q() != null) {
            sql.append(" AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
            String like = "%" + escapeLike(query.q()) + "%";
            params.add(like);
            params.add(like);
        }
        sql.append(" ORDER BY CASE priority WHEN 'high' THEN 0 WHEN 'medium' THEN 1 ELSE 2 END,")
                .append(" CASE status WHEN 'open' THEN 0 WHEN 'in_progress' THEN 1 ELSE 2 END,")
                .append(" id DESC");
        sql.append(" LIMIT ? OFFSET ?");
        params.add(query.limit());
        params.add(query.offset());
        return db.queryAll(sql.toString(), this::map, params.toArray());
    }

    /** Total number of issues of a project matching the same filters (ignoring paging). */
    public int countFiltered(long projectId, IssueQuery query) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM issues WHERE project_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        if (query.status() != null) {
            sql.append(" AND status = ?");
            params.add(query.status().value());
        }
        if (query.priority() != null) {
            sql.append(" AND priority = ?");
            params.add(query.priority().value());
        }
        if (query.q() != null) {
            sql.append(" AND (title LIKE ? ESCAPE '\\' OR description LIKE ? ESCAPE '\\')");
            String like = "%" + escapeLike(query.q()) + "%";
            params.add(like);
            params.add(like);
        }
        Integer n = db.queryFirst(sql.toString(), rs -> rs.getInt(1), params.toArray());
        return n == null ? 0 : n;
    }

    /** Every issue of a project, newest first (no paging). */
    public List<Issue> findAllByProject(long projectId) throws SQLException {
        return db.queryAll("SELECT " + COLUMNS + " FROM issues WHERE project_id = ? ORDER BY id DESC",
                this::map, projectId);
    }

    public Optional<Issue> findById(long id) throws SQLException {
        return Optional.ofNullable(db.queryFirst(
                "SELECT " + COLUMNS + " FROM issues WHERE id = ?", this::map, id));
    }

    public long insert(long projectId, String title, String description, Priority priority, Status status,
            String now) throws SQLException {
        return db.insertReturningId(
                "INSERT INTO issues (project_id, title, description, priority, status, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                projectId, title, description, priority.value(), status.value(), now, now);
    }

    /** Applies the columns given in {@code fields} (prepared placeholders, no user SQL). */
    public void update(long id, List<String> fieldNames, List<Object> values, String now) throws SQLException {
        StringBuilder sql = new StringBuilder("UPDATE issues SET updated_at = ?");
        List<Object> params = new ArrayList<>();
        params.add(now);
        for (int i = 0; i < fieldNames.size(); i++) {
            sql.append(", ").append(fieldNames.get(i)).append(" = ?");
            params.add(values.get(i));
        }
        sql.append(" WHERE id = ?");
        params.add(id);
        db.update(sql.toString(), params.toArray());
    }

    public void updateStatus(long id, Status status, String now) throws SQLException {
        db.update("UPDATE issues SET status = ?, updated_at = ? WHERE id = ?", status.value(), now, id);
    }

    public int deleteById(long id) throws SQLException {
        return db.update("DELETE FROM issues WHERE id = ?", id);
    }

    /** Number of issues of a project that are not done yet (used by the delete-project rule). */
    public int countNotDone(long projectId) throws SQLException {
        Integer n = db.queryFirst(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status <> 'done'",
                rs -> rs.getInt(1), projectId);
        return n == null ? 0 : n;
    }

    /** Issue counts grouped by status. */
    public List<StatusCount> countByStatus(long projectId) throws SQLException {
        List<StatusCount> out = db.queryAll(
                "SELECT status, COUNT(*) AS n FROM issues WHERE project_id = ? GROUP BY status",
                rs -> new StatusCount(Status.parse(rs.getString("status")), rs.getInt("n")), projectId);
        return out;
    }

    /** A status together with the number of issues in it. */
    public record StatusCount(Status status, int count) {
    }

    /** Makes {@code %}, {@code _} and {@code \} literal inside a LIKE pattern. */
    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
