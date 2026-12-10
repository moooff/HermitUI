package it.http;

import com.sun.net.httpserver.HttpExchange;
import it.model.Models.Comment;
import it.model.Models.Issue;
import it.model.Models.Project;
import it.service.Service;
import it.service.Service.ServiceException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Routes all /api requests to the service layer and renders JSON. */
public class ApiHandler {
    private final Service service;

    public ApiHandler(Service service) {
        this.service = service;
    }

    public void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod().toUpperCase();
        String path = ex.getRequestURI().getPath();
        Map<String, String> query = query(ex.getRequestURI().getRawQuery());

        try {
            String[] seg = path.substring("/api/".length()).split("/");
            if (seg.length == 0 || seg[0].isEmpty()) {
                send(ex, 404, err("Not found"));
                return;
            }
            String root = seg[0];
            if (root.equals("projects")) { handleProjects(ex, method, seg, query); return; }
            if (root.equals("issues")) { handleIssues(ex, method, seg, query); return; }
            send(ex, 404, err("Not found"));
        } catch (ServiceException e) {
            send(ex, e.status, err(e.getMessage()));
        } catch (Exception e) {
            send(ex, 500, err("Internal error: " + e));
        }
    }

    // ---------- projects ----------

    private void handleProjects(HttpExchange ex, String method, String[] seg,
                                Map<String, String> query) throws IOException, java.sql.SQLException {
        try {
            if (seg.length == 1) {
                if (method.equals("GET")) { sendList(ex, service.listProjects(), "projects"); return; }
                if (method.equals("POST")) {
                    Map<String, Object> b = body(ex);
                    send(ex, 201, projectJson(service.createProject(asString(b.get("name")))));
                    return;
                }
            }
            long id = id(seg, 1);
            if (seg.length == 2) {
                if (method.equals("GET")) { send(ex, 200, projectJson(service.getProject(id))); return; }
                if (method.equals("PUT")) {
                    Map<String, Object> b = body(ex);
                    send(ex, 200, projectJson(service.renameProject(id, asString(b.get("name")))));
                    return;
                }
                if (method.equals("DELETE")) { service.deleteProject(id); send(ex, 200, err("deleted")); return; }
            }
            if (seg.length == 3 && seg[2].equals("stats") && method.equals("GET")) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("project_id", id);
                out.putAll(service.projectStats(id));
                send(ex, 200, Json.stringify(out));
                return;
            }
            if (seg.length == 3 && seg[2].equals("issues")) {
                if (method.equals("GET")) {
                    Service.Page<Issue> page = service.listIssues(id,
                            query.get("status"), query.get("priority"), query.get("q"),
                            intOr(query.get("limit"), 50), intOr(query.get("offset"), 0));
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"issues\":[");
                    boolean first = true;
                    for (Issue i : page.items) {
                        if (!first) sb.append(',');
                        first = false;
                        sb.append(issueJson(i));
                    }
                    sb.append("],\"total\":").append(page.total).append('}');
                    send(ex, 200, sb.toString());
                    return;
                }
                if (method.equals("POST")) {
                    Map<String, Object> b = body(ex);
                    send(ex, 201, issueJson(service.createIssue(id,
                            asString(b.get("title")), asString(b.get("description")),
                            asString(b.get("priority")))));
                    return;
                }
            }
            send(ex, 404, err("Not found"));
        } catch (ServiceException e) {
            send(ex, e.status, err(e.getMessage()));
        }
    }

    // ---------- issues ----------

    private void handleIssues(HttpExchange ex, String method, String[] seg,
                              Map<String, String> query) throws IOException, java.sql.SQLException {
        try {
            long id = id(seg, 1);
            if (seg.length == 2) {
                if (method.equals("GET")) { send(ex, 200, issueJson(service.getIssue(id))); return; }
                if (method.equals("PUT")) {
                    Map<String, Object> b = body(ex);
                    send(ex, 200, issueJson(service.updateIssue(id,
                            asString(b.get("title")), asString(b.get("description")),
                            asString(b.get("priority")))));
                    return;
                }
                if (method.equals("DELETE")) { service.deleteIssue(id); send(ex, 200, err("deleted")); return; }
            }
            if (seg.length == 3 && seg[2].equals("status")) {
                if (method.equals("PATCH") || method.equals("PUT")) {
                    Map<String, Object> b = body(ex);
                    send(ex, 200, issueJson(service.changeStatus(id, asString(b.get("status")))));
                    return;
                }
            }
            if (seg.length == 3 && seg[2].equals("comments")) {
                if (method.equals("GET")) {
                    List<Comment> cs = service.listComments(id);
                    sendList(ex, cs, "comments");
                    return;
                }
                if (method.equals("POST")) {
                    Map<String, Object> b = body(ex);
                    send(ex, 201, commentJson(service.addComment(id, asString(b.get("body")))));
                    return;
                }
            }
            send(ex, 404, err("Not found"));
        } catch (ServiceException e) {
            send(ex, e.status, err(e.getMessage()));
        }
    }

    // ---------- helpers ----------

    private static String projectJson(Project p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id);
        m.put("name", p.name);
        m.put("created_at", p.createdAt.toString());
        return Json.stringify(m);
    }

    private static String issueJson(Issue i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id);
        m.put("project_id", i.projectId);
        m.put("title", i.title);
        m.put("description", i.description);
        m.put("priority", i.priority);
        m.put("status", i.status);
        m.put("created_at", i.createdAt.toString());
        m.put("updated_at", i.updatedAt.toString());
        return Json.stringify(m);
    }

    private static String commentJson(Comment c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id);
        m.put("issue_id", c.issueId);
        m.put("body", c.body);
        m.put("created_at", c.createdAt.toString());
        return Json.stringify(m);
    }

    @SuppressWarnings("unchecked")
    private static void sendList(HttpExchange ex, Object items, String key) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"").append(key).append("\":[");
        if (items instanceof List<?> list) {
            boolean first = true;
            for (Object o : list) {
                if (!first) sb.append(',');
                first = false;
                if (o instanceof Project p) sb.append(projectJson(p));
                else if (o instanceof Issue i) sb.append(issueJson(i));
                else if (o instanceof Comment c) sb.append(commentJson(c));
            }
        }
        sb.append("]}");
        send(ex, 200, sb.toString());
    }

    private static void send(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String err(String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        return Json.stringify(m);
    }

    private static Map<String, Object> body(HttpExchange ex) throws IOException {
        if (ex.getRequestBody().available() == 0) return new LinkedHashMap<>();
        String s;
        try (InputStream in = ex.getRequestBody()) {
            s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (s.isBlank()) return new LinkedHashMap<>();
        Object v = Json.parse(s);
        if (!(v instanceof Map)) throw new ServiceException(400, "Request body must be a JSON object");
        return (Map<String, Object>) v;
    }

    private static String asString(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long id(String[] seg, int idx) {
        try {
            return Long.parseLong(URLDecoder.decode(seg[idx], StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new ServiceException(400, "Invalid id");
        }
    }

    private static int intOr(String s, int def) {
        if (s == null) return def;
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return def; }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) m.put(URLDecoder.decode(pair, StandardCharsets.UTF_8), "");
            else m.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                      URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return m;
    }
}
