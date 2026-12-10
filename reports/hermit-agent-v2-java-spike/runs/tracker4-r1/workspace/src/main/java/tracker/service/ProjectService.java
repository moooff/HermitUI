package tracker.service;

import tracker.model.Project;
import tracker.repository.ProjectRepository;

import java.util.List;

/** Business rules for projects: unique names, no delete while active issues remain. */
public class ProjectService {
    private final ProjectRepository projects;

    public ProjectService(ProjectRepository projects) {
        this.projects = projects;
    }

    public Project create(String name, long now) {
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "name is required");
        }
        String trimmed = name.trim();
        try {
            if (projects.byName(trimmed) != null) {
                throw new ServiceException(409, "project name already exists: " + trimmed);
            }
            return projects.create(trimmed, now);
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public List<Project> list() {
        try {
            return projects.all();
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public Project get(long id) {
        try {
            Project p = projects.byId(id);
            if (p == null) throw new ServiceException(404, "project not found");
            return p;
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    public Project rename(long id, String name) {
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "name is required");
        }
        String trimmed = name.trim();
        try {
            get(id);
            Project other = projects.byName(trimmed);
            if (other != null && other.id != id) {
                throw new ServiceException(409, "project name already exists: " + trimmed);
            }
            if (!projects.rename(id, trimmed)) {
                throw new ServiceException(404, "project not found");
            }
            return projects.byId(id);
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }

    /** Refuses to delete a project that still has issues that are not done. */
    public void delete(long id) {
        try {
            get(id);
            int openOrInProgress = projects.countIssuesNotDone(id);
            if (openOrInProgress > 0) {
                throw new ServiceException(409,
                        "project has " + openOrInProgress + " issue(s) that are not done");
            }
            if (!projects.delete(id)) {
                throw new ServiceException(404, "project not found");
            }
        } catch (java.sql.SQLException e) {
            throw new ServiceException(500, "database error: " + e.getMessage());
        }
    }
}
