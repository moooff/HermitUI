package tracker.http;

import com.sun.net.httpserver.HttpExchange;
import tracker.model.Project;
import tracker.service.ProjectService;

import java.util.List;
import java.util.Map;

/**
 * /api/projects            GET (list), POST (create)
 * /api/projects/{id}       GET, PATCH (rename), DELETE
 */
public class ProjectHandler implements com.sun.net.httpserver.HttpHandler {
    private final ProjectService projects;
    private final tracker.repository.IssueRepository issueRepo;

    public ProjectHandler(ProjectService projects, tracker.repository.IssueRepository issueRepo) {
        this.projects = projects;
        this.issueRepo = issueRepo;
    }

    @Override
    public void handle(HttpExchange ex) {
        Http.guard(ex, () -> {
            Http.Ctx ctx = Http.parse(ex);
            String path = ctx.path;
            String method = ctx.method;

            if (path.equals("/api/projects") && method.equals("GET")) {
                List<Project> all = projects.list();
                Http.sendJson(ex, 200, Http.listJson(all, p -> Http.projectJson(p)));
                return;
            }
            if (path.equals("/api/projects") && method.equals("POST")) {
                Map<String, Object> body = ctx.jsonBody();
                String name = Http.asString(body.get("name"), "");
                Project p = projects.create(name, System.currentTimeMillis());
                Http.sendJson(ex, 201, Http.projectJson(p));
                return;
            }

            // /api/projects/{id}/stats  (checked before the plain {id} routes)
            if (path.matches("/api/projects/\\d+/stats") && method.equals("GET")) {
                long pid = parseId(path);
                projects.get(pid); // 404 if missing
                Map<String, Object> stats = Map.of(
                        "project_id", pid,
                        "open", issueRepo.countByStatus(pid, "open"),
                        "in_progress", issueRepo.countByStatus(pid, "in_progress"),
                        "done", issueRepo.countByStatus(pid, "done"),
                        "total", issueRepo.countByStatus(pid));
                Http.sendJson(ex, 200, stats);
                return;
            }

            long id = parseId(path);
            if (id > 0) {
                if (method.equals("GET")) {
                    Http.sendJson(ex, 200, Http.projectJson(projects.get(id)));
                } else if (method.equals("PATCH")) {
                    Map<String, Object> body = ctx.jsonBody();
                    String name = Http.asString(body.get("name"), "");
                    Http.sendJson(ex, 200, Http.projectJson(projects.rename(id, name)));
                } else if (method.equals("DELETE")) {
                    projects.delete(id);
                    Http.sendJson(ex, 200, Map.of("deleted", id));
                } else {
                    Http.sendError(ex, 405, "method not allowed");
                }
                return;
            }

            Http.sendError(ex, 404, "not found");
        });
    }

    static long parseId(String path) {
        String[] parts = path.split("/");
        // /api/projects/{id}  -> parts[3]
        // /api/projects/{id}/stats -> parts[3]
        if (parts.length >= 4) {
            try {
                return Long.parseLong(parts[3]);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }
}
