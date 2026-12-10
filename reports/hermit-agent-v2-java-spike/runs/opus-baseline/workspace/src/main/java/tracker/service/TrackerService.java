package tracker.service;

import tracker.model.Comment;
import tracker.model.Issue;
import tracker.model.IssueQuery;
import tracker.model.Page;
import tracker.model.Priority;
import tracker.model.Project;
import tracker.model.Stats;
import tracker.model.Status;
import tracker.repository.CommentRepository;
import tracker.repository.Database;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The business rules. Inputs arrive as raw strings (null = not given) and are validated here,
 * so every caller (HTTP, tests) gets the same answers: {@link ValidationException} for bad input,
 * {@link NotFoundException} for unknown ids and {@link ConflictException} for rule violations.
 */
public class TrackerService {
    static final int MAX_NAME = 100, MAX_TITLE = 200, MAX_TEXT = 10_000;

    private final Database db;
    private final ProjectRepository projects = new ProjectRepository();
    private final IssueRepository issues = new IssueRepository();
    private final CommentRepository comments = new CommentRepository();
    private final Supplier<String> clock;

    public TrackerService(Database db) { this(db, () -> Instant.now().toString()); }

    public TrackerService(Database db, Supplier<String> clock) {
        this.db = db;
        this.clock = clock;
    }

    // ---- projects ---------------------------------------------------------------------------

    public List<Project> listProjects() { return db.tx(projects::findAll); }

    public Project getProject(long id) { return db.tx(c -> project(c, id)); }

    public Project createProject(String name) {
        String n = required(name, "name", MAX_NAME);
        return db.tx(c -> {
            if (projects.nameTaken(c, n, -1)) throw new ConflictException("a project named '" + n + "' already exists");
            return projects.insert(c, n, clock.get());
        });
    }

    public Project renameProject(long id, String name) {
        String n = required(name, "name", MAX_NAME);
        return db.tx(c -> {
            Project p = project(c, id);
            if (projects.nameTaken(c, n, id)) throw new ConflictException("a project named '" + n + "' already exists");
            projects.rename(c, id, n);
            return new Project(p.id(), n, p.createdAt());
        });
    }

    /** Refused while the project has issues that aren't done; done issues and their comments go with it. */
    public void deleteProject(long id) {
        db.tx(c -> {
            Project p = project(c, id);
            Stats s = issues.stats(c, id);
            int unfinished = s.open() + s.inProgress();
            if (unfinished > 0) {
                throw new ConflictException("project '" + p.name() + "' still has " + unfinished
                        + (unfinished == 1 ? " issue that isn't done" : " issues that aren't done"));
            }
            projects.delete(c, id);
            return null;
        });
    }

    public Stats stats(long projectId) {
        return db.tx(c -> {
            project(c, projectId);
            return issues.stats(c, projectId);
        });
    }

    // ---- issues -----------------------------------------------------------------------------

    public Page<Issue> listIssues(long projectId, String status, String priority, String q, String limit, String offset) {
        IssueQuery query = new IssueQuery(
                status == null || status.isEmpty() ? null : parseStatus(status),
                priority == null || priority.isEmpty() ? null : parsePriority(priority),
                q,
                intParam(limit, "limit", IssueQuery.DEFAULT_LIMIT, 1, IssueQuery.MAX_LIMIT),
                intParam(offset, "offset", 0, 0, Integer.MAX_VALUE));
        return db.tx(c -> {
            project(c, projectId);
            return issues.find(c, projectId, query);
        });
    }

    public Issue getIssue(long id) { return db.tx(c -> issue(c, id)); }

    public Issue createIssue(long projectId, String title, String description, String priority) {
        String t = required(title, "title", MAX_TITLE);
        String d = optional(description, "description", MAX_TEXT, "");
        Priority p = priority == null ? Priority.MEDIUM : parsePriority(priority);
        return db.tx(c -> {
            project(c, projectId);
            return issues.insert(c, projectId, t, d, p, clock.get());
        });
    }

    /** Changes the fields that are given (null = keep); the status has its own rules, see {@link #moveIssue}. */
    public Issue updateIssue(long id, String title, String description, String priority) {
        String t = title == null ? null : required(title, "title", MAX_TITLE);
        String d = optional(description, "description", MAX_TEXT, null);
        Priority p = priority == null ? null : parsePriority(priority);
        return db.tx(c -> {
            Issue old = issue(c, id);
            issues.update(c, id, t != null ? t : old.title(), d != null ? d : old.description(),
                    p != null ? p : old.priority(), clock.get());
            return issue(c, id);
        });
    }

    /** open -> in_progress -> done, or in_progress -> open; anything else is a conflict. */
    public Issue moveIssue(long id, String status) {
        if (status == null || status.isBlank()) throw new ValidationException("status is required");
        Status target = parseStatus(status);
        return db.tx(c -> {
            Issue old = issue(c, id);
            if (!old.status().canMoveTo(target)) {
                String allowed = old.status().next().isEmpty() ? "none, it is done"
                        : old.status().next().stream().map(Status::wire).sorted().collect(Collectors.joining(", "));
                throw new ConflictException("issue #" + id + " can't move from " + old.status().wire()
                        + " to " + target.wire() + " (allowed: " + allowed + ")");
            }
            issues.setStatus(c, id, target, clock.get());
            return issue(c, id);
        });
    }

    public void deleteIssue(long id) {
        db.tx(c -> {
            issue(c, id);
            issues.delete(c, id);
            return null;
        });
    }

    // ---- comments ---------------------------------------------------------------------------

    public List<Comment> listComments(long issueId) {
        return db.tx(c -> {
            issue(c, issueId);
            return comments.findByIssue(c, issueId);
        });
    }

    public Comment addComment(long issueId, String body) {
        String b = required(body, "body", MAX_TEXT);
        return db.tx(c -> {
            issue(c, issueId);
            return comments.insert(c, issueId, b, clock.get());
        });
    }

    // ---- helpers ----------------------------------------------------------------------------

    private Project project(Connection c, long id) throws SQLException {
        return projects.findById(c, id).orElseThrow(() -> new NotFoundException("project " + id + " not found"));
    }

    private Issue issue(Connection c, long id) throws SQLException {
        return issues.findById(c, id).orElseThrow(() -> new NotFoundException("issue " + id + " not found"));
    }

    private static String required(String value, String field, int max) {
        if (value == null || value.isBlank()) throw new ValidationException(field + " is required");
        return checkLength(value.strip(), field, max);
    }

    private static String optional(String value, String field, int max, String dflt) {
        return value == null ? dflt : checkLength(value.strip(), field, max);
    }

    private static String checkLength(String value, String field, int max) {
        if (value.length() > max) throw new ValidationException(field + " is longer than " + max + " characters");
        return value;
    }

    private static Status parseStatus(String s) {
        return Status.parse(s).orElseThrow(() ->
                new ValidationException("unknown status '" + s + "' (use open, in_progress or done)"));
    }

    private static Priority parsePriority(String s) {
        return Priority.parse(s).orElseThrow(() ->
                new ValidationException("unknown priority '" + s + "' (use low, medium or high)"));
    }

    private static int intParam(String s, String name, int dflt, int min, int max) {
        if (s == null || s.isEmpty()) return dflt;
        try {
            int v = Integer.parseInt(s);
            if (v >= min && v <= max) return v;
        } catch (NumberFormatException ignored) { }
        throw new ValidationException(name + " must be a whole number from " + min
                + (max == Integer.MAX_VALUE ? " up" : " to " + max));
    }
}
