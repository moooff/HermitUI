package issuetracker.http;

import issuetracker.model.*;
import issuetracker.service.AppException;
import issuetracker.service.IssueService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Routes every /api/* request; maps service errors to HTTP status codes. */
public class ApiHandler implements HttpHandler {
    private final IssueService service;

    public ApiHandler(IssueService service) { this.service = service; }

    public void handle(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (AppException e) {
            int code = switch (e.getKind()) {
                case BAD_REQUEST -> 400;
                case NOT_FOUND -> 404;
                case CONFLICT -> 409;
            };
            send(ex, code, Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            send(ex, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, Map.of("error", "Internal server error"));
        } finally {
            ex.close();
        }
    }

    private void route(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        Map<String, String> q = query(ex.getRequestURI().getRawQuery());

        // ---- projects ----
        if (path.equals("/api/projects")) {
            if (method.equals("GET")) { send(ex, 200, projectList()); return; }
            if (method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 201, project(service.createProject(Json.str(body, "name"))));
                return;
            }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        if (path.matches("/api/projects/\\d+")) {
            long id = Long.parseLong(path.substring("/api/projects/".length()));
            if (method.equals("GET")) { send(ex, 200, project(service.getProject(id))); return; }
            if (method.equals("PUT") || method.equals("PATCH")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 200, project(service.renameProject(id, Json.str(body, "name"))));
                return;
            }
            if (method.equals("DELETE")) {
                service.deleteProject(id);
                send(ex, 204, null);
                return;
            }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        if (path.matches("/api/projects/\\d+/issues")) {
            long pid = Long.parseLong(path.substring("/api/projects/".length(), path.length() - "/issues".length()));
            if (method.equals("GET")) { send(ex, 200, issueList(pid, q)); return; }
            if (method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 201, issue(service.createIssue(pid,
                        Json.str(body, "title"), Json.str(body, "description"), Json.str(body, "priority"))));
                return;
            }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        if (path.matches("/api/projects/\\d+/stats")) {
            long pid = Long.parseLong(path.substring("/api/projects/".length(), path.length() - "/stats".length()));
            if (method.equals("GET")) { send(ex, 200, service.projectStats(pid)); return; }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        // ---- issues ----
        if (path.matches("/api/issues/\\d+")) {
            long id = Long.parseLong(path.substring("/api/issues/".length()));
            if (method.equals("GET")) { send(ex, 200, issue(service.getIssue(id))); return; }
            if (method.equals("PUT") || method.equals("PATCH")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 200, issue(service.updateIssue(id,
                        Json.str(body, "title"), Json.str(body, "description"), Json.str(body, "priority"))));
                return;
            }
            if (method.equals("DELETE")) {
                service.deleteIssue(id);
                send(ex, 204, null);
                return;
            }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        if (path.matches("/api/issues/\\d+/status")) {
            long id = Long.parseLong(path.substring("/api/issues/".length(), path.length() - "/status".length()));
            if (method.equals("PUT") || method.equals("PATCH") || method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                String status = Json.str(body, "status");
                send(ex, 200, issue(service.changeStatus(id, status)));
                return;
            }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        // ---- comments ----
        if (path.matches("/api/issues/\\d+/comments")) {
            long iid = Long.parseLong(path.substring("/api/issues/".length(), path.length() - "/comments".length()));
            if (method.equals("GET")) {
                List<Map<String, Object>> out = new ArrayList<>();
                for (Comment c : service.listComments(iid)) out.add(comment(c));
                send(ex, 200, out);
                return;
            }
            if (method.equals("POST")) {
                Map<String, Object> body = readBody(ex);
                send(ex, 201, comment(service.addComment(iid, Json.str(body, "author"), Json.str(body, "body"))));
                return;
            }
            send(ex, 405, Map.of("error", "Method " + method + " not allowed"));
            return;
        }

        send(ex, 404, Map.of("error", "No such endpoint: " + method + " " + path));
    }

    // ---------- helpers ----------

    private Map<String, Object> projectList() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Project p : service.listProjects()) out.add(project(p));
        return Map.of("projects", out);
    }

    private Map<String, Object> issueList(long pid, Map<String, String> q) {
        Status status = q.containsKey("status") ? Status.parse(q.get("status")) : null;
        if (q.containsKey("status") && q.get("status") != null && !q.get("status").isBlank() && status == null)
            throw AppException.badRequest("Unknown status '" + q.get("status") + "'");
        Priority priority = q.containsKey("priority") ? Priority.parse(q.get("priority")) : null;
        if (q.containsKey("priority") && q.get("priority") != null && !q.get("priority").isBlank() && priority == null)
            throw AppException.badRequest("Unknown priority '" + q.get("priority") + "'");
        int limit = intParam(q, "limit", 50);
        int offset = intParam(q, "offset", 0);
        if (limit < 0 || offset < 0) throw AppException.badRequest("limit and offset must be >= 0");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Issue i : service.listIssues(pid, status, priority, q.get("q"), limit, offset))
            out.add(issue(i));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("issues", out);
        res.put("total", service.countIssues(pid, status, priority, q.get("q")));
        res.put("limit", limit);
        res.put("offset", offset);
        return res;
    }

    private static int intParam(Map<String, String> q, String key, int def) {
        String v = q.get(key);
        if (v == null || v.isBlank()) return def;
        try { return Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(key + " must be a number"); }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return m;
        for (String part : raw.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            String v = eq < 0 ? "" : part.substring(eq + 1);
            m.put(urlDecode(k), urlDecode(v));
        }
        return m;
    }

    static String urlDecode(String s) {
        return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private Map<String, Object> readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (text.isBlank()) throw AppException.badRequest("Request body is required");
            return Json.parseObject(text);
        }
    }

    private static Map<String, Object> project(Project p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        return m;
    }

    private static Map<String, Object> issue(Issue i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.getId());
        m.put("projectId", i.getProjectId());
        m.put("title", i.getTitle());
        m.put("description", i.getDescription());
        m.put("priority", i.getPriority().name().toLowerCase());
        m.put("status", i.getStatus().name().toLowerCase());
        m.put("createdAt", i.getCreatedAt() == null ? null : i.getCreatedAt().toString());
        return m;
    }

    private static Map<String, Object> comment(Comment c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("issueId", c.getIssueId());
        m.put("author", c.getAuthor());
        m.put("body", c.getBody());
        m.put("createdAt", c.getCreatedAt() == null ? null : c.getCreatedAt().toString());
        return m;
    }

    static void send(HttpExchange ex, int code, Object body) throws IOException {
        byte[] bytes = body == null ? new byte[0] : Json.write(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }
}
