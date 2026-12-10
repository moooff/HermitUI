package issuetracker.repository;

import issuetracker.model.Project;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ProjectRepository {
    private final Database db;

    public ProjectRepository(Database db) {
        this.db = db;
    }

    public long create(String name) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO projects (name) VALUES (?)",
                 Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public Optional<Project> findById(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("SELECT id, name FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return Optional.of(new Project(rs.getLong(1), rs.getString(2)));
                return Optional.empty();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public List<Project> list() {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("SELECT id, name FROM projects ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            List<Project> out = new ArrayList<>();
            while (rs.next()) out.add(new Project(rs.getLong(1), rs.getString(2)));
            return out;
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void rename(long id, String name) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("UPDATE projects SET name = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setLong(2, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void delete(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement("DELETE FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    /** Count issues in the project that are not done. */
    public long countOpenIssues(long id) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status <> 'done'")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
