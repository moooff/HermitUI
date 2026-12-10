package issuetracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import issuetracker.model.Comment;
import issuetracker.model.Issue;
import issuetracker.model.Project;
import issuetracker.repository.Conflict;
import issuetracker.repository.NotFound;
import issuetracker.service.Service;
import issuetracker.service.Service.BadRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Handles every /api route. Delegates to {@link Service} and maps its
 * exceptions to HTTP status codes:
 *   BadRequest -> 400, NotFound -> 404, Conflict -> 409, bad JSON -> 400.
 */
public class ApiHandler implements HttpHandler {
    private final Service service;

    public ApiHandler(Service service) {
        this.service = service;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            Map<String, String> query = HttpUtil.parseQuery(ex.getRequestURI().getRawQuery());
            String body = (method.equals("POST") || method.equals("PUT") || method.equals("PATCH"))
                    ? HttpUtil.readBody(ex) : "";
            Object payload = body.isEmpty() ? new LinkedHashMap<>() : Json.parse(body);

            route(method, path, query, payload, ex);
        } catch (BadRequest e) {
            HttpUtil.sendError(ex, 400, e.getMessage());
        } catch (NotFound e) {
            HttpUtil.sendError(ex, 404, e.getMessage());
        } catch (Conflict e) {
            HttpUtil.sendError(ex, 409, e.getMessage());
        } catch (IllegalArgumentException e) { // bad JSON
            HttpUtil.sendError(ex, 400, "Invalid JSON: " + e.getMessage());
        } catch (Exception e) {
            HttpUtil.sendError(ex, 500, "Internal error: " + e.getMessage());
        } finally {
            ex.close();
        }
    }

    private void route(String method, String path, Map<String, String> q,
                       Object payloadObj, HttpExchange ex) throws Exception {
        Map<String, Object> payload = (payloadObj instanceof Map) ? Json.asObject(payloadObj) : new LinkedHashMap<>();
        if (path.equals("/api/projects")) {
            if (method.equals("GET")) {
                HttpUtil.sendJson(ex, 200, projectsJson(service.listProjects()));
            } else if (method.equals("POST")) {
                Project p = service.createProject(Json.str(payload, "name"));
                HttpUtil.sendJson(ex, 201, projectJson(p));
            } else {
                notAllowed(ex);
            }
            return;
        }

        if (path.startsWith("/api/projects/")) {
            String rest = path.substring("/api/projects/".length());
            String[] parts = rest.split("/");
            long id = Long.parseLong(parts[0]);

            if (parts.length == 1) {
                if (method.equals("GET")) {
                    HttpUtil.sendJson(ex, 200, projectJson(service.getProject(id)));
                } else if (method.equals("PUT")) {
                    Project p = service.renameProject(id, Json.str(payload, "name"));
                    HttpUtil.sendJson(ex, 200, projectJson(p));
                } else if (method.equals("DELETE")) {
                    service.deleteProject(id);
                    HttpUtil.sendJson(ex, 200, Map.of("ok", true));
                } else {
                    notAllowed(ex);
                }
                return;
            }

            if (parts.length == 2 && parts[1].equals("issues")) {
                if (method.equals("GET")) {
                    List<Issue> issues = service.listIssues(id, q.get("status"), q.get("priority"),
                            q.get("q"), HttpUtil.intParam(q, "limit", 50), HttpUtil.intParam(q, "offset", 0));
                    HttpUtil.sendJson(ex, 200, issuesJson(issues));
                } else if (method.equals("POST")) {
                    Issue issue = service.createIssue(id, Json.str(payload, "title"),
                            Json.strOr(payload, "description", ""), Json.strOr(payload, "priority", "medium"));
                    HttpUtil.sendJson(ex, 201, issueJson(issue));
                } else {
                    notAllowed(ex);
                }
                return;
            }

            if (parts.length == 2 && parts[1].equals("stats")) {
                if (method.equals("GET")) {
                    Map<String, Long> counts = service.stats(id);
                    HttpUtil.sendJson(ex, 200, Map.of("project_id", id, "counts", counts));
                } else {
                    notAllowed(ex);
                }
                return;
            }

            throw new NotFound("Unknown route " + path);
        }

        if (path.startsWith("/api/issues/")) {
            String rest = path.substring("/api/issues/".length());
            String[] parts = rest.split("/");
            long id = Long.parseLong(parts[0]);

            if (parts.length == 1) {
                if (method.equals("GET")) {
                    HttpUtil.sendJson(ex, 200, issueJson(service.getIssue(id)));
                } else if (method.equals("PUT")) {
                    Issue issue = service.updateIssue(id, Json.str(payload, "title"),
                            Json.strOr(payload, "description", ""), Json.strOr(payload, "priority", "medium"));
                    HttpUtil.sendJson(ex, 200, issueJson(issue));
                } else if (method.equals("DELETE")) {
                    service.deleteIssue(id);
                    HttpUtil.sendJson(ex, 200, Map.of("ok", true));
                } else {
                    notAllowed(ex);
                }
                return;
            }

            if (parts.length == 2 && parts[1].equals("status")) {
                if (method.equals("PUT") || method.equals("POST")) {
                    Issue issue = service.changeStatus(id, Json.str(payload, "status"));
                    HttpUtil.sendJson(ex, 200, issueJson(issue));
                } else {
                    notAllowed(ex);
                }
                return;
            }

            if (parts.length == 2 && parts[1].equals("comments")) {
                if (method.equals("GET")) {
                    HttpUtil.sendJson(ex, 200, commentsJson(service.listComments(id)));
                } else if (method.equals("POST")) {
                    Comment c = service.addComment(id, Json.str(payload, "author"),
                            Json.str(payload, "body"));
                    HttpUtil.sendJson(ex, 201, commentJson(c));
                } else {
                    notAllowed(ex);
                }
                return;
            }

            throw new NotFound("Unknown route " + path);
        }

        throw new NotFound("Unknown route " + path);
    }

    private void notAllowed(HttpExchange ex) throws IOException {
        HttpUtil.sendError(ex, 405, "Method not allowed");
    }

    // --------------------------------------------------------------- JSON shapes

    private static Map<String, Object> projectJson(Project p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id);
        m.put("name", p.name);
        return m;
    }

    private static List<Map<String, Object>> projectsJson(List<Project> projects) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Project p : projects) out.add(projectJson(p));
        return out;
    }

    private static Map<String, Object> issueJson(Issue i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id);
        m.put("project_id", i.projectId);
        m.put("title", i.title);
        m.put("description", i.description);
        m.put("priority", i.priority);
        m.put("status", i.status);
        m.put("created_at", i.createdAt);
        return m;
    }

    private static List<Map<String, Object>> issuesJson(List<Issue> issues) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Issue i : issues) out.add(issueJson(i));
        return out;
    }

    private static Map<String, Object> commentJson(Comment c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id);
        m.put("issue_id", c.issueId);
        m.put("author", c.author);
        m.put("body", c.body);
        m.put("created_at", c.createdAt);
        return m;
    }

    private static List<Map<String, Object>> commentsJson(List<Comment> comments) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Comment c : comments) out.add(commentJson(c));
        return out;
    }
}
