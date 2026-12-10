package issuetracker.repository;

import issuetracker.model.Comment;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class CommentRepository {
    private final Database db;

    public CommentRepository(Database db) {
        this.db = db;
    }

    public long create(long issueId, String body, String createdAt) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO comments (issue_id, body, created_at) VALUES (?, ?, ?)",
                 Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, issueId);
            ps.setString(2, body);
            ps.setString(3, createdAt);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public List<Comment> listByIssue(long issueId) {
        try (Connection c = db.connect();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT id, issue_id, body, created_at FROM comments WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                List<Comment> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new Comment(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)));
                }
                return out;
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
