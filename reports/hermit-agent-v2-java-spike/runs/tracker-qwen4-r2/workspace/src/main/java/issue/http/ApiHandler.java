package issue.http;

import java.io.IOException;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;

import issue.model.Comment;
import issue.model.Issue;
import issue.model.IssueInput;
import issue.model.IssueQuery;
import issue.model.IssueUpdate;
import issue.model.Priority;
import issue.model.Status;
import issue.service.CommentService;
import issue.service.IssueService;
import issue.service.ProjectService;

/**
 * Endpoints under {@code /api/...}. The router calls one method per route; every method validates
 * through the services and answers through {@link Http#handle}.
 */
public class ApiHandler {

    private final IssueService issues;
    private final ProjectService projects;
    private final CommentService comments;

    public ApiHandler(IssueService issues, ProjectService projects, CommentService comments) {
        this.issues = issues;
        this.projects = projects;
        this.comments = comments;
    }

    // ------------------------------------------------------------------ projects

    /** GET /api/projects */
    public Object listProjects(HttpExchange ex) throws IOException {
        return projects.list().stream().map(ApiHandler::projectJson).toList();
    }

    /** POST /api/projects */
    public Object createProject(HttpExchange ex) throws IOException {
        Map<String, Object> body = Http.jsonBody(ex);
        if (body == null) {
            throw issue.model.ApiError.badRequest("invalid_project_name",
                    "a JSON body with \"name\" is required");
        }
        if (body.containsKey("name") && !(body.get("name") instanceof String)) {
            throw issue.model.ApiError.badRequest("invalid_project_name", "project name must be a string");
        }
        return projectJson(projects.create(new issue.model.ProjectInput(Http.stringField(body, "name"))));
    }

    /** GET /api/projects/{id} */
    public Object getProject(HttpExchange ex, long id) throws IOException {
        return projectJson(projects.get(id));
    }

    /** PUT /api/projects/{id} - rename */
    public Object renameProject(HttpExchange ex, long id) throws IOException {
        Map<String, Object> body = Http.jsonBody(ex);
        if (body == null) {
            throw issue.model.ApiError.badRequest("invalid_project_name",
                    "a JSON body with \"name\" is required");
        }
        if (body.containsKey("name") && !(body.get("name") instanceof String)) {
            throw issue.model.ApiError.badRequest("invalid_project_name", "project name must be a string");
        }
        return projectJson(projects.rename(id, new issue.model.ProjectInput(Http.stringField(body, "name"))));
    }

    /** DELETE /api/projects/{id} - answers 204 No Content. */
    public Object deleteProject(HttpExchange ex, long id) throws IOException {
        projects.delete(id);
        return null;
    }

    /** GET /api/projects/{id}/stats */
    public Object projectStats(HttpExchange ex, long id) throws IOException {
        return projects.stats(id).toMap();
    }

    // ------------------------------------------------------------------ issues

    /** GET /api/projects/{id}/issues?status=&priority=&q=&limit=&offset= */
    public Object listIssues(HttpExchange ex, long projectId) throws IOException {
        Map<String, String> query = Http.query(ex);
        String statusRaw = query.get("status");
        Status status = null;
        if (statusRaw != null && !statusRaw.isBlank()) {
            status = Status.parse(statusRaw);
            if (status == null) {
                throw issue.model.ApiError.badRequest("invalid_status",
                        "unknown status filter \"" + statusRaw + "\"; allowed: open, in_progress, done");
            }
        }
        String priorityRaw = query.get("priority");
        Priority priority = null;
        if (priorityRaw != null && !priorityRaw.isBlank()) {
            priority = Priority.parse(priorityRaw);
            if (priority == null) {
                throw issue.model.ApiError.badRequest("invalid_priority",
                        "unknown priority filter \"" + priorityRaw + "\"; allowed: low, medium, high");
            }
        }
        IssueQuery q = new IssueQuery(status, priority, query.get("q"),
                Http.intParam(query, "limit", IssueQuery.DEFAULT_LIMIT, 1, IssueQuery.MAX_LIMIT),
                Http.intParam(query, "offset", 0, 0, 1_000_000));
        IssueService.Page<Issue> page = issues.list(projectId, q);
        return Resp.page(page.items().stream().map(ApiHandler::issueJson).toList(),
                page.total(), page.limit(), page.offset());
    }

