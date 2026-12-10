package issue.service;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import issue.model.ApiError;
import issue.model.Comment;
import issue.model.Issue;
import issue.model.IssueInput;
import issue.model.IssueQuery;
import issue.model.IssueUpdate;
import issue.model.Priority;
import issue.model.Status;
import issue.repository.CommentRepository;
import issue.repository.Database;
import issue.repository.IssueRepository;
import issue.repository.ProjectRepository;

/**
 * Business rules around issues.
 *
 * <ul>
 *   <li>a title is required - 400;</li>
 *   <li>priority must be one of low / medium / high - 400, new issues default to medium;</li>
 *   <li>status only moves open -&gt; in_progress -&gt; done, or back in_progress -&gt; open;
 *       every other change is 409;</li>
 *   <li>unknown ids are 404; the issue must belong to the project in the URL.</li>
 * </ul>
 */
public class IssueService {

    private static final int MAX_TITLE = 500;
    private static final int MAX_DESCRIPTION = 20000;

    private final IssueRepository issues;
    private final ProjectRepository projects;
    private final CommentRepository comments;

    public IssueService(Database db) {
        this.issues = new IssueRepository(db);
        this.projects = new ProjectRepository(db);
        this.comments = new CommentRepository(db);
    }

    public IssueService(IssueRepository issues, ProjectRepository projects, CommentRepository comments) {
        this.issues = issues;
        this.projects = projects;
        this.comments = comments;
    }

    /** {@code GET /api/projects/{id}/issues} with optional status, priority, q, limit and offset. */
    public Page<Issue> list(long projectId, IssueQuery query) {
        requireProjectExists(projectId);
        try {
            return new Page<>(issues.findFiltered(projectId, query),
                    issues.countFiltered(projectId, query), query.limit(), query.offset());
        } catch (SQLException e) {
            throw new IllegalStateException("could not list issues of project " + projectId, e);
        }
    }

    public Issue get(long id) {
        try {
            return issues.findById(id).orElseThrow(() ->
                    ApiError.notFound("issue_not_found", "issue #" + id + " does not exist"));
        } catch (SQLException e) {
            throw new IllegalStateException("could not read issue " + id, e);
        }
    }

    /** The issue, checking that it belongs to {@code projectId}. */
    public Issue getInProject(long projectId, long issueId) {
        Issue issue = get(issueId);
        if (issue.projectId() != projectId) {
            throw ApiError.notFound("issue_not_found",
                    "issue #" + issueId + " does not belong to project #" + projectId);
        }
        return issue;
    }

    /** {@code POST /api/projects/{id}/issues} */
    public Issue create(long projectId, IssueInput input) {
        requireProjectExists(projectId);
        if (input == null) {
            throw ApiError.badRequest("invalid_issue", "a JSON body with a title is required");
        }
        String title = requireTitle(input.title());
        String description = normalizeDescription(input.description());
        Priority priority = parsePriority(input.priority(), Priority.MEDIUM);
        Status status = parseStatus(input.status(), Status.OPEN);
        if (status != Status.OPEN) {
            throw ApiError.badRequest("invalid_initial_status",
                    "a new issue must start as open, got " + status.value()
                            + "; create it as open and then move it through the workflow");
        }
        try {
            long id = issues.insert(projectId, title, description, priority, status, Database.now());
            return issues.findById(id).orElseThrow(() -> new IllegalStateException("issue " + id + " vanished"));
        } catch (SQLException e) {
            throw new IllegalStateException("could not create issue in project " + projectId, e);
        }
    }

    /** {@code PUT /api/issues/{id}} - update title / description / priority / status. */
    public Issue update(long issueId, IssueUpdate input) {
        Issue current = get(issueId);
        if (input == null) {
            throw ApiError.badRequest("invalid_issue", "a JSON body with at least one field is required");
        }
        String title = current.title();
        String description = current.description();
        Priority priority = current.priority();
        if (input.title() != null) {
            title = requireTitle(input.title());
        }
        if (input.description() != null) {
            description = normalizeDescription(input.description());
        }
        if (input.priority() != null) {
            priority = parsePriority(input.priority(), null);
        }
        if (input.status() != null) {
            moveStatus(current, input.status(), "update");
        }
        try {
            List<String> fields = new ArrayList<>();
            List<Object> values = new ArrayList<>();
            if (input.title() != null) {
                fields.add("title");
                values.add(title);
            }
            if (input.description() != null) {
                fields.add("description");
                values.add(description);
            }
            if (input.priority() != null) {
                fields.add("priority");
                values.add(priority.value());
            }
            if (fields.isEmpty()) {
                return current; // nothing to change
            }
            issues.update(issueId, fields, values, Database.now());
            return issues.findById(issueId).orElse(current);
        } catch (SQLException e) {
            throw new IllegalStateException("could not update issue " + issueId, e);
        }
    }

