package tracker.http;

import com.sun.net.httpserver.HttpExchange;
import tracker.model.Comment;
import tracker.repository.CommentRepository;

import java.util.List;
import java.util.Map;

/**
 * /api/issues/{id}/comments   GET (list), POST (add)
 */
public class CommentHandler implements com.sun.net.httpserver.HttpHandler {
    private final CommentRepository comments;
    private final tracker.repository.IssueRepository issues;

    public CommentHandler(CommentRepository comments, tracker.repository.IssueRepository issues) {
        this.comments = comments;
        this.issues = issues;
    }

    @Override
    public void handle(HttpExchange ex) {
        Http.guard(ex, () -> {
            Http.Ctx ctx = Http.parse(ex);
            String path = ctx.path;
            String method = ctx.method;

            if (!path.matches("/api/issues/\\d+/comments")) {
                Http.sendError(ex, 404, "not found");
                return;
            }
            long issueId = Long.parseLong(path.split("/")[3]);
            try {
                if (issues.byId(issueId) == null) {
                    Http.sendError(ex, 404, "issue not found");
                    return;
                }
            } catch (java.sql.SQLException e) {
                Http.sendError(ex, 500, "database error: " + e.getMessage());
                return;
            }

            if (method.equals("GET")) {
                List<Comment> items = comments.byIssue(issueId);
                Http.sendJson(ex, 200, Http.listJson(items, c -> Http.commentJson(c)));
                return;
            }
            if (method.equals("POST")) {
                Map<String, Object> body = ctx.jsonBody();
                String text = Http.asString(body.get("body"), "");
                if (text.isBlank()) {
                    Http.sendError(ex, 400, "body is required");
                    return;
                }
                Comment c = comments.create(issueId, text, System.currentTimeMillis());
                Http.sendJson(ex, 201, Http.commentJson(c));
                return;
            }
            Http.sendError(ex, 405, "method not allowed");
        });
    }
}
