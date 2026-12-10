package issuetracker.service;

import issuetracker.model.*;
import issuetracker.repository.*;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Business rules. All rule violations throw AppException (mapped to 400/404/409). */
public class IssueService {
    private final ProjectRepository projects;
    private final IssueRepository issues;
    private final CommentRepository comments;

    public IssueService(ProjectRepository projects, IssueRepository issues, CommentRepository comments) {
        this.projects = projects;
        this.issues = issues;
        this.comments = comments;
    }

    // ---------- projects ----------

    public List<Project> listProjects() {
        try { return projects.findAll(); } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public Project createProject(String name) {
        String n = requireText(name, "Project name is required", 100);
        try {
            if (projects.findByName(n) != null)
                throw AppException.conflict("A project named '" + n + "' already exists");
            return projects.insert(n);
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public Project renameProject(long id, String name) {
        Project p = requireProject(id);
        String n = requireText(name, "Project name is required", 100);
        try {
            Project other = projects.findByName(n);
            if (other != null && other.getId() != id)
                throw AppException.conflict("A project named '" + n + "' already exists");
            Project updated = projects.updateName(id, n);
            if (updated == null) throw AppException.notFound("Project " + id + " not found");
            return updated;
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public void deleteProject(long id) {
        requireProject(id);
        int notDone = countNotDone(id);
        if (notDone > 0)
            throw AppException.conflict(
                "Project " + id + " still has " + notDone + " issue(s) that are not done; finish or remove them first");
        try { projects.delete(id); } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public Project getProject(long id) { return requireProject(id); }

    // ---------- issues ----------

    public List<Issue> listIssues(long projectId, Status status, Priority priority, String q,
                                  Integer limit, Integer offset) {
        requireProject(projectId);
        try {
            IssueRepository.Filter f = IssueRepository.Filter.of(
                status, priority, q, limit == null ? 50 : limit, offset == null ? 0 : offset);
            return issues.findFiltered(projectId, f);
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public int countIssues(long projectId, Status status, Priority priority, String q) {
        requireProject(projectId);
        try {
            return issues.countFiltered(projectId, IssueRepository.Filter.of(status, priority, q, 50, 0));
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public Issue getIssue(long id) {
        return requireIssue(id);
    }

    public Issue createIssue(long projectId, String title, String description, String priority) {
        requireProject(projectId);
        String t = requireText(title, "Title is required", 200);
        Priority pr = parsePriority(priority, "medium");
        try { return issues.insert(projectId, t, description, pr); }
        catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public Issue updateIssue(long id, String title, String description, String priority) {
        requireIssue(id);
        String t = requireText(title, "Title is required", 200);
        Priority pr = parsePriority(priority, "medium");
        try {
            Issue u = issues.update(id, t, description, pr);
            if (u == null) throw AppException.notFound("Issue " + id + " not found");
            return u;
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    /** Status transitions: open -> in_progress -> done, or in_progress -> open. Anything else: 409. */
    public Issue changeStatus(long id, String statusName) {
        Issue issue = requireIssue(id);
        Status target = Status.parse(statusName);
        if (target == null)
            throw AppException.badRequest("Unknown status '" + statusName + "'; allowed: open, in_progress, done");
        if (!isAllowedMove(issue.getStatus(), target))
            throw AppException.conflict("Issue #" + id + " can't move from "
                + json(issue.getStatus()) + " to " + json(target));
        try { return issues.updateStatus(id, target); } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    static boolean isAllowedMove(Status from, Status to) {
        if (from == to) return true;
        return switch (from) {
            case OPEN -> to == Status.IN_PROGRESS;
            case IN_PROGRESS -> to == Status.OPEN || to == Status.DONE;
            case DONE -> false;
        };
    }

    public void deleteIssue(long id) {
        requireIssue(id);
        try { issues.delete(id); } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    // ---------- stats ----------

    public Map<String, Object> projectStats(long projectId) {
        Project p = requireProject(projectId);
        try {
            Map<String, Object> counts = new LinkedHashMap<>();
            counts.put("open", issues.countByStatus(p.getId(), Status.OPEN));
            counts.put("in_progress", issues.countByStatus(p.getId(), Status.IN_PROGRESS));
            counts.put("done", issues.countByStatus(p.getId(), Status.DONE));
            counts.put("total", issues.countByStatus(p.getId(), Status.OPEN)
                    + issues.countByStatus(p.getId(), Status.IN_PROGRESS)
                    + issues.countByStatus(p.getId(), Status.DONE));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("projectId", p.getId());
            out.put("projectName", p.getName());
            out.put("counts", counts);
            return out;
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    private int countNotDone(long projectId) {
        try { return issues.countNotDone(projectId); } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    // ---------- comments ----------

    public List<Comment> listComments(long issueId) {
        requireIssue(issueId);
        try { return comments.findByIssue(issueId); } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public Comment addComment(long issueId, String author, String body) {
        requireIssue(issueId);
        String b = requireText(body, "Comment body is required", 5000);
        try { return comments.insert(issueId, author, b); }
        catch (SQLException e) { throw new IllegalStateException(e); }
    }

    // ---------- helpers ----------

    private Project requireProject(long id) {
        Project p;
        try { p = projects.findById(id); } catch (SQLException e) { throw new IllegalStateException(e); }
        if (p == null) throw AppException.notFound("Project " + id + " not found");
        return p;
    }

    private Issue requireIssue(long id) {
        Issue i;
        try { i = issues.findById(id); } catch (SQLException e) { throw new IllegalStateException(e); }
        if (i == null) throw AppException.notFound("Issue " + id + " not found");
        return i;
    }

    private static String requireText(String s, String msg, int max) {
        if (s == null || s.trim().isEmpty()) throw AppException.badRequest(msg);
        String t = s.trim();
        if (t.length() > max) throw AppException.badRequest("Value too long (max " + max + " characters)");
        return t;
    }

    private static Priority parsePriority(String s, String def) {
        if (s == null || s.isBlank()) return Priority.valueOf(def.toUpperCase());
        Priority p = Priority.parse(s);
        if (p == null)
            throw AppException.badRequest("Unknown priority '" + s + "'; allowed: low, medium, high");
        return p;
    }

    static String json(Status s) {
        return s.name().toLowerCase();
    }
}
