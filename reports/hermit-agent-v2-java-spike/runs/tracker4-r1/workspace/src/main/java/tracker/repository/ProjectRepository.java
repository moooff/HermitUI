package tracker.repository;

import tracker.model.Project;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

public class ProjectRepository {
    private final Connection conn;

    public ProjectRepository(Db db) { this.conn = db.conn(); }

    public Project create(String name, long now) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO projects (name, created_at) VALUES (?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setLong(2, now);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return new Project(keys.getLong(1), name, now);
            }
        }
    }

    public List<Project> all() throws SQLException {
        List<Project> out = new java.util.ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, name, created_at FROM projects ORDER BY id")) {
            readAll(ps, out);
        }
        return out;
    }

    public Project byId(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, name, created_at FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            List<Project> out = new java.util.ArrayList<>();
            readAll(ps, out);
            return out.isEmpty() ? null : out.get(0);
        }
    }

    public Project byName(String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, name, created_at FROM projects WHERE name = ?")) {
            ps.setString(1, name);
            List<Project> out = new java.util.ArrayList<>();
            readAll(ps, out);
            return out.isEmpty() ? null : out.get(0);
        }
    }

    public boolean rename(long id, String newName) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE projects SET name = ? WHERE id = ?")) {
            ps.setString(1, newName);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
        }
    }

    public boolean delete(long id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM projects WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    public int countIssuesNotDone(long projectId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM issues WHERE project_id = ? AND status != 'done'")) {
            ps.setLong(1, projectId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static void readAll(PreparedStatement ps, List<Project> out) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Project(rs.getLong("id"), rs.getString("name"), rs.getLong("created_at")));
            }
        }
    }
}
