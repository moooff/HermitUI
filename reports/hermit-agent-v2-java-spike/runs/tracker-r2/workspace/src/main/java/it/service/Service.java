package it.service;

import it.model.Comment;
import it.model.Issue;
import it.model.Project;
import it.repository.Db;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Business rules on top of the repository. Throws ServiceException with an HTTP status. */
public class Service {

    private final Db db;

    public Service(Db db) {
        this.db = db;
    }

    // ---------- projects ----------

    public Project createProject(String name) throws SQLException {
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "project name is required");
        }
        String trimmed = name.trim();
        if (db.projectByName(trimmed).isPresent()) {
            throw new ServiceException(409, "project name already exists: " + trimmed);
        }
        return db.createProject(trimmed);
    }

    public List<Project> listProjects() throws SQLException {
        return db.listProjects();
    }

    public Optional<Project> getProject(long id) throws SQLException {
        return db.projectById(id);
    }

    public Optional<Issue> getIssue(long id) throws SQLException {
        return db.issueById(id);
    }

    public Project renameProject(long id, String newName) throws SQLException {
        if (newName == null || newName.isBlank()) {
            throw new ServiceException(400, "project name is required");
        }
        String trimmed = newName.trim();
        Optional<Project> existing = db.projectById(id);
        if (existing.isEmpty()) {
            throw new ServiceException(404, "project not found: " + id);
        }
        Optional<Project> sameName = db.projectByName(trimmed);
        if (sameName.isPresent() && sameName.get().id() != id) {
            throw new ServiceException(409, "project name already exists: " + trimmed);
        }
        if (!db.renameProject(id, trimmed)) {
            throw new ServiceException(404, "project not found: " + id);
        }
        return db.projectById(id).orElseThrow();
    }

    public void deleteProject(long id) throws SQLException {
        Optional<Project> existing = db.projectById(id);
        if (existing.isEmpty()) {
            throw new ServiceException(404, "project not found: " + id);
        }
        long undone = db.countUndoneIssues(id);
        if (undone > 0) {
            throw new ServiceException(409,
                    "project has " + undone + " issue(s) that are not done; finish or delete them first");
        }
        db.deleteProject(id);
    }

    public Map<String, Long> projectStats(long id) throws SQLException {
        if (db.projectById(id).isEmpty()) {
            throw new ServiceException(404, "project not found: " + id);
        }
        return db.issueStatusCounts(id);
    }

    // ---------- issues ----------

    public Issue createIssue(long projectId, String title, String description, String priority)
            throws SQLException {
        if (db.projectById(projectId).isEmpty()) {
            throw new ServiceException(404, "project not found: " + projectId);
        }
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "issue title is required");
        }
        if (priority == null || !Issue.isPriority(priority)) {
            throw new ServiceException(400, "priority must be one of: low, medium, high");
        }
        return db.createIssue(projectId, title.trim(), description == null ? "" : description,
                priority, Issue.STATUS_OPEN);
    }

    public List<Issue> listIssues(long projectId, String status, String priority, String q,
                                  int limit, int offset) throws SQLException {
        if (db.projectById(projectId).isEmpty()) {
            throw new ServiceException(404, "project not found: " + projectId);
        }
        if (status != null && !status.isEmpty() && !Issue.isStatus(status)) {
            throw new ServiceException(400, "status must be one of: open, in_progress, done");
        }
        if (priority != null && !priority.isEmpty() && !Issue.isPriority(priority)) {
            throw new ServiceException(400, "priority must be one of: low, medium, high");
        }
        if (limit < 1) throw new ServiceException(400, "limit must be >= 1");
        if (offset < 0) throw new ServiceException(400, "offset must be >= 0");
        return db.listIssues(projectId, status, priority, q, limit, offset);
    }

    public Issue updateIssue(long id, String title, String description, String priority)
            throws SQLException {
        Optional<Issue> existing = db.issueById(id);
        if (existing.isEmpty()) {
            throw new ServiceException(404, "issue not found: " + id);
        }
        if (title == null || title.isBlank()) {
            throw new ServiceException(400, "issue title is required");
        }
        if (priority == null || !Issue.isPriority(priority)) {
            throw new ServiceException(400, "priority must be one of: low, medium, high");
        }
        if (!db.updateIssue(id, title.trim(), description == null ? "" : description, priority)) {
            throw new ServiceException(404, "issue not found: " + id);
        }
        return db.issueById(id).orElseThrow();
    }

    public Issue changeStatus(long id, String newStatus) throws SQLException {
        Optional<Issue> existing = db.issueById(id);
        if (existing.isEmpty()) {
            throw new ServiceException(404, "issue not found: " + id);
        }
        if (!Issue.isStatus(newStatus)) {
            throw new ServiceException(400, "status must be one of: open, in_progress, done");
        }
        String current = existing.get().status();
        if (!isAllowedMove(current, newStatus)) {
            throw new ServiceException(409,
                    "illegal status change: " + current + " -> " + newStatus);
        }
        if (!db.setStatus(id, newStatus)) {
            throw new ServiceException(404, "issue not found: " + id);
        }
        return db.issueById(id).orElseThrow();
    }

    /** open -> in_progress -> done, plus in_progress -> open. Anything else is rejected. */
    public static boolean isAllowedMove(String from, String to) {
        if (from.equals(to)) return false;
        return (Issue.STATUS_OPEN.equals(from) && Issue.STATUS_IN_PROGRESS.equals(to))
                || (Issue.STATUS_IN_PROGRESS.equals(from) && Issue.STATUS_DONE.equals(to))
                || (Issue.STATUS_IN_PROGRESS.equals(from) && Issue.STATUS_OPEN.equals(to));
    }

    public void deleteIssue(long id) throws SQLException {
        if (!db.deleteIssue(id)) {
            throw new ServiceException(404, "issue not found: " + id);
        }
    }

    // ---------- comments ----------

    public Comment addComment(long issueId, String body) throws SQLException {
        if (db.issueById(issueId).isEmpty()) {
            throw new ServiceException(404, "issue not found: " + issueId);
        }
        if (body == null || body.isBlank()) {
            throw new ServiceException(400, "comment body is required");
        }
        return db.addComment(issueId, body.trim());
    }

    public List<Comment> listComments(long issueId) throws SQLException {
        if (db.issueById(issueId).isEmpty()) {
            throw new ServiceException(404, "issue not found: " + issueId);
        }
        return db.listComments(issueId);
    }
}
