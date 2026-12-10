package it.service;

import it.model.Models.Comment;
import it.model.Models.Issue;
import it.model.Models.Project;
import it.repository.Repository;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Business rules. Throws {@link ServiceException} with the HTTP status to return. */
public class Service {

    public static final class ServiceException extends RuntimeException {
        public final int status;
        public ServiceException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public static final Set<String> PRIORITIES = Set.of("low", "medium", "high");
    public static final Set<String> STATUSES = Set.of("open", "in_progress", "done");

    private final Repository repo;
    private final Clock clock;

    public interface Clock { Instant now(); }

    public Service(Repository repo) {
        this(repo, Instant::now);
    }

    public Service(Repository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    // ---------- projects ----------

    public Project createProject(String name) throws SQLException {
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "Project name is required");
        }
        String trimmed = name.trim();
        repo.findProjectByName(trimmed).ifPresent(p -> {
            throw new ServiceException(409, "Project name '" + trimmed + "' already exists");
        });
        return repo.createProject(trimmed, clock.now());
    }

    public List<Project> listProjects() throws SQLException {
        return repo.listProjects();
    }

    public Project getProject(long id) throws SQLException {
        return projectOr404(id);
    }

    public Project renameProject(long id, String name) throws SQLException {
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "Project name is required");
        }
        String trimmed = name.trim();
        Project p = projectOr404(id);
        if (!p.name.equals(trimmed)) {
            repo.findProjectByName(trimmed).ifPresent(o -> {
                throw new ServiceException(409, "Project name '" + trimmed + "' already exists");
            });
        }
        repo.renameProject(id, trimmed);
        p.name = trimmed;
        return p;
    }

    public void deleteProject(long id) throws SQLException {
        projectOr404(id);
        for (String status : List.of("open", "in_progress")) {
            if (repo.countIssuesByStatus(id, status) > 0) {
                throw new ServiceException(409, "Project still has issues that are not done");
            }
        }
        repo.deleteProject(id);
    }

    public Map<String, Integer> projectStats(long id) throws SQLException {
        projectOr404(id);
        return Map.of(
                "open", repo.countIssuesByStatus(id, "open"),
                "in_progress", repo.countIssuesByStatus(id, "in_progress"),
                "done", repo.countIssuesByStatus(id, "done"));
    }

    // ---------- issues ----------

    public Issue createIssue(long projectId, String title, String description, String priority) throws SQLException {
        projectOr404(projectId);
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "Issue title is required");
        }
        if (priority == null || !PRIORITIES.contains(priority)) {
            throw new ServiceException(400, "Priority must be low, medium or high");
        }
        return repo.createIssue(projectId, title.trim(),
                description == null ? "" : description, priority, clock.now());
    }

    public Issue updateIssue(long id, String title, String description, String priority) throws SQLException {
        Issue issue = issueOr404(id);
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "Issue title is required");
        }
        if (priority == null || !PRIORITIES.contains(priority)) {
            throw new ServiceException(400, "Priority must be low, medium or high");
        }
        repo.updateIssue(id, title.trim(),
                description == null ? "" : description, priority, clock.now());
        issue.title = title.trim();
        issue.description = description == null ? "" : description;
        issue.priority = priority;
        issue.updatedAt = clock.now();
        return issue;
    }

    public Issue changeStatus(long id, String status) throws SQLException {
        if (status == null || !STATUSES.contains(status)) {
            throw new ServiceException(400, "Status must be open, in_progress or done");
        }
        Issue issue = issueOr404(id);
        if (!isAllowedTransition(issue.status, status)) {
            throw new ServiceException(409,
                    "Cannot move issue from '" + issue.status + "' to '" + status + "'");
        }
        repo.setIssueStatus(id, status, clock.now());
        issue.status = status;
        issue.updatedAt = clock.now();
        return issue;
    }

    public void deleteIssue(long id) throws SQLException {
        if (!repo.deleteIssue(id)) {
            throw new ServiceException(404, "Issue not found");
        }
    }

    public Issue getIssue(long id) throws SQLException {
        return issueOr404(id);
    }

    public Page<Issue> listIssues(long projectId, String status, String priority,
                                  String q, int limit, int offset) throws SQLException {
        projectOr404(projectId);
        if (status != null && !STATUSES.contains(status)) {
            throw new ServiceException(400, "Status must be open, in_progress or done");
        }
        if (priority != null && !PRIORITIES.contains(priority)) {
            throw new ServiceException(400, "Priority must be low, medium or high");
        }
        if (limit <= 0) limit = 50;
        if (limit > 200) limit = 200;
        if (offset < 0) offset = 0;
        String qn = (q == null || q.isBlank()) ? null : q;
        List<Issue> issues = repo.listIssues(projectId, status, priority, qn, limit, offset);
        int total = repo.countIssues(projectId, status, priority, qn);
        return new Page<>(issues, total);
    }

    public static final class Page<T> {
        public final List<T> items;
        public final int total;
        public Page(List<T> items, int total) { this.items = items; this.total = total; }
    }

    // ---------- comments ----------

    public Comment addComment(long issueId, String body) throws SQLException {
        issueOr404(issueId);
        if (body == null || body.isBlank()) {
            throw new ServiceException(400, "Comment body is required");
        }
        return repo.addComment(issueId, body, clock.now());
    }

    public List<Comment> listComments(long issueId) throws SQLException {
        issueOr404(issueId);
        return repo.listComments(issueId);
    }

    // ---------- helpers ----------

    /** open -> in_progress -> done, or in_progress -> open. Anything else is rejected. */
    public static boolean isAllowedTransition(String from, String to) {
        if (from.equals(to)) return true; // no-op is fine
        return (from.equals("open") && to.equals("in_progress"))
                || (from.equals("in_progress") && to.equals("done"))
                || (from.equals("in_progress") && to.equals("open"));
    }

    private Project projectOr404(long id) throws SQLException {
        Optional<Project> p = repo.findProject(id);
        return p.orElseThrow(() -> new ServiceException(404, "Project not found"));
    }

    private Issue issueOr404(long id) throws SQLException {
        Optional<Issue> i = repo.findIssue(id);
        return i.orElseThrow(() -> new ServiceException(404, "Issue not found"));
    }
}
