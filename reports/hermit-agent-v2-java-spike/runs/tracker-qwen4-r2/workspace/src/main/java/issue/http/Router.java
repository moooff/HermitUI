package issue.http;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;

import issue.model.ApiError;

/**
 * Routes {@code /api/...} requests to {@link ApiHandler} methods and serves the static frontend.
 *
 * <p>Matching is done by hand: path segments are compared against the fixed prefixes and numeric
 * ids, so no regular expressions or frameworks are needed. Unknown API paths answer 404 with a JSON
 * error; anything else falls through to the static files, and a missing file answers the SPA shell
 * (or 404 when there is no frontend in the jar).</p>
 */
public class Router {

    /**
     * One route: HTTP method, a path pattern such as {@code /api/projects/{id}/issues}, the status
     * for a successful result, and whether a null result means "no content" (204) or "deleted" (200).
     */
    public record Route(String method, String pattern, int successStatus, boolean noContent, Work work) {
    }

    /** A route handler; {@code params} holds the path variables. */
    public interface Work {
        Object run(HttpExchange ex, Map<String, String> params) throws Exception;
    }

    private final List<Route> routes = new ArrayList<>();
    private final ApiHandler api;
    private final Path staticRoot;
    private final byte[] indexHtml;

    public Router(ApiHandler api, Path staticRoot) {
        this.api = api;
        this.staticRoot = staticRoot;
        this.indexHtml = readStatic(staticRoot.resolve("index.html"));
        register();
    }

    private byte[] readStatic(Path file) {
        return readStatic(file.getFileName().toString());
    }

    /** Reads a static file from the folder first, then from inside the jar. */
    private byte[] readStatic(String name) {
        try {
            Path file = staticRoot.resolve(name);
            if (Files.isRegularFile(file)) {
                return Files.readAllBytes(file);
            }
            var res = Router.class.getClassLoader().getResourceAsStream("static/" + name);
            if (res != null) {
                try (res) {
                    return res.readAllBytes();
                }
            }
        } catch (IOException e) {
            System.err.println("could not read static file " + name + ": " + e.getMessage());
        }
        return null;
    }

    private void register() {
        // projects
        route("GET", "/api/projects", 200, false, (ex, p) -> api.listProjects(ex));
        route("POST", "/api/projects", 201, false, (ex, p) -> api.createProject(ex));
        route("GET", "/api/projects/{id}", 200, false, (ex, p) -> api.getProject(ex, id(p, "id")));
        route("PUT", "/api/projects/{id}", 200, false, (ex, p) -> api.renameProject(ex, id(p, "id")));
        route("DELETE", "/api/projects/{id}", 204, false, (ex, p) -> api.deleteProject(ex, id(p, "id")));
        route("GET", "/api/projects/{id}/stats", 200, false, (ex, p) -> api.projectStats(ex, id(p, "id")));
        route("GET", "/api/projects/{id}/issues", 200, false, (ex, p) -> api.listIssues(ex, id(p, "id")));
        route("POST", "/api/projects/{id}/issues", 201, false, (ex, p) -> api.createIssue(ex, id(p, "id")));
        // issues
        route("GET", "/api/issues/{id}", 200, false, (ex, p) -> api.getIssue(ex, id(p, "id")));
        route("PUT", "/api/issues/{id}", 200, false, (ex, p) -> api.updateIssue(ex, id(p, "id")));
        route("DELETE", "/api/issues/{id}", 204, false, (ex, p) -> api.deleteIssue(ex, id(p, "id")));
        route("PATCH", "/api/issues/{id}/status", 200, false, (ex, p) -> api.changeIssueStatus(ex, id(p, "id")));
        // comments
        route("GET", "/api/issues/{id}/comments", 200, false, (ex, p) -> api.listComments(ex, id(p, "id")));
        route("POST", "/api/issues/{id}/comments", 201, false, (ex, p) -> api.addComment(ex, id(p, "id")));
        route("DELETE", "/api/comments/{id}", 204, false, (ex, p) -> api.deleteComment(ex, id(p, "id")));
        // meta
        route("GET", "/api/health", 200, false, (ex, p) -> Resp.of("status", "ok"));
    }

