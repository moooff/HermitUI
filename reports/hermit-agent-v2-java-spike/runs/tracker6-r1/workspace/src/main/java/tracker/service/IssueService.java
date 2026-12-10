package tracker.service;

import tracker.model.ApiException;
import tracker.model.Issue;
import tracker.model.Priority;
import tracker.model.Status;
import tracker.repository.IssueRepository;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

public class IssueService {
    private final IssueRepository issues;
    private final ProjectService projectService;

    public IssueService(IssueRepository issues, ProjectService projectService) {
        this.issues = issues;
        this.projectService = projectService;
    }

    public Issue create(long projectId, String title, String description, String priority) {
        projectService.get(projectId);
        if (title == null || title.isBlank()) {
            throw ApiException.badRequest("Issue title is required");
        }
        Priority p = Priority.fromString(priority);
        if (p == null) {
            throw ApiException.badRequest("Priority must be one of: low, medium, high");
        }
        try {
            return issues.create(projectId, title.trim(), description == null ? "" : description, p.value());
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Issue> list(long projectId, String status, String priority, String q, int limit, int offset) {
        projectService.get(projectId);
        if (status != null && !status.isBlank() && Status.fromString(status) == null) {
            throw ApiException.badRequest("Status must be one of: open, in_progress, done");
        }
        if (priority != null && !priority.isBlank() && Priority.fromString(priority) == null) {
            throw ApiException.badRequest("Priority must be one of: low, medium, high");
        }
        if (limit < 1 || limit > 500) throw ApiException.badRequest("limit must be between 1 and 500");
        if (offset < 0) throw ApiException.badRequest("offset must be >= 0");
        try {
            return issues.listByProject(projectId, status, priority, q, limit, offset);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public Issue get(long id) {
        try {
            Issue issue = issues.byId(id);
            if (issue == null) throw ApiException.notFound("Issue not found: " + id);
            return issue;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public Issue update(long id, String title, String description, String priority) {
        get(id);
        if (title == null || title.isBlank()) {
            throw ApiException.badRequest("Issue title is required");
        }
        Priority p = Priority.fromString(priority);
        if (p == null) {
            throw ApiException.badRequest("Priority must be one of: low, medium, high");
        }
        try {
            issues.update(id, title.trim(), description == null ? "" : description, p.value());
            return get(id);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public Issue changeStatus(long id, String newStatus) {
        Status to = Status.fromString(newStatus);
        if (to == null) {
            throw ApiException.badRequest("Status must be one of: open, in_progress, done");
        }
        Issue issue = get(id);
        Status from = Status.fromString(issue.status());
        if (!from.canTransitionTo(to)) {
            throw ApiException.conflict(
                    "Cannot move issue from '" + from.value() + "' to '" + to.value() + "'");
        }
        try {
            issues.setStatus(id, to.value());
            return get(id);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public void delete(long id) {
        get(id);
        try {
            issues.delete(id);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public Map<String, Long> stats(long projectId) {
        projectService.get(projectId);
        try {
            return issues.countByStatus(projectId);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
