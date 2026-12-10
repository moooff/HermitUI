package issuetracker.service;

import issuetracker.model.Project;
import issuetracker.repository.ProjectRepository;

import java.util.List;
import java.util.Optional;

public class ProjectService {
    private final ProjectRepository projects;

    public ProjectService(ProjectRepository projects) {
        this.projects = projects;
    }

    public Project create(String name) {
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "project name is required");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 100) {
            throw new ServiceException(400, "project name must be 100 characters or fewer");
        }
        try {
            long id = projects.create(trimmed);
            return projects.findById(id).orElseThrow();
        } catch (RuntimeException e) {
            if (e.getMessage() != null && e.getMessage().contains("UNIQUE")) {
                throw new ServiceException(409, "a project named '" + trimmed + "' already exists");
            }
            throw e;
        }
    }

    public List<Project> list() {
        return projects.list();
    }

    public Project get(long id) {
        return projects.findById(id)
            .orElseThrow(() -> new ServiceException(404, "project #" + id + " not found"));
    }

    public Project rename(long id, String name) {
        get(id);
        if (name == null || name.isBlank()) {
            throw new ServiceException(400, "project name is required");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 100) {
            throw new ServiceException(400, "project name must be 100 characters or fewer");
        }
        try {
            projects.rename(id, trimmed);
        } catch (RuntimeException e) {
            if (e.getMessage() != null && e.getMessage().contains("UNIQUE")) {
                throw new ServiceException(409, "a project named '" + trimmed + "' already exists");
            }
            throw e;
        }
        return get(id);
    }

    public void delete(long id) {
        get(id);
        long open = projects.countOpenIssues(id);
        if (open > 0) {
            throw new ServiceException(409,
                "project #" + id + " still has " + open + " issue(s) that are not done");
        }
        projects.delete(id);
    }
}
