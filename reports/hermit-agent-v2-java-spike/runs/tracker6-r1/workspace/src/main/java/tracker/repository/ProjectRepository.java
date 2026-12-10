package tracker.repository;

import tracker.model.Project;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class ProjectRepository {
    private final Db db;

    public ProjectRepository(Db db) {
        this.db = db;
    }

    public Project create(String name) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "INSERT INTO projects (name) VALUES (?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return byId(keys.getLong(1));
            }
        }
    }

    public List<Project> list() throws SQLException {
        List<Project> out = new ArrayList<>();
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT id, name, created_at FROM projects ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) out.add(map(rs));
        }
        return out;
    }

    public Project byId(long id) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT id, name, created_at FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public Project byName(String name) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT id, name, created_at FROM projects WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public boolean rename(long id, String name) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "UPDATE projects SET name = ? WHERE id = ?")) {
            ps.setString(1, name);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean delete(long id) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement("DELETE FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public int countIssuesNotDone(long projectId) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status <> 'done'")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static Project map(ResultSet rs) throws SQLException {
        return new Project(rs.getLong("id"), rs.getString("name"), rs.getString("created_at"));
    }
}
