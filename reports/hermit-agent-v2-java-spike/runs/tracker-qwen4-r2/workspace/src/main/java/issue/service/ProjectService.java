package issue.service;

import java.sql.SQLException;
import java.util.List;

import issue.model.ApiError;
import issue.model.Comment;
import issue.model.Issue;
import issue.model.Project;
import issue.model.ProjectInput;
import issue.model.ProjectStats;
import issue.repository.CommentRepository;
import issue.repository.Database;
import issue.repository.IssueRepository;
import issue.repository.ProjectRepository;

/**
 * Business rules around projects.
 *
 * <ul>
 *   <li>a name is required and unique (case-insensitive) - 400 / 409;</li>
 *   <li>deleting a project that still has issues which are not done is refused - 409;</li>
 *   <li>deleting an empty or fully-finished project also removes its comments.</li>
 * </ul>
 */
public class ProjectService {

    private static final int MAX_NAME = 200;

    private final ProjectRepository projects;
    private final IssueRepository issues;
    private final CommentRepository comments;

    public ProjectService(Database db) {
        this.projects = new ProjectRepository(db);
        this.issues = new IssueRepository(db);
        this.comments = new CommentRepository(db);
    }

    /** Used by the tests to build a service over one database. */
    public ProjectService(ProjectRepository projects, IssueRepository issues, CommentRepository comments) {
        this.projects = projects;
        this.issues = issues;
        this.comments = comments;
    }

    public List<Project> list() {
        try {
            return projects.findAll();
        } catch (SQLException e) {
            throw new IllegalStateException("could not read projects", e);
        }
    }

    public Project get(long id) {
        try {
            return projects.findById(id).orElseThrow(() ->
                    ApiError.notFound("project_not_found", "project #" + id + " does not exist"));
        } catch (SQLException e) {
            throw new IllegalStateException("could not read project " + id, e);
        }
    }

    /** {@code POST /api/projects} */
    public Project create(ProjectInput input) {
        String name = requireName(input == null ? null : input.name());
        try {
            projects.findByName(name).ifPresent(existing -> {
                throw ApiError.conflict("duplicate_project_name",
                        "a project named \"" + name + "\" already exists (id " + existing.id() + ")");
            });
            return projects.insert(name, Database.now());
        } catch (SQLException e) {
            throw rethrow(e);
        }
    }

    /** {@code PUT /api/projects/{id}} - rename. */
    public Project rename(long id, ProjectInput input) {
        Project project = get(id);
        String name = requireName(input == null ? null : input.name());
        try {
            projects.findByName(name).ifPresent(existing -> {
                if (existing.id() != id) {
                    throw ApiError.conflict("duplicate_project_name",
                            "a project named \"" + name + "\" already exists (id " + existing.id() + ")");
                }
            });
            projects.rename(id, name);
            return projects.findById(id).orElse(project);
        } catch (SQLException e) {
            throw rethrow(e);
        }
    }

    /**
     * {@code DELETE /api/projects/{id}}. Refused with 409 while the project still has issues that
     * are not done; the refusal names the count so the caller knows what to finish.
     *
     * <p>Deleting an allowed project removes its issues and their comments through the database's
     * {@code ON DELETE CASCADE} rules, so nothing is left behind.</p>
     */
    public void delete(long id) {
        Project project = get(id);
        try {
            int notDone = issues.countNotDone(id);
            if (notDone > 0) {
                throw ApiError.conflict("project_has_open_issues",
                        "project \"" + project.name() + "\" still has " + notDone
                                + " issue(s) that are not done; finish or remove them first");
            }
            for (Issue issue : issues.findAllByProject(id)) {
                comments.deleteByIssue(issue.id());
            }
            projects.deleteById(id);
        } catch (SQLException e) {
            throw rethrow(e);
        }
    }

    /** {@code GET /api/projects/{id}/stats} - issue counts per status. */
    public ProjectStats stats(long id) {
        get(id);
        try {
            int open = 0;
            int inProgress = 0;
            int done = 0;
            for (IssueRepository.StatusCount sc : issues.countByStatus(id)) {
                if (sc.status() == null) {
                    continue;
                }
                switch (sc.status()) {
                    case OPEN -> open = sc.count();
                    case IN_PROGRESS -> inProgress = sc.count();
                    case DONE -> done = sc.count();
                }
            }
            return new ProjectStats(id, open, inProgress, done, open + inProgress + done);
        } catch (SQLException e) {
            throw new IllegalStateException("could not count issues of project " + id, e);
        }
    }

    private static String requireName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw ApiError.badRequest("invalid_project_name", "project name is required");
        }
        String name = raw.trim();
        if (name.length() > MAX_NAME) {
            throw ApiError.badRequest("invalid_project_name", "project name must be at most " + MAX_NAME + " characters");
        }
        return name;
    }

    private static RuntimeException rethrow(SQLException e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.contains("UNIQUE constraint failed")) {
            return ApiError.conflict("duplicate_project_name", "a project with that name already exists");
        }
        return new IllegalStateException(msg, e);
    }
}
