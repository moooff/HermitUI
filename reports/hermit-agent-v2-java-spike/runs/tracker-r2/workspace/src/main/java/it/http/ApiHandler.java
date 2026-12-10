package it.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import it.service.Service;
import it.service.ServiceException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Routes REST requests to the service layer and renders JSON. */
public class ApiHandler implements HttpHandler {

    private final Service service;

    public ApiHandler(Service service) {
        this.service = service;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod().toUpperCase();
        String[] seg = path.replaceAll("^/+", "").split("/");

        if (seg.length >= 2 && "api".equals(seg[0])) {
            String rest = String.join("/", List.of(seg).subList(1, seg.length));
            dispatch(method, rest, ex);
        } else {
            sendJson(ex, 404, err("not found"));
        }
        } catch (ServiceException e) {
            sendJson(ex, e.status(), err(e.getMessage()));
        } catch (IllegalArgumentException e) {
            sendJson(ex, 400, err(e.getMessage()));
        } catch (Exception e) {
            sendJson(ex, 500, err("internal error: " + e));
        }
    }

    private void dispatch(String method, String rest, HttpExchange ex) throws Exception {
        String[] parts = rest.split("/");
        if (parts.length == 0 || parts[0].isEmpty()) {
            sendJson(ex, 404, err("not found"));
            return;
        }

        // ---- projects ----
        if ("projects".equals(parts[0])) {
            if (parts.length == 1) {
                if ("GET".equals(method)) {
                    sendJson(ex, 200, service.listProjects().stream().map(it.model.Project::toMap).toList());
                } else if ("POST".equals(method)) {
                    Map<String, Object> body = body(ex);
                    sendJson(ex, 201, service.createProject(str(body.get("name"))).toMap());
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            long id = id(parts[1]);
            if (parts.length == 2) {
                if ("GET".equals(method)) {
                    sendJson(ex, 200, or404(service.getProject(id), "project not found: " + id).toMap());
                } else if ("PUT".equals(method)) {
                    Map<String, Object> body = body(ex);
                    sendJson(ex, 200, service.renameProject(id, str(body.get("name"))).toMap());
                } else if ("DELETE".equals(method)) {
                    service.deleteProject(id);
                    sendJson(ex, 200, Map.of("deleted", id));
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            if ("stats".equals(parts[2]) && parts.length == 3) {
                if ("GET".equals(method)) {
                    sendJson(ex, 200, service.projectStats(id));
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            if ("issues".equals(parts[2]) && parts.length == 3) {
                if ("GET".equals(method)) {
                    Map<String, String> q = query(ex);
                    int limit = intParam(q.get("limit"), 50);
                    int offset = intParam(q.get("offset"), 0);
                    sendJson(ex, 200, service.listIssues(id, q.get("status"), q.get("priority"),
                            q.get("q"), limit, offset).stream().map(it.model.Issue::toMap).toList());
                } else if ("POST".equals(method)) {
                    Map<String, Object> body = body(ex);
                    sendJson(ex, 201, service.createIssue(id, str(body.get("title")),
                            str(body.get("description")), str(body.get("priority"))).toMap());
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            sendJson(ex, 404, err("not found"));
            return;
        }

        // ---- issues ----
        if ("issues".equals(parts[0]) && parts.length >= 2) {
            long id = id(parts[1]);
            if (parts.length == 2) {
                if ("GET".equals(method)) {
                    sendJson(ex, 200, or404(service.getIssue(id), "issue not found: " + id).toMap());
                } else if ("PUT".equals(method)) {
                    Map<String, Object> body = body(ex);
                    sendJson(ex, 200, service.updateIssue(id, str(body.get("title")),
                            str(body.get("description")), str(body.get("priority"))).toMap());
                } else if ("DELETE".equals(method)) {
                    service.deleteIssue(id);
                    sendJson(ex, 200, Map.of("deleted", id));
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            if ("status".equals(parts[2]) && parts.length == 3) {
                if ("PATCH".equals(method) || "POST".equals(method)) {
                    Map<String, Object> body = body(ex);
                    sendJson(ex, 200, service.changeStatus(id, str(body.get("status"))).toMap());
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            if ("comments".equals(parts[2]) && parts.length == 3) {
                if ("GET".equals(method)) {
                    sendJson(ex, 200, service.listComments(id).stream().map(it.model.Comment::toMap).toList());
                } else if ("POST".equals(method)) {
                    Map<String, Object> body = body(ex);
                    sendJson(ex, 201, service.addComment(id, str(body.get("body"))).toMap());
                } else {
                    sendJson(ex, 405, err("method not allowed"));
                }
                return;
            }
            sendJson(ex, 404, err("not found"));
            return;
        }

        sendJson(ex, 404, err("not found"));
    }

    // ---------- helpers ----------

    private static <T> T or404(java.util.Optional<T> v, String message) throws Exception {
        return v.orElseThrow(() -> new ServiceException(404, message));
    }

    private static Map<String, Object> err(String message) {
        return Map.of("error", message);
    }

    private static void sendJson(HttpExchange ex, int status, Object value) throws IOException {
        byte[] bytes = Json.write(value).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static Map<String, Object> body(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (text.isBlank()) return new LinkedHashMap<>();
            return Json.parseObject(text);
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long id(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new ServiceException(400, "invalid id: " + s);
        }
    }

    private static int intParam(String v, int def) {
        if (v == null || v.isEmpty()) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new ServiceException(400, "invalid number: " + v);
        }
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> out = new LinkedHashMap<>();
        String q = ex.getRequestURI().getRawQuery();
        if (q == null || q.isEmpty()) return out;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                out.put(decode(pair), "");
            } else {
                out.put(decode(pair.substring(0, eq)), decode(pair.substring(eq + 1)));
            }
        }
        return out;
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }
}
