package tracker.service;

import tracker.model.ApiException;
import tracker.model.Project;
import tracker.repository.ProjectRepository;

import java.sql.SQLException;
import java.util.List;

public class ProjectService {
    private final ProjectRepository projects;

    public ProjectService(ProjectRepository projects) {
        this.projects = projects;
    }

    public Project create(String name) {
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("Project name is required");
        }
        String trimmed = name.trim();
        try {
            if (projects.byName(trimmed) != null) {
                throw ApiException.conflict("Project name already exists: " + trimmed);
            }
            return projects.create(trimmed);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<Project> list() {
        try {
            return projects.list();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public Project get(long id) {
        try {
            Project p = projects.byId(id);
            if (p == null) throw ApiException.notFound("Project not found: " + id);
            return p;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public Project rename(long id, String name) {
        if (name == null || name.isBlank()) {
            throw ApiException.badRequest("Project name is required");
        }
        String trimmed = name.trim();
        try {
            Project other = projects.byName(trimmed);
            if (other != null && other.id() != id) {
                throw ApiException.conflict("Project name already exists: " + trimmed);
            }
            if (!projects.rename(id, trimmed)) throw ApiException.notFound("Project not found: " + id);
            return get(id);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public void delete(long id) {
        get(id);
        try {
            if (projects.countIssuesNotDone(id) > 0) {
                throw ApiException.conflict("Cannot delete project: it still has issues that are not done");
            }
            projects.delete(id);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
