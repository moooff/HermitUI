package tracker.service;

import tracker.model.Issue;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;

import java.util.List;
import java.util.Set;

/** Business rules for issues: required title, allowed status transitions. */
public class IssueService {
    public static final Set<String> PRIORITIES = Set.of("low", "medium", "high");
    public static final Set<String> STATUSES = Set.of("open", "in_progress", "done");

    private final IssueRepository issues;
    private final ProjectRepository projects;

    public IssueService(IssueRepository issues, ProjectRepository projects) {
        this.issues = issues;
        this.projects = projects;
    }

    public Issue create(long projectId, String title, String description,
                        String priority, long now) {
        requireProject(projectId);
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "title is required");
        }
        String p = (priority == null || priority.isBlank()) ? "medium" : priority.trim().toLowerCase();
        if (!PRIORITIES.contains(p)) {
            throw new ServiceException(400, "priority must be one of low, medium, high");
        }
        try {
            return issues.create(projectId, title.trim(),
                    description == null ? "" : description, p, "open", now);
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public Issue update(long issueId, String title, String description,
                        String priority) {
        Issue current = requireIssue(issueId);
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "title is required");
        }
        String p = (priority == null || priority.isBlank()) ? current.priority : priority.trim().toLowerCase();
        if (!PRIORITIES.contains(p)) {
            throw new ServiceException(400, "priority must be one of low, medium, high");
        }
        try {
            if (!issues.update(issueId, title.trim(),
                    description == null ? "" : description, p)) {
                throw new ServiceException(404, "issue not found");
            }
            return issues.byId(issueId);
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    /** Enforces open -> in_progress -> done, or in_progress -> open. */
    public Issue changeStatus(long issueId, String newStatus) {
        Issue current = requireIssue(issueId);
        String target = newStatus == null ? "" : newStatus.trim().toLowerCase();
        if (!STATUSES.contains(target)) {
            throw new ServiceException(400, "status must be one of open, in_progress, done");
        }
        if (!isAllowedTransition(current.status, target)) {
            throw new ServiceException(409,
                    "cannot move issue from " + current.status + " to " + target);
        }
        try {
            if (!issues.setStatus(issueId, target)) {
                throw new ServiceException(404, "issue not found");
            }
            return issues.byId(issueId);
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public void delete(long issueId) {
        try {
            if (!issues.delete(issueId)) {
                throw new ServiceException(404, "issue not found");
            }
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public Issue get(long issueId) {
        return requireIssue(issueId);
    }

    public List<Issue> list(long projectId, String status, String priority,
                            String q, int limit, int offset) {
        requireProject(projectId);
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) {
            throw new ServiceException(400, "status must be one of open, in_progress, done");
        }
        if (priority != null && !priority.isBlank() && !PRIORITIES.contains(priority)) {
            throw new ServiceException(400, "priority must be one of low, medium, high");
        }
        try {
            return issues.list(projectId, status, priority, q, limit, offset);
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public static boolean isAllowedTransition(String from, String to) {
        if (from.equals(to)) return false;
        return (from.equals("open") && to.equals("in_progress"))
                || (from.equals("in_progress") && to.equals("done"))
                || (from.equals("in_progress") && to.equals("open"));
    }

    private Issue requireIssue(long id) {
        try {
            Issue i = issues.byId(id);
            if (i == null) throw new ServiceException(404, "issue not found");
            return i;
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    private void requireProject(long id) {
        try {
            if (projects.byId(id) == null) {
                throw new ServiceException(404, "project not found");
            }
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }
}
