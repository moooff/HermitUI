package issuetracker.service;

import issuetracker.model.Comment;
import issuetracker.repository.CommentRepository;
import issuetracker.repository.IssueRepository;

import java.time.Instant;
import java.util.List;

public class CommentService {
    private final CommentRepository comments;
    private final IssueRepository issues;

    public CommentService(CommentRepository comments, IssueRepository issues) {
        this.comments = comments;
        this.issues = issues;
    }

    public Comment create(long issueId, String body) {
        if (issues.findById(issueId).isEmpty()) {
            throw new ServiceException(404, "issue #" + issueId + " not found");
        }
        if (body == null || body.isBlank()) {
            throw new ServiceException(400, "comment body is required");
        }
        String trimmed = body.trim();
        if (trimmed.length() > 5000) {
            throw new ServiceException(400, "comment must be 5000 characters or fewer");
        }
        long id = comments.create(issueId, trimmed, Instant.now().toString());
        return comments.listByIssue(issueId).stream()
            .filter(c -> c.id == id)
            .findFirst()
            .orElseThrow();
    }

    public List<Comment> list(long issueId) {
        if (issues.findById(issueId).isEmpty()) {
            throw new ServiceException(404, "issue #" + issueId + " not found");
        }
        return comments.listByIssue(issueId);
    }
}
