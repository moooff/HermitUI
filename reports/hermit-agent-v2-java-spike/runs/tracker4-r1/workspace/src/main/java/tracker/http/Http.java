package tracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import tracker.model.Comment;
import tracker.model.Issue;
import tracker.model.Project;
import tracker.service.ServiceException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Shared plumbing: request parsing, JSON responses, error mapping. */
public final class Http {
    private Http() {}

    public static final class Ctx {
        public final String method;
        public final String path;
        public final Map<String, String> query;
        public final String body;

        Ctx(String method, String path, Map<String, String> query, String body) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.body = body;
        }

        public Map<String, Object> jsonBody() {
            if (body == null || body.isBlank()) return Map.of();
            return Json.decodeObject(body);
        }

        public String q(String name) { return query.get(name); }

        public int qInt(String name, int def) {
            String v = query.get(name);
            if (v == null || v.isBlank()) return def;
            try { return Integer.parseInt(v); } catch (NumberFormatException e) { return def; }
        }
    }

    public static Ctx parse(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());
        byte[] in = ex.getRequestBody().readAllBytes();
        String body = new String(in, StandardCharsets.UTF_8);
        return new Ctx(ex.getRequestMethod(), path, query, body);
    }

    public static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            out.put(decode(k), decode(v));
        }
        return out;
    }

    private static String decode(String s) {
        try { return URLDecoder.decode(s, StandardCharsets.UTF_8); }
        catch (IllegalArgumentException e) { return s; }
    }

    public static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.encode(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    public static void sendError(HttpExchange ex, int status, String message) throws IOException {
        sendJson(ex, status, Map.of("error", message));
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** Run a handler, mapping ServiceException and bad input to the right status. */
    public static void guard(HttpExchange ex, ThrowingRunnable work) {
        try {
            work.run();
        } catch (ServiceException e) {
            reply(ex, e.status, e.getMessage());
        } catch (IllegalArgumentException e) {
            reply(ex, 400, "bad request: " + e.getMessage());
        } catch (Exception e) {
            reply(ex, 500, "internal error: " + e.getMessage());
        }
    }

    private static void reply(HttpExchange ex, int status, String message) {
        try {
            sendError(ex, status, message);
        } catch (IOException ignored) {
            // connection already gone
        }
    }

    // ---------- model -> JSON ----------

    public static Map<String, Object> projectJson(Project p) {
        return Map.of(
                "id", p.id,
                "name", p.name,
                "created_at", p.createdAt);
    }

    public static Map<String, Object> issueJson(Issue i) {
        return Map.of(
                "id", i.id,
                "project_id", i.projectId,
                "title", i.title,
                "description", i.description,
                "priority", i.priority,
                "status", i.status,
                "created_at", i.createdAt);
    }

    public static Map<String, Object> commentJson(Comment c) {
        return Map.of(
                "id", c.id,
                "issue_id", c.issueId,
                "body", c.body,
                "created_at", c.createdAt);
    }

    public static <T> List<Map<String, Object>> listJson(List<T> items,
                                                         java.util.function.Function<T, Map<String, Object>> f) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (T o : items) out.add(f.apply(o));
        return out;
    }

    /** Convenience: read a string field from a decoded JSON body (default if absent). */
    public static String asString(Object v, String def) {
        return v instanceof String s ? s : def;
    }
}
