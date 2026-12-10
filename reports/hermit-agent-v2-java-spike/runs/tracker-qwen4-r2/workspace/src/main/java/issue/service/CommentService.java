package issue.service;

import java.sql.SQLException;

import issue.model.ApiError;
import issue.model.Comment;
import issue.repository.CommentRepository;
import issue.repository.Database;

/** Rules around single comments: look one up and delete it. */
public class CommentService {

    private final CommentRepository comments;

    public CommentService(Database db) {
        this.comments = new CommentRepository(db);
    }

    public CommentService(CommentRepository comments) {
        this.comments = comments;
    }

    public Comment get(long id) {
        try {
            return comments.findById(id).orElseThrow(() ->
                    ApiError.notFound("comment_not_found", "comment #" + id + " does not exist"));
        } catch (SQLException e) {
            throw new IllegalStateException("could not read comment " + id, e);
        }
    }

    public void delete(long id) {
        get(id);
        try {
            comments.deleteById(id);
        } catch (SQLException e) {
            throw new IllegalStateException("could not delete comment " + id, e);
        }
    }
}
