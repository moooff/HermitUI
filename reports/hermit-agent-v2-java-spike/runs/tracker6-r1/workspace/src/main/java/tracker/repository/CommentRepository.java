package tracker.repository;

import tracker.model.Comment;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class CommentRepository {
    private final Db db;

    public CommentRepository(Db db) {
        this.db = db;
    }

    public Comment create(long issueId, String body) throws SQLException {
        try (PreparedStatement ps = db.conn().prepareStatement(
                "INSERT INTO comments (issue_id, body) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, issueId);
            ps.setString(2, body);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                long id = keys.getLong(1);
                List<Comment> all = listByIssue(issueId);
                for (Comment c : all) {
                    if (c.id() == id) return c;
                }
                throw new IllegalStateException("comment id not found");
            }
        }
    }

    public List<Comment> listByIssue(long issueId) throws SQLException {
        List<Comment> out = new ArrayList<>();
        try (PreparedStatement ps = db.conn().prepareStatement(
                "SELECT id, issue_id, body, created_at FROM comments WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(map(rs));
            }
        }
        return out;
    }

    private static Comment map(ResultSet rs) throws SQLException {
        return new Comment(rs.getLong("id"), rs.getLong("issue_id"), rs.getString("body"), rs.getString("created_at"));
    }
}