    /** POST /api/projects/{id}/issues */
    public Object createIssue(HttpExchange ex, long projectId) throws IOException {
        Map<String, Object> body = Http.jsonBody(ex);
        if (body == null) {
            throw issue.model.ApiError.badRequest("invalid_issue",
                    "a JSON body with \"title\" is required");
        }
        IssueInput input = new IssueInput(Http.stringField(body, "title"),
                Http.stringField(body, "description"),
                Http.stringField(body, "priority"),
                Http.stringField(body, "status"));
        return issueJson(issues.create(projectId, input));
    }

    /** GET /api/issues/{id} */
    public Object getIssue(HttpExchange ex, long id) throws IOException {
        return issueJson(issues.get(id));
    }

    /** PUT /api/issues/{id} */
    public Object updateIssue(HttpExchange ex, long id) throws IOException {
        Map<String, Object> body = Http.jsonBody(ex);
        if (body == null) {
            throw issue.model.ApiError.badRequest("invalid_issue",
                    "a JSON body with at least one field is required");
        }
        IssueUpdate update = new IssueUpdate(Http.stringField(body, "title"),
                Http.stringField(body, "description"),
                Http.stringField(body, "priority"),
                Http.stringField(body, "status"));
        return issueJson(issues.update(id, update));
    }

    /** PATCH /api/issues/{id}/status */
    public Object changeIssueStatus(HttpExchange ex, long id) throws IOException {
        Map<String, Object> body = Http.jsonBody(ex);
        if (body == null || body.get("status") == null) {
            throw issue.model.ApiError.badRequest("invalid_status",
                    "a JSON body with \"status\" is required");
        }
        Object raw = body.get("status");
        if (!(raw instanceof String)) {
            throw issue.model.ApiError.badRequest("invalid_status", "status must be a string");
        }
        return issueJson(issues.changeStatus(id, (String) raw));
    }

    /** DELETE /api/issues/{id} - answers 204 No Content. */
    public Object deleteIssue(HttpExchange ex, long id) throws IOException {
        issues.delete(id);
        return null;
    }

    // ------------------------------------------------------------------ comments

    /** GET /api/issues/{id}/comments */
    public Object listComments(HttpExchange ex, long id) throws IOException {
        return issues.comments(id).stream().map(ApiHandler::commentJson).toList();
    }

    /** POST /api/issues/{id}/comments */
    public Object addComment(HttpExchange ex, long id) throws IOException {
        Map<String, Object> body = Http.jsonBody(ex);
        if (body == null) {
            throw issue.model.ApiError.badRequest("invalid_comment",
                    "a JSON body with \"body\" is required");
        }
        Comment created = issues.addComment(id, Http.stringField(body, "body"),
                Http.stringField(body, "author"));
        return commentJson(created);
    }

    /** DELETE /api/comments/{id} - answers 204 No Content. */
    public Object deleteComment(HttpExchange ex, long id) throws IOException {
        Comment comment = comments.get(id);
        comments.delete(comment.id());
        return null;
    }

    // ------------------------------------------------------------------ JSON shapes

    private static Map<String, Object> projectJson(issue.model.Project p) {
        Map<String, Object> m = Resp.object();
        m.put("id", p.id());
        m.put("name", p.name());
        m.put("created_at", p.createdAt());
        m.put("issue_count", p.issueCount());
        return m;
    }

    private static Map<String, Object> issueJson(Issue i) {
        Map<String, Object> m = Resp.object();
        m.put("id", i.id());
        m.put("project_id", i.projectId());
        m.put("title", i.title());
        m.put("description", i.description());
        m.put("priority", i.priority().value());
        m.put("status", i.status().value());
        m.put("created_at", i.createdAt());
        m.put("updated_at", i.updatedAt());
        return m;
    }

    private static Map<String, Object> commentJson(Comment c) {
        Map<String, Object> m = Resp.object();
        m.put("id", c.id());
        m.put("issue_id", c.issueId());
        m.put("body", c.body());
        m.put("author", c.author());
        m.put("created_at", c.createdAt());
        return m;
    }
}
