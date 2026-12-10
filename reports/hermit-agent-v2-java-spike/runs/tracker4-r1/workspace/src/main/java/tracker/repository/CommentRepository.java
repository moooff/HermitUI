package tracker.repository;

import tracker.model.Comment;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class CommentRepository {
    private final Connection conn;

    public CommentRepository(Db db) { this.conn = db.conn(); }

    public Comment create(long issueId, String body, long now) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO comments (issue_id, body, created_at) VALUES (?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, issueId);
            ps.setString(2, body);
            ps.setLong(3, now);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return new Comment(keys.getLong(1), issueId, body, now);
            }
        }
    }

    public List<Comment> byIssue(long issueId) throws SQLException {
        List<Comment> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, issue_id, body, created_at FROM comments"
                + " WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Comment(rs.getLong("id"), rs.getLong("issue_id"),
                            rs.getString("body"), rs.getLong("created_at")));
                }
            }
        }
        return out;
    }
}