    /** {@code PATCH /api/issues/{id}/status} - workflow move. */
    public Issue changeStatus(long issueId, String rawStatus) {
        Issue current = get(issueId);
        Status target = parseRequiredStatus(rawStatus);
        if (target == current.status()) {
            return current; // already in that status: nothing to move
        }
        moveStatus(current, rawStatus, "status change");
        try {
            issues.updateStatus(issueId, target, Database.now());
            return issues.findById(issueId).orElse(current);
        } catch (SQLException e) {
            throw new IllegalStateException("could not change status of issue " + issueId, e);
        }
    }

    /** {@code DELETE /api/issues/{id}} - removes the issue and its comments. */
    public void delete(long issueId) {
        Issue issue = get(issueId);
        try {
            comments.deleteByIssue(issueId);
            issues.deleteById(issueId);
        } catch (SQLException e) {
            throw new IllegalStateException("could not delete issue " + issueId, e);
        }
    }

    /** {@code GET /api/issues/{id}/comments} */
    public List<Comment> comments(long issueId) {
        get(issueId);
        try {
            return comments.findByIssue(issueId);
        } catch (SQLException e) {
            throw new IllegalStateException("could not read comments of issue " + issueId, e);
        }
    }

    /** {@code POST /api/issues/{id}/comments} */
    public Comment addComment(long issueId, String body, String author) {
        get(issueId);
        if (body == null || body.trim().isEmpty()) {
            throw ApiError.badRequest("invalid_comment", "comment body is required");
        }
        String text = body.trim();
        if (text.length() > 5000) {
            throw ApiError.badRequest("invalid_comment", "comment body must be at most 5000 characters");
        }
        String who = (author == null || author.trim().isEmpty()) ? "anonymous" : author.trim();
        try {
            long id = comments.insert(issueId, text, who, Database.now());
            Optional<Comment> created = comments.findById(id);
            return created.orElseThrow(() -> new IllegalStateException("comment " + id + " vanished"));
        } catch (SQLException e) {
            throw new IllegalStateException("could not add comment to issue " + issueId, e);
        }
    }

    /** The one place that decides whether a status change is allowed. */
    private void moveStatus(Issue current, String rawTarget, String what) {
        Status target = Status.parse(rawTarget);
        if (target == null) {
            throw ApiError.badRequest("invalid_status",
                    "unknown status \"" + rawTarget + "\"; allowed statuses are open, in_progress, done");
        }
        if (target == current.status()) {
            return; // no-op: staying in the same status is not a move
        }
        if (!current.canMoveTo(target)) {
            throw ApiError.conflict("invalid_status_transition",
                    "issue #" + current.id() + " cannot move from " + current.status().value()
                            + " to " + target.value() + " (" + what + "); allowed from "
                            + current.status().value() + " are " + current.allowedTransitions());
        }
    }

    private void requireProjectExists(long projectId) {
        try {
            projects.findById(projectId).orElseThrow(() ->
                    ApiError.notFound("project_not_found", "project #" + projectId + " does not exist"));
        } catch (SQLException e) {
            throw new IllegalStateException("could not read project " + projectId, e);
        }
    }

    private static String requireTitle(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw ApiError.badRequest("invalid_title", "issue title is required");
        }
        String title = raw.trim();
        if (title.length() > MAX_TITLE) {
            throw ApiError.badRequest("invalid_title", "issue title must be at most " + MAX_TITLE + " characters");
        }
        return title;
    }

    private static String normalizeDescription(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.length() > MAX_DESCRIPTION) {
            throw ApiError.badRequest("invalid_description",
                    "issue description must be at most " + MAX_DESCRIPTION + " characters");
        }
        return raw;
    }

    private static Priority parsePriority(String raw, Priority fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            if (fallback == null) {
                throw ApiError.badRequest("invalid_priority", "priority is required");
            }
            return fallback;
        }
        Priority p = Priority.parse(raw);
        if (p == null) {
            throw ApiError.badRequest("invalid_priority",
                    "unknown priority \"" + raw + "\"; allowed priorities are low, medium, high");
        }
        return p;
    }

    private static Status parseStatus(String raw, Status fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        Status s = Status.parse(raw);
        if (s == null) {
            throw ApiError.badRequest("invalid_status",
                    "unknown status \"" + raw + "\"; allowed statuses are open, in_progress, done");
        }
        return s;
    }

    private static Status parseRequiredStatus(String raw) {
        Status s = Status.parse(raw);
        if (s == null) {
            throw ApiError.badRequest("invalid_status",
                    "unknown status \"" + raw + "\"; allowed statuses are open, in_progress, done");
        }
        return s;
    }

    /**
     * A page of issues plus the total number of rows the filters match, so the UI can say
     * "issues 1-50 of 57".
     */
    public record Page<T>(List<T> items, int total, int limit, int offset) {
    }
}
