package issue.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import issue.model.Project;

/**
 * Projects table access. Every statement is a prepared statement; user input never reaches SQL text.
 */
public class ProjectRepository {

    private static final String COLUMNS = "p.id, p.name, p.created_at";
    private static final String COUNT = ", (SELECT COUNT(*) FROM issues i WHERE i.project_id = p.id) AS issue_count";

    private final Database db;

    public ProjectRepository(Database db) {
        this.db = db;
    }

    private Project map(ResultSet rs) throws SQLException {
        return new Project(rs.getLong("id"), rs.getString("name"), rs.getString("created_at"),
                rs.getInt("issue_count"));
    }

    /** All projects, newest id last, with the number of issues each one holds. */
    public List<Project> findAll() throws SQLException {
        return db.queryAll("SELECT " + COLUMNS + COUNT + " FROM projects p ORDER BY p.id",
                this::map);
    }

    public Optional<Project> findById(long id) throws SQLException {
        return Optional.ofNullable(
                db.queryFirst("SELECT " + COLUMNS + COUNT + " FROM projects p WHERE p.id = ?", this::map, id));
    }

    /** Case-insensitive lookup, used to detect duplicate names. */
    public Optional<Project> findByName(String name) throws SQLException {
        return Optional.ofNullable(
                db.queryFirst("SELECT " + COLUMNS + COUNT + " FROM projects p WHERE p.name = ? COLLATE NOCASE",
                        this::map, name));
    }

    public Project insert(String name, String createdAt) throws SQLException {
        long id = db.insertReturningId(
                "INSERT INTO projects (name, created_at) VALUES (?, ?)", name, createdAt);
        return findById(id).orElseThrow(() -> new SQLException("project " + id + " vanished after insert"));
    }

    public void rename(long id, String name) throws SQLException {
        db.update("UPDATE projects SET name = ? WHERE id = ?", name, id);
    }

    public int deleteById(long id) throws SQLException {
        return db.update("DELETE FROM projects WHERE id = ?", id);
    }
}
