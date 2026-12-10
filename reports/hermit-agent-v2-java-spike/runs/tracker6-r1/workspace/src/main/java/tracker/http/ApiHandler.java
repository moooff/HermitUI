package tracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import tracker.model.ApiException;
import tracker.service.CommentService;
import tracker.service.IssueService;
import tracker.service.ProjectService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ApiHandler implements HttpHandler {
    private final ProjectService projectService;
    private final IssueService issueService;
    private final CommentService commentService;
    private final Path staticDir;

    public ApiHandler(ProjectService projectService, IssueService issueService,
                       CommentService commentService, Path staticDir) {
        this.projectService = projectService;
        this.issueService = issueService;
        this.commentService = commentService;
        this.staticDir = staticDir;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (ApiException e) {
            send(ex, e.status(), errorJson(e.getMessage()));
        } catch (IllegalArgumentException e) {
            send(ex, 400, errorJson("Bad request: " + e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, errorJson("Internal server error"));
        } finally {
            ex.close();
        }
    }

    private void route(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = URLDecoder.decode(ex.getRequestURI().getPath(), StandardCharsets.UTF_8);

        if (path.equals("/") || path.equals("/index.html")) {
            serveStatic(ex, "index.html");
            return;
        }
        if (!path.startsWith("/api/")) {
            // Everything else is a static asset (e.g. /vue.global.prod.js).
            serveStatic(ex, path.substring(1));
            return;
        }

        String[] parts = path.substring(5).split("/"); // e.g. projects/1/issues
        try {
            if (parts[0].equals("projects")) {
                routeProjects(ex, method, parts);
            } else if (parts[0].equals("issues")) {
                routeIssues(ex, method, parts);
            } else {
                send(ex, 404, errorJson("Not found"));
            }
        } catch (ApiException e) {
            throw e;
        }
    }

    private void routeProjects(HttpExchange ex, String method, String[] parts) throws IOException {
        if (parts.length == 1) {
            if (method.equals("GET")) {
                send(ex, 200, jsonArray(p -> projectJson(p), projectService.list()));
            } else if (method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 201, projectJson(projectService.create(Json.str(body, "name"))));
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        long id = parseId(parts[1]);
        if (parts.length == 2) {
            if (method.equals("GET")) {
                send(ex, 200, projectJson(projectService.get(id)));
            } else if (method.equals("PUT")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 200, projectJson(projectService.rename(id, Json.str(body, "name"))));
            } else if (method.equals("DELETE")) {
                projectService.delete(id);
                send(ex, 200, "{}");
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        if (parts.length == 3 && parts[2].equals("stats")) {
            if (method.equals("GET")) {
                send(ex, 200, statsJson(issueService.stats(id)));
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        if (parts.length == 3 && parts[2].equals("issues")) {
            if (method.equals("GET")) {
                Map<String, String> q = query(ex);
                int limit = intParam(q.get("limit"), 50);
                int offset = intParam(q.get("offset"), 0);
                send(ex, 200, jsonArray(p -> issueJson(p),
                        issueService.list(id, q.get("status"), q.get("priority"), q.get("q"), limit, offset)));
            } else if (method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 201, issueJson(issueService.create(id,
                        Json.str(body, "title"), Json.str(body, "description"), Json.str(body, "priority"))));
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        send(ex, 404, errorJson("Not found"));
    }

    private void routeIssues(HttpExchange ex, String method, String[] parts) throws IOException {
        if (parts.length < 2) {
            send(ex, 404, errorJson("Not found"));
            return;
        }
        long id = parseId(parts[1]);
        if (parts.length == 2) {
            if (method.equals("GET")) {
                send(ex, 200, issueJson(issueService.get(id)));
            } else if (method.equals("PUT")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 200, issueJson(issueService.update(id,
                        Json.str(body, "title"), Json.str(body, "description"), Json.str(body, "priority"))));
            } else if (method.equals("DELETE")) {
                issueService.delete(id);
                send(ex, 200, "{}");
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        if (parts.length == 3 && parts[2].equals("status")) {
            if (method.equals("PATCH") || method.equals("PUT")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 200, issueJson(issueService.changeStatus(id, Json.str(body, "status"))));
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        if (parts.length == 3 && parts[2].equals("comments")) {
            if (method.equals("GET")) {
                send(ex, 200, jsonArray(p -> commentJson(p), commentService.list(id)));
            } else if (method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 201, commentJson(commentService.add(id, Json.str(body, "body"))));
            } else {
                send(ex, 405, errorJson("Method not allowed"));
            }
            return;
        }
        send(ex, 404, errorJson("Not found"));
    }

    // ---- helpers ----

    private static long parseId(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("Invalid id: " + s);
        }
    }

    private static int intParam(String v, int def) {
        if (v == null || v.isBlank()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("Invalid number: " + v);
        }
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                out.put(URLDecoder.decode(pair, StandardCharsets.UTF_8), "");
            } else {
                out.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    private static Map<String, Object> readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (body.isBlank()) return new java.util.LinkedHashMap<>();
            return Json.parse(body);
        }
    }

    private void serveStatic(HttpExchange ex, String name) throws IOException {
        // Prevent path traversal.
        Path file = staticDir.resolve(name).normalize();
        if (!file.startsWith(staticDir)) {
            send(ex, 403, errorJson("Forbidden"));
            return;
        }
        if (!Files.exists(file) || Files.isDirectory(file)) {
            send(ex, 404, errorJson("Not found"));
            return;
        }
        byte[] data = Files.readAllBytes(file);
        String type = name.endsWith(".js") ? "application/javascript"
                : name.endsWith(".css") ? "text/css"
                : name.endsWith(".html") ? "text/html"
                : "application/octet-stream";
        ex.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static String errorJson(String message) {
        return "{\"error\":\"" + Json.escape(message) + "\"}";
    }

    private interface Jsoner {
        String json(Object o);
    }

    private static String jsonArray(Jsoner j, List<?> items) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) b.append(',');
            b.append(j.json(items.get(i)));
        }
        return b.append(']').toString();
    }

    private static String projectJson(Object p) {
        var proj = (tracker.model.Project) p;
        return String.format("{\"id\":%d,\"name\":\"%s\",\"created_at\":\"%s\"}",
                proj.id(), Json.escape(proj.name()), Json.escape(proj.createdAt()));
    }

    private static String issueJson(Object o) {
        var i = (tracker.model.Issue) o;
        return String.format(
                "{\"id\":%d,\"project_id\":%d,\"title\":\"%s\",\"description\":\"%s\",\"priority\":\"%s\",\"status\":\"%s\",\"created_at\":\"%s\"}",
                i.id(), i.projectId(), Json.escape(i.title()), Json.escape(i.description()),
                i.priority(), i.status(), Json.escape(i.createdAt()));
    }

    private static String commentJson(Object o) {
        var c = (tracker.model.Comment) o;
        return String.format("{\"id\":%d,\"issue_id\":%d,\"body\":\"%s\",\"created_at\":\"%s\"}",
                c.id(), c.issueId(), Json.escape(c.body()), Json.escape(c.createdAt()));
    }

    private static String statsJson(Map<String, Long> stats) {
        StringBuilder b = new StringBuilder("{");
        String[] keys = {"open", "in_progress", "done"};
        for (int i = 0; i < keys.length; i++) {
            if (i > 0) b.append(',');
            b.append('"').append(keys[i]).append("\":").append(stats.getOrDefault(keys[i], 0L));
        }
        return b.append('}').toString();
    }
}