    private void route(String method, String pattern, int successStatus, boolean noContent, Work work) {
        routes.add(new Route(method, pattern, successStatus, noContent, work));
    }

    /** Handles one request. Never throws: errors are answered as JSON. */
    public void handle(HttpExchange ex) throws IOException {
        String path = normalise(ex.getRequestURI().getPath());
        String method = ex.getRequestMethod().toUpperCase();
        try {
            for (Route route : routes) {
                Map<String, String> params = match(route.pattern(), path);
                if (params == null) {
                    continue;
                }
                if (!route.method().equals(method)) {
                    continue;
                }
                Http.handle(ex, route.successStatus(), route.noContent(), () -> route.work().run(ex, params));
                return;
            }
            if (path.startsWith("/api/")) {
                boolean pathExists = routes.stream()
                        .anyMatch(r -> match(r.pattern(), path) != null);
                if (pathExists) {
                    Http.json(ex, 405, Resp.error(405, "method_not_allowed",
                            method + " is not allowed on " + path));
                } else {
                    Http.json(ex, 404, Resp.error(404, "not_found", "no such endpoint: " + method + " " + path));
                }
                return;
            }
            serveStatic(ex, path);
        } catch (Exception e) {
            e.printStackTrace();
            Http.json(ex, 500, Resp.error(500, "internal_error", "unexpected server error"));
        }
    }

    /** @return the path variables, or {@code null} when the path does not match the pattern. */
    static Map<String, String> match(String pattern, String path) {
        String[] p = split(pattern);
        String[] q = split(path);
        if (p.length != q.length) {
            return null;
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < p.length; i++) {
            if (p[i].startsWith("{") && p[i].endsWith("}")) {
                params.put(p[i].substring(1, p[i].length() - 1), q[i]);
            } else if (!p[i].equals(q[i])) {
                return null;
            }
        }
        return params;
    }

    private static String[] split(String path) {
        List<String> out = new ArrayList<>();
        for (String part : path.split("/")) {
            if (!part.isEmpty()) {
                out.add(part);
            }
        }
        return out.toArray(new String[0]);
    }

    private static long id(Map<String, String> params, String name) {
        String raw = params.get(name);
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw ApiError.badRequest("invalid_id", "\"" + raw + "\" is not a valid id");
        }
    }

    /** Strips the trailing slash and collapses repeated slashes. */
    private static String normalise(String path) {
        String cleaned = path.replaceAll("/+", "/");
        if (cleaned.length() > 1 && cleaned.endsWith("/")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned.isEmpty() ? "/" : cleaned;
    }

    // ------------------------------------------------------------------ static files

    private void serveStatic(HttpExchange ex, String path) throws IOException {
        if (path.equals("/")) {
            send(ex, 200, "text/html; charset=utf-8", indexHtml);
            return;
        }
        String relative = path.substring(1);
        // never allow traversal outside the web root
        if (relative.contains("..") || relative.startsWith("/")) {
            Http.json(ex, 400, Resp.error(400, "bad_path", "invalid path"));
            return;
        }
        byte[] bytes = readStatic(relative);
        if (bytes == null) {
            // only the app shell itself (/) falls back to index.html; every other missing
            // path is a real 404 so clients can tell a typo from a page
            Http.json(ex, 404, Resp.error(404, "not_found", "no such file: " + path));
            return;
        }
        send(ex, 200, contentType(relative), bytes);
    }

    private static String contentType(String name) {
        if (name.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (name.endsWith(".js")) {
            return "text/javascript; charset=utf-8";
        }
        if (name.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (name.endsWith(".json")) {
            return "application/json; charset=utf-8";
        }
        if (name.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (name.endsWith(".png") || name.endsWith(".ico")) {
            return "image/png";
        }
        if (name.endsWith(".map")) {
            return "application/json; charset=utf-8";
        }
        return "application/octet-stream";
    }

    private static void send(HttpExchange ex, int status, String type, byte[] bytes) throws IOException {
        if (bytes == null) {
            Http.json(ex, 404, Resp.error(404, "not_found", "frontend is not installed"));
            return;
        }
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
