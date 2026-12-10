package issuetracker.repository;

import issuetracker.model.Comment;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class CommentRepository {
    private final Database db;

    public CommentRepository(Database db) { this.db = db; }

    public Comment insert(long issueId, String author, String body) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO comments(issue_id,author,body) VALUES(?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, issueId);
            ps.setString(2, author == null ? "" : author);
            ps.setString(3, body);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return findById(keys.getLong(1));
            }
        }
    }

    public List<Comment> findByIssue(long issueId) throws SQLException {
        List<Comment> out = new ArrayList<>();
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT * FROM comments WHERE issue_id = ? ORDER BY id")) {
            ps.setLong(1, issueId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Comment cm = new Comment();
                    cm.setId(rs.getLong("id"));
                    cm.setIssueId(rs.getLong("issue_id"));
                    cm.setAuthor(rs.getString("author"));
                    cm.setBody(rs.getString("body"));
                    String ca = rs.getString("created_at");
                    cm.setCreatedAt(ca == null ? null : Instant.parse(ca.replace(' ', 'T') + "Z"));
                    out.add(cm);
                }
            }
        }
        return out;
    }

    public Comment findById(long id) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM comments WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Comment cm = new Comment();
                cm.setId(rs.getLong("id"));
                cm.setIssueId(rs.getLong("issue_id"));
                cm.setAuthor(rs.getString("author"));
                cm.setBody(rs.getString("body"));
                String ca = rs.getString("created_at");
                cm.setCreatedAt(ca == null ? null : Instant.parse(ca.replace(' ', 'T') + "Z"));
                return cm;
            }
        }
    }

    public boolean delete(long id) throws SQLException {
        try (Connection c = db.open();
             PreparedStatement ps = c.prepareStatement("DELETE FROM comments WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        }
    }
}
