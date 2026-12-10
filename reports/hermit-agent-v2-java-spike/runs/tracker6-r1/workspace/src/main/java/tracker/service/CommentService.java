package tracker.service;

import tracker.model.ApiException;
import tracker.model.Comment;
import tracker.repository.CommentRepository;

import java.sql.SQLException;
import java.util.List;

public class CommentService {
    private final CommentRepository comments;
    private final IssueService issueService;

    public CommentService(CommentRepository comments, IssueService issueService) {
        this.comments = comments;
        this.issueService = issueService;
    }

    public Comment add(long issueId, String body) {
        issueService.get(issueId);
        if (body == null || body.isBlank()) {
            throw ApiException.badRequest("Comment body is required");
        }
        try {
            return comments.create(issueId, body);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Comment> list(long issueId) {
        issueService.get(issueId);
        try {
            return comments.listByIssue(issueId);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
