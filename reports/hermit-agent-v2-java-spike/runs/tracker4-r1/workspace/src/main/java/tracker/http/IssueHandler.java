package tracker.http;

import com.sun.net.httpserver.HttpExchange;
import tracker.model.Issue;
import tracker.service.IssueService;
import tracker.repository.IssueRepository;

import java.util.List;
import java.util.Map;

/**
 * /api/projects/{pid}/issues            GET (list, filters, paging), POST (create)
 * /api/issues/{id}                      GET, PATCH (update), DELETE
 * /api/issues/{id}/status               PATCH (change status)
 */
public class IssueHandler implements com.sun.net.httpserver.HttpHandler {
    private final IssueService issues;
    private final IssueRepository issueRepo;

    public IssueHandler(IssueService issues, IssueRepository issueRepo) {
        this.issues = issues;
        this.issueRepo = issueRepo;
    }

    @Override
    public void handle(HttpExchange ex) {
        Http.guard(ex, () -> {
            Http.Ctx ctx = Http.parse(ex);
            String path = ctx.path;
            String method = ctx.method;

            // /api/projects/{pid}/issues
            if (path.matches("/api/projects/\\d+/issues")) {
                long pid = Long.parseLong(path.split("/")[3]);
                if (method.equals("GET")) {
                    List<Issue> items = issues.list(
                            pid,
                            ctx.q("status"),
                            ctx.q("priority"),
                            ctx.q("q"),
                            Math.max(1, ctx.qInt("limit", 50)),
                            Math.max(0, ctx.qInt("offset", 0)));
                    Http.sendJson(ex, 200, Http.listJson(items, i -> Http.issueJson(i)));
                    return;
                }
                if (method.equals("POST")) {
                    Map<String, Object> body = ctx.jsonBody();
                    Issue i = issues.create(pid,
                            Http.asString(body.get("title"), ""),
                            Http.asString(body.get("description"), ""),
                            Http.asString(body.get("priority"), ""),
                            System.currentTimeMillis());
                    Http.sendJson(ex, 201, Http.issueJson(i));
                    return;
                }
                Http.sendError(ex, 405, "method not allowed");
                return;
            }

            // /api/issues/{id}/status (checked before the plain {id} routes)
            if (path.matches("/api/issues/\\d+/status")) {
                long id = Long.parseLong(path.split("/")[3]);
                if (method.equals("PATCH")) {
                    Map<String, Object> body = ctx.jsonBody();
                    Issue i = issues.changeStatus(id, Http.asString(body.get("status"), ""));
                    Http.sendJson(ex, 200, Http.issueJson(i));
                } else {
                    Http.sendError(ex, 405, "method not allowed");
                }
                return;
            }

            // /api/issues/{id}
            if (path.matches("/api/issues/\\d+")) {
                long id = Long.parseLong(path.split("/")[3]);
                if (method.equals("GET")) {
                    Http.sendJson(ex, 200, Http.issueJson(issues.get(id)));
                } else if (method.equals("PATCH")) {
                    Map<String, Object> body = ctx.jsonBody();
                    Issue i = issues.update(id,
                            Http.asString(body.get("title"), ""),
                            Http.asString(body.get("description"), ""),
                            Http.asString(body.get("priority"), ""));
                    Http.sendJson(ex, 200, Http.issueJson(i));
                } else if (method.equals("DELETE")) {
                    issues.delete(id);
                    Http.sendJson(ex, 200, Map.of("deleted", id));
                } else {
                    Http.sendError(ex, 405, "method not allowed");
                }
                return;
            }

            Http.sendError(ex, 404, "not found");
        });
    }
}
