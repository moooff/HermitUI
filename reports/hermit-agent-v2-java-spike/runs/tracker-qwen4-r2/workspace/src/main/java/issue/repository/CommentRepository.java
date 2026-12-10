package issue.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import issue.model.Comment;

/** Comments table access. */
public class CommentRepository {

    private final Database db;

    public CommentRepository(Database db) {
        this.db = db;
    }

    private Comment map(ResultSet rs) throws SQLException {
        return new Comment(rs.getLong("id"), rs.getLong("issue_id"), rs.getString("body"),
                rs.getString("author"), rs.getString("created_at"));
    }

    /** Comments of an issue, oldest first. */
    public List<Comment> findByIssue(long issueId) throws SQLException {
        return db.queryAll("SELECT id, issue_id, body, author, created_at FROM comments"
                + " WHERE issue_id = ? ORDER BY id", this::map, issueId);
    }

    public Optional<Comment> findById(long id) throws SQLException {
        return Optional.ofNullable(db.queryFirst(
                "SELECT id, issue_id, body, author, created_at FROM comments WHERE id = ?", this::map, id));
    }

    public long insert(long issueId, String body, String author, String createdAt) throws SQLException {
        return db.insertReturningId(
                "INSERT INTO comments (issue_id, body, author, created_at) VALUES (?, ?, ?, ?)",
                issueId, body, author, createdAt);
    }

    public int deleteByIssue(long issueId) throws SQLException {
        return db.update("DELETE FROM comments WHERE issue_id = ?", issueId);
    }

    public int deleteById(long id) throws SQLException {
        return db.update("DELETE FROM comments WHERE id = ?", id);
    }
}
