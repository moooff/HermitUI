package shop.http;

import com.sun.net.httpserver.HttpExchange;
import shop.model.User;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public class UserHandler {
    private final App app;

    public UserHandler(App app) { this.app = app; }

    public void list(HttpExchange ex) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        app.sendJson(ex, 200, Map.of("items", app.users.list().stream().map(UserHandler::toMap).toList()));
    }

    public void create(HttpExchange ex) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        String username = Json.str(o, "username");
        String password = Json.str(o, "password");
        String role = Json.str(o, "role");
        if (username == null || password == null || role == null) {
            app.sendError(ex, 400, "username, password and role are required");
            return;
        }
        try {
            app.sendJson(ex, 201, toMap(app.users.create(username, password, role)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void changeRole(HttpExchange ex, long id) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        String role = Json.str(o, "role");
        if (role == null) { app.sendError(ex, 400, "role is required"); return; }
        try {
            app.sendJson(ex, 200, toMap(app.users.changeRole(id, role)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void delete(HttpExchange ex, long id) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        try {
            app.users.delete(id);
            app.sendJson(ex, 200, Map.of("ok", true));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    private Object body(HttpExchange ex) throws IOException {
        try {
            return Json.parse(app.readBody(ex));
        } catch (RuntimeException e) {
            app.sendError(ex, 400, "body must be JSON");
            return null;
        }
    }

    private User requireAdmin(HttpExchange ex) throws IOException {
        User u = app.bearerUser(ex);
        if (u == null) { app.sendError(ex, 401, "authentication required"); return null; }
        if (!"admin".equals(u.role)) { app.sendError(ex, 403, "admin role required"); return null; }
        return u;
    }

    public static Map<String, Object> toMap(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id);
        m.put("username", u.username);
        m.put("role", u.role);
        return m;
    }
}
