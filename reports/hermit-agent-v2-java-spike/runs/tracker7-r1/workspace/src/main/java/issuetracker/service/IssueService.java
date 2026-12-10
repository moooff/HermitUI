package issuetracker.service;

import issuetracker.model.Issue;
import issuetracker.repository.IssueRepository;
import issuetracker.repository.ProjectRepository;

import java.time.Instant;
import java.util.List;
import java.util.Set;

public class IssueService {
    public static final Set<String> PRIORITIES = Set.of("low", "medium", "high");
    public static final Set<String> STATUSES = Set.of("open", "in_progress", "done");
    public static final int PAGE_MAX = 100;

    private final IssueRepository issues;
    private final ProjectRepository projects;

    public IssueService(IssueRepository issues, ProjectRepository projects) {
        this.issues = issues;
        this.projects = projects;
    }

    public Issue create(long projectId, String title, String description, String priority) {
        requireProject(projectId);
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "title is required");
        }
        String trimmedTitle = title.trim();
        if (trimmedTitle.length() > 200) {
            throw new ServiceException(400, "title must be 200 characters or fewer");
        }
        String desc = description == null ? "" : description;
        if (desc.length() > 5000) {
            throw new ServiceException(400, "description must be 5000 characters or fewer");
        }
        String p = priority == null || priority.isBlank() ? "medium" : priority.trim().toLowerCase();
        if (!PRIORITIES.contains(p)) {
            throw new ServiceException(400, "priority must be one of: low, medium, high");
        }
        long id = issues.create(projectId, trimmedTitle, desc, p, "open", Instant.now().toString());
        return issues.findById(id).orElseThrow();
    }

    public Issue get(long id) {
        return issues.findById(id)
            .orElseThrow(() -> new ServiceException(404, "issue #" + id + " not found"));
    }

    public List<Issue> list(long projectId, String status, String priority, String q,
                            int limit, int offset) {
        requireProject(projectId);
        if (status != null && !status.isEmpty() && !STATUSES.contains(status)) {
            throw new ServiceException(400, "status must be one of: open, in_progress, done");
        }
        if (priority != null && !priority.isEmpty() && !PRIORITIES.contains(priority)) {
            throw new ServiceException(400, "priority must be one of: low, medium, high");
        }
        if (limit < 1 || limit > PAGE_MAX) {
            throw new ServiceException(400, "limit must be between 1 and " + PAGE_MAX);
        }
        if (offset < 0) {
            throw new ServiceException(400, "offset must be 0 or greater");
        }
        return issues.list(projectId, status, priority, q, limit, offset);
    }

    public Issue update(long id, String title, String description, String priority) {
        Issue current = get(id);
        if (title != null) {
            if (title.isBlank()) {
                throw new ServiceException(400, "title is required");
            }
            if (title.trim().length() > 200) {
                throw new ServiceException(400, "title must be 200 characters or fewer");
            }
        } else {
            title = current.title;
        }
        if (description == null) {
            description = current.description;
        }
        if (description.length() > 5000) {
            throw new ServiceException(400, "description must be 5000 characters or fewer");
        }
        String p = priority == null || priority.isBlank() ? current.priority : priority.trim().toLowerCase();
        if (!PRIORITIES.contains(p)) {
            throw new ServiceException(400, "priority must be one of: low, medium, high");
        }
        issues.update(id, title.trim(), description, p);
        return get(id);
    }

    public Issue setStatus(long id, String status) {
        Issue current = get(id);
        if (status == null || !STATUSES.contains(status)) {
            throw new ServiceException(400,
                "status must be one of: open, in_progress, done (got '" + status + "')");
        }
        if (status.equals(current.status)) {
            return current;
        }
        if (!allowed(current.status, status)) {
            throw new ServiceException(409,
                "issue #" + id + " can't move from " + current.status + " to " + status);
        }
        issues.setStatus(id, status);
        return get(id);
    }

    public void delete(long id) {
        get(id);
        issues.delete(id);
    }

    /** open -> in_progress, in_progress -> done, in_progress -> open. Nothing else. */
    static boolean allowed(String from, String to) {
        return (from.equals("open") && to.equals("in_progress"))
            || (from.equals("in_progress") && to.equals("done"))
            || (from.equals("in_progress") && to.equals("open"));
    }

    private void requireProject(long projectId) {
        if (projects.findById(projectId).isEmpty()) {
            throw new ServiceException(404, "project #" + projectId + " not found");
        }
    }
}
