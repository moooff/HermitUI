package issuetracker.service;

import issuetracker.model.Comment;
import issuetracker.model.Issue;
import issuetracker.model.Project;
import issuetracker.repository.Conflict;
import issuetracker.repository.NotFound;
import issuetracker.repository.Repository;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Business rules on top of the repository.
 *
 * Validation errors (missing/invalid field)      -> {@link BadRequest}
 * Missing rows                                  -> {@link NotFound}
 * Uniqueness / illegal state transitions       -> {@link Conflict}
 *
 * The HTTP layer maps these to 400, 404 and 409.
 */
public class Service {
    private final Repository repo;

    public Service(Repository repo) {
        this.repo = repo;
    }

    // ------------------------------------------------------------------ errors

    /** A request that is malformed or missing required data. */
    public static class BadRequest extends RuntimeException {
        public BadRequest(String message) { super(message); }
    }

    // --------------------------------------------------------------- projects

    public Project createProject(String name) throws SQLException {
        if (name == null || name.isBlank()) throw new BadRequest("Project name is required");
        return repo.getProject(repo.createProject(name.trim()));
    }

    public List<Project> listProjects() throws SQLException {
        return repo.listProjects();
    }

    public Project getProject(long id) throws SQLException {
        return repo.getProject(id);
    }

    public Project renameProject(long id, String name) throws SQLException {
        if (name == null || name.isBlank()) throw new BadRequest("Project name is required");
        repo.renameProject(id, name.trim());
        return repo.getProject(id);
    }

    public void deleteProject(long id) throws SQLException {
        repo.getProject(id); // 404 if missing
        if (repo.countOpenIssues(id) > 0) {
            throw new Conflict("Project has issues that are not done; finish or delete them first");
        }
        repo.deleteProject(id);
    }

    // ------------------------------------------------------------------ issues

    public Issue createIssue(long projectId, String title, String description, String priority)
            throws SQLException {
        if (title == null || title.isBlank()) throw new BadRequest("Issue title is required");
        if (priority == null || !VALID_PRIORITIES.contains(priority)) {
            throw new BadRequest("Priority must be one of low, medium, high");
        }
        long id = repo.createIssue(projectId, title.trim(),
                description == null ? "" : description, priority);
        return repo.getIssue(id);
    }

    public Issue getIssue(long id) throws SQLException {
        return repo.getIssue(id);
    }

    public List<Issue> listIssues(long projectId, String status, String priority,
                                  String q, int limit, int offset) throws SQLException {
        if (status != null && !VALID_STATUSES.contains(status)) {
            throw new BadRequest("Status must be one of open, in_progress, done");
        }
        if (priority != null && !VALID_PRIORITIES.contains(priority)) {
            throw new BadRequest("Priority must be one of low, medium, high");
        }
        if (limit < 0) throw new BadRequest("limit must be >= 0");
        if (offset < 0) throw new BadRequest("offset must be >= 0");
        return repo.listIssues(projectId, status, priority, q, limit, offset);
    }

    public Issue updateIssue(long id, String title, String description, String priority)
            throws SQLException {
        if (title == null || title.isBlank()) throw new BadRequest("Issue title is required");
        if (priority == null || !VALID_PRIORITIES.contains(priority)) {
            throw new BadRequest("Priority must be one of low, medium, high");
        }
        repo.updateIssue(id, title.trim(), description == null ? "" : description, priority);
        return repo.getIssue(id);
    }

    /**
     * Move an issue to a new status. Allowed moves only:
     * open -> in_progress, in_progress -> done, in_progress -> open.
     * Any other transition is rejected with {@link Conflict} (409).
     */
    public Issue changeStatus(long id, String status) throws SQLException {
        if (status == null || !VALID_STATUSES.contains(status)) {
            throw new BadRequest("Status must be one of open, in_progress, done");
        }
        Issue issue = repo.getIssue(id);
        if (!canMove(issue.status, status)) {
            throw new Conflict("Cannot move an issue from '" + issue.status + "' to '" + status + "'");
        }
        repo.setIssueStatus(id, status);
        return repo.getIssue(id);
    }

    public void deleteIssue(long id) throws SQLException {
        repo.deleteIssue(id);
    }

    public Map<String, Long> stats(long projectId) throws SQLException {
        return repo.issueStats(projectId);
    }

    // --------------------------------------------------------------- comments

    public Comment addComment(long issueId, String author, String body) throws SQLException {
        if (body == null || body.isBlank()) throw new BadRequest("Comment body is required");
        long id = repo.addComment(issueId, author, body);
        return new Comment(id, issueId, author == null ? "anonymous" : author, body,
                System.currentTimeMillis());
    }

    public List<Comment> listComments(long issueId) throws SQLException {
        return repo.listComments(issueId);
    }

    // ------------------------------------------------------------------ rules

    public static boolean canMove(String from, String to) {
        if (from.equals(to)) return false;
        if (from.equals("open") && to.equals("in_progress")) return true;
        if (from.equals("in_progress") && (to.equals("done") || to.equals("open"))) return true;
        return false;
    }

    private static final Set<String> VALID_STATUSES =
            Set.of("open", "in_progress", "done");
    private static final Set<String> VALID_PRIORITIES =
            Set.of("low", "medium", "high");
}
