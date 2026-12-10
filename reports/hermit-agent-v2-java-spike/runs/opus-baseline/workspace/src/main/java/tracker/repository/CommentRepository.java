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
    public List<Comment> findByIssue(Connection c, long issueId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, issue_id, body, created_at FROM comments WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            ResultSet rs = ps.executeQuery();
            List<Comment> out = new ArrayList<>();
            while (rs.next()) {
                out.add(new Comment(rs.getLong("id"), rs.getLong("issue_id"), rs.getString("body"), rs.getString("created_at")));
            }
            return out;
        }
    }

    public Comment insert(Connection c, long issueId, String body, String now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO comments(issue_id, body, created_at) VALUES (?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, issueId);
            ps.setString(2, body);
            ps.setString(3, now);
            ps.executeUpdate();
            ResultSet keys = ps.getGeneratedKeys();
            keys.next();
            return new Comment(keys.getLong(1), issueId, body, now);
        }
    }

}
