package shop.http;

import com.sun.net.httpserver.HttpExchange;
import shop.service.AuthService;
import shop.service.OrderService;
import shop.service.ProductService;
import shop.service.UserService;
import shop.auth.SessionManager;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Shared state and helpers for all handlers. */
public class App {
    public final SessionManager sessions;
    public final AuthService auth;
    public final ProductService products;
    public final OrderService orders;
    public final UserService users;

    public App(SessionManager sessions, AuthService auth, ProductService products, OrderService orders, UserService users) {
        this.sessions = sessions;
        this.auth = auth;
        this.products = products;
        this.orders = orders;
        this.users = users;
    }

    public void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        ex.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
        if (b.length > 0) try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    public void sendJson(HttpExchange ex, int status, Object obj) throws IOException {
        send(ex, status, "application/json", Json.write(obj));
    }

    public void sendError(HttpExchange ex, int status, String message) throws IOException {
        Map<String, Object> m = new HashMap<>();
        m.put("error", message);
        sendJson(ex, status, m);
    }

    public String readBody(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    public Map<String, String> query(HttpExchange ex) {
        Map<String, String> out = new HashMap<>();
        String q = ex.getRequestURI().getRawQuery();
        if (q == null || q.isEmpty()) return out;
        for (String pair : q.split("&")) {
            int i = pair.indexOf('=');
            if (i < 0) out.put(URLDecoder.decode(pair, StandardCharsets.UTF_8), "");
            else out.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    /** Returns the user for the Bearer token, or null. */
    public shop.model.User bearerUser(HttpExchange ex) {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (h == null || !h.startsWith("Bearer ")) return null;
        return sessions.get(h.substring(7).trim());
    }
}
