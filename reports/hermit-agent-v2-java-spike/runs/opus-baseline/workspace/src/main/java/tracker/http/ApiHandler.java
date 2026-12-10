package tracker.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import tracker.service.ConflictException;
import tracker.service.NotFoundException;
import tracker.service.TrackerService;
import tracker.service.ValidationException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The REST API under /api. Routes, by path shape:
 * <pre>
 *   /api/projects                       GET list, POST create
 *   /api/projects/{id}                  GET, PUT/PATCH rename, DELETE
 *   /api/projects/{id}/issues           GET list (?status ?priority ?q ?limit ?offset), POST create
 *   /api/projects/{id}/stats            GET counts per status
 *   /api/issues/{id}                    GET, PUT/PATCH update, DELETE
 *   /api/issues/{id}/status             PUT/PATCH/POST change status
 *   /api/issues/{id}/comments           GET list, POST add
 * </pre>
 */
public class ApiHandler implements HttpHandler {
    private final TrackerService service;

    public ApiHandler(TrackerService service) { this.service = service; }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        long t0 = System.nanoTime();
        int status;
        try {
            Response r = route(ex);
            status = r.status;
            send(ex, r.status, r.body);
        } catch (HttpError e) {
            status = e.status;
            send(ex, e.status, Map.of("error", e.getMessage()));
        } catch (ValidationException e) {
            status = 400;
            send(ex, 400, Map.of("error", e.getMessage()));
        } catch (NotFoundException e) {
            status = 404;
            send(ex, 404, Map.of("error", e.getMessage()));
        } catch (ConflictException e) {
            status = 409;
            send(ex, 409, Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            status = 500;
            System.err.println("error on " + ex.getRequestMethod() + " " + ex.getRequestURI() + ": " + e);
            send(ex, 500, Map.of("error", "internal error"));
        }
        System.out.printf("%s %s %d %.1fms%n", ex.getRequestMethod(), ex.getRequestURI(), status,
                (System.nanoTime() - t0) / 1e6);
    }

    private record Response(int status, Object body) { }

    private static Response ok(Object body) { return new Response(200, body); }

    private Response route(HttpExchange ex) {
        String path = ex.getRequestURI().getPath();
        if (path.endsWith("/") && path.length() > 1) path = path.substring(0, path.length() - 1);
        String[] p = path.substring(1).split("/");          // "api", ...
        String[] parts = java.util.Arrays.copyOfRange(p, 1, p.length);
        Request rq = new Request(ex, parts);
        String m = ex.getRequestMethod();
        String shape = shape(parts);

        switch (shape) {
            case "projects" -> {
                if (m.equals("GET")) return ok(Views.projects(service.listProjects()));
                if (m.equals("POST")) return new Response(201, Views.project(service.createProject(rq.field("name"))));
                throw notAllowed("GET, POST");
            }
            case "projects/#" -> {
                long id = rq.id(1);
                if (m.equals("GET")) return ok(Views.project(service.getProject(id)));
                if (m.equals("PUT") || m.equals("PATCH")) return ok(Views.project(service.renameProject(id, rq.field("name"))));
                if (m.equals("DELETE")) { service.deleteProject(id); return new Response(204, null); }
                throw notAllowed("GET, PUT, PATCH, DELETE");
            }
            case "projects/#/issues" -> {
                long id = rq.id(1);
                if (m.equals("GET")) {
                    return ok(Views.issues(service.listIssues(id, rq.query("status"), rq.query("priority"),
                            rq.query("q"), rq.query("limit"), rq.query("offset"))));
                }
                if (m.equals("POST")) {
                    return new Response(201, Views.issue(service.createIssue(id, rq.field("title"),
                            rq.field("description"), rq.field("priority"))));
                }
                throw notAllowed("GET, POST");
            }
            case "projects/#/stats" -> {
                if (m.equals("GET")) return ok(Views.stats(service.stats(rq.id(1))));
                throw notAllowed("GET");
            }
            case "issues/#" -> {
                long id = rq.id(1);
                if (m.equals("GET")) return ok(Views.issue(service.getIssue(id)));
                if (m.equals("PUT") || m.equals("PATCH")) {
                    if (rq.field("status") != null) {
                        throw new HttpError(400, "change the status with PATCH /api/issues/" + id + "/status");
                    }
                    return ok(Views.issue(service.updateIssue(id, rq.field("title"), rq.field("description"),
                            rq.field("priority"))));
                }
                if (m.equals("DELETE")) { service.deleteIssue(id); return new Response(204, null); }
                throw notAllowed("GET, PUT, PATCH, DELETE");
            }
            case "issues/#/status" -> {
                long id = rq.id(1);
                if (m.equals("PUT") || m.equals("PATCH") || m.equals("POST")) {
                    return ok(Views.issue(service.moveIssue(id, rq.field("status"))));
                }
                throw notAllowed("PUT, PATCH, POST");
            }
            case "issues/#/comments" -> {
                long id = rq.id(1);
                if (m.equals("GET")) return ok(Views.comments(service.listComments(id)));
                if (m.equals("POST")) return new Response(201, Views.comment(service.addComment(id, rq.field("body"))));
                throw notAllowed("GET, POST");
            }
            default -> throw new HttpError(404, "no such endpoint: " + ex.getRequestMethod() + " " + path);
        }
    }

    /** "projects/12/issues" -> "projects/#/issues": the route without its ids. */
    private static String shape(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < parts.length; k++) {
            if (k > 0) sb.append('/');
            sb.append(k == 1 ? "#" : parts[k]);
        }
        return sb.toString();
    }

    private static HttpError notAllowed(String allowed) {
        return new HttpError(405, "method not allowed here; use " + allowed);
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        if (body == null) {
            ex.sendResponseHeaders(status, -1);
            ex.close();
            return;
        }
        byte[] bytes = Json.write(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
