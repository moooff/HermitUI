package issuetracker.http;

import com.sun.net.httpserver.HttpExchange;
import issuetracker.model.Issue;
import issuetracker.model.Project;
import issuetracker.service.CommentService;
import issuetracker.service.IssueService;
import issuetracker.service.ProjectService;

import java.util.Map;

/** All /api routes: projects, issues, comments, stats. */
public class ApiRouter {

    public static ApiHandler handler(ProjectService projects, IssueService issues,
                                     CommentService comments) {
        return new ApiHandler(req -> route(req, projects, issues, comments));
    }

    private static ApiHandler.Response route(ApiHandler.Request req, ProjectService projects,
                                             IssueService issues, CommentService comments) {
        HttpExchange ex = req.exchange();
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        String query = ex.getRequestURI().getRawQuery();
        Map<String, String> params = Query.parse(query);

        // /api/projects
        if (path.equals("/api/projects")) {
            if (method.equals("GET")) return new ApiHandler.Response(200, projects.list().stream().map(Views::project).toList());
            if (method.equals("POST")) {
                Project p = projects.create(string(req.body(), "name"));
                return new ApiHandler.Response(201, Views.project(p));
            }
            return bad("method not allowed: " + method);
        }

        // /api/projects/{id}
        Long pid = idAfter(path, "/api/projects/");
        if (pid != null) {
            String rest = path.substring("/api/projects/".length() + Long.toString(pid).length());
            if (rest.isEmpty()) {
                if (method.equals("GET")) return new ApiHandler.Response(200, Views.project(projects.get(pid)));
                if (method.equals("PUT")) return new ApiHandler.Response(200, Views.project(projects.rename(pid, string(req.body(), "name"))));
                if (method.equals("DELETE")) { projects.delete(pid); return new ApiHandler.Response(200, Map.of("deleted", pid)); }
                return bad("method not allowed: " + method);
            }
            if (rest.equals("/stats") && method.equals("GET")) {
                Map<String, Object> stats = new java.util.LinkedHashMap<>();
                stats.put("open", issues.list(pid, "open", null, null, IssueService.PAGE_MAX, 0).size());
                stats.put("in_progress", issues.list(pid, "in_progress", null, null, IssueService.PAGE_MAX, 0).size());
                stats.put("done", issues.list(pid, "done", null, null, IssueService.PAGE_MAX, 0).size());
                return new ApiHandler.Response(200, stats);
            }
            if (rest.equals("/issues")) {
                if (method.equals("GET")) {
                    var list = issues.list(pid, params.get("status"), params.get("priority"), params.get("q"),
                        intParam(params.get("limit"), 50), intParam(params.get("offset"), 0));
                    return new ApiHandler.Response(200, Views.issues(list));
                }
                if (method.equals("POST")) {
                    Issue i = issues.create(pid, string(req.body(), "title"),
                        string(req.body(), "description"), string(req.body(), "priority"));
                    return new ApiHandler.Response(201, Views.issue(i));
                }
                return bad("method not allowed: " + method);
            }
        }

        // /api/issues/{id}...
        Long iid = idAfter(path, "/api/issues/");
        if (iid != null) {
            String rest = path.substring("/api/issues/".length() + Long.toString(iid).length());
            if (rest.isEmpty()) {
                if (method.equals("GET")) return new ApiHandler.Response(200, Views.issue(issues.get(iid)));
                if (method.equals("PUT")) return new ApiHandler.Response(200,
                    Views.issue(issues.update(iid, string(req.body(), "title"),
                        string(req.body(), "description"), string(req.body(), "priority"))));
                if (method.equals("DELETE")) { issues.delete(iid); return new ApiHandler.Response(200, Map.of("deleted", iid)); }
                return bad("method not allowed: " + method);
            }
            if (rest.equals("/status") && method.equals("POST")) {
                return new ApiHandler.Response(200, Views.issue(issues.setStatus(iid, string(req.body(), "status"))));
            }
            if (rest.equals("/comments")) {
                if (method.equals("GET")) return new ApiHandler.Response(200, Views.comments(comments.list(iid)));
                if (method.equals("POST")) {
                    return new ApiHandler.Response(201, Views.comment(comments.create(iid, string(req.body(), "body"))));
                }
                return bad("method not allowed: " + method);
            }
        }

        return bad("no such endpoint: " + method + " " + path);
    }

    private static ApiHandler.Response bad(String message) {
        return new ApiHandler.Response(404, Map.of("error", message));
    }

    /** Returns the id when path is /api/{kind}/{id}[/rest], else null. */
    private static Long idAfter(String path, String prefix) {
        if (!path.startsWith(prefix)) return null;
        String rest = path.substring(prefix.length());
        int slash = rest.indexOf('/');
        String idPart = slash < 0 ? rest : rest.substring(0, slash);
        try {
            return Long.parseLong(idPart);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String string(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static int intParam(String value, int fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new issuetracker.service.ServiceException(400, "invalid number for parameter: " + value);
        }
    }
}
