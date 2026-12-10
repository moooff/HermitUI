package shop.http;

import com.sun.net.httpserver.HttpExchange;
import shop.model.User;

import java.io.IOException;
import java.util.Map;

public class AuthHandler {
    private final App app;

    public AuthHandler(App app) { this.app = app; }

    public void login(HttpExchange ex) throws IOException {
        Object o;
        try { o = Json.parse(app.readBody(ex)); }
        catch (RuntimeException e) { app.sendError(ex, 400, "body must be JSON"); return; }
        String username = Json.str(o, "username");
        String password = Json.str(o, "password");
        if (username == null || password == null) { app.sendError(ex, 400, "username and password are required"); return; }
        String token;
        try {
            token = app.auth.login(username, password);
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage()); return;
        }
        User u = app.sessions.get(token);
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("token", token);
        Map<String, Object> user = new java.util.LinkedHashMap<>();
        user.put("id", u.id);
        user.put("username", u.username);
        user.put("role", u.role);
        out.put("user", user);
        app.sendJson(ex, 200, out);
    }

    public void logout(HttpExchange ex) throws IOException {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (h == null || !h.startsWith("Bearer ")) { app.sendError(ex, 401, "authentication required"); return; }
        String token = h.substring(7).trim();
        if (app.sessions.get(token) == null) { app.sendError(ex, 401, "authentication required"); return; }
        app.auth.logout(token);
        app.sendJson(ex, 200, Map.of("ok", true));
    }
}
