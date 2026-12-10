package shop.http;

import com.sun.net.httpserver.HttpExchange;
import shop.model.Order;
import shop.model.OrderLine;
import shop.model.User;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public class OrderHandler {
    private final App app;

    public OrderHandler(App app) { this.app = app; }

    public void list(HttpExchange ex) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        Map<String, String> q = app.query(ex);
        try {
            var orders = app.orders.list(q.get("status"));
            app.sendJson(ex, 200, Map.of("items", orders.stream().map(OrderHandler::toMap).toList()));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void get(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        try {
            app.sendJson(ex, 200, toMap(app.orders.get(id)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void create(HttpExchange ex) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        String customer = Json.str(o, "customerName");
        if (customer == null) customer = Json.str(o, "customer_name");
        try {
            Order ord = app.orders.create(customer);
            app.sendJson(ex, 201, toMap(ord));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void delete(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        try {
            app.orders.delete(id);
            app.sendJson(ex, 200, Map.of("ok", true));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void addLine(HttpExchange ex, long orderId) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        Long productId = Json.lng(o, "productId", null);
        Long quantity = Json.lng(o, "quantity", null);
        Long price = Json.lng(o, "unitPriceCents", null);
        if (productId == null || quantity == null) {
            app.sendError(ex, 400, "productId and quantity are required");
            return;
        }
        try {
            OrderLine l = app.orders.addLine(orderId, productId, quantity, price);
            app.sendJson(ex, 201, toMap(app.orders.get(orderId)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void changeLine(HttpExchange ex, long orderId, long lineId) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        Long quantity = Json.lng(o, "quantity", null);
        Long price = Json.lng(o, "unitPriceCents", null);
        if (quantity == null && price == null) {
            app.sendError(ex, 400, "quantity and/or unitPriceCents are required");
            return;
        }
        try {
            app.orders.changeLine(orderId, lineId, quantity == null ? 1 : quantity, price);
            app.sendJson(ex, 200, toMap(app.orders.get(orderId)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void removeLine(HttpExchange ex, long orderId, long lineId) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        try {
            app.orders.removeLine(orderId, lineId);
            app.sendJson(ex, 200, toMap(app.orders.get(orderId)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void place(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        transition(ex, id, "place");
    }

    public void ship(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        transition(ex, id, "ship");
    }

    public void cancel(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        transition(ex, id, "cancel");
    }

    public void transition(HttpExchange ex, long id, String action) throws IOException {
        try {
            Order o = switch (action) {
                case "place" -> app.orders.place(id);
                case "ship" -> app.orders.ship(id);
                case "cancel" -> app.orders.cancel(id);
                default -> null;
            };
            app.sendJson(ex, 200, toMap(o));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    // ---------- helpers ----------

    private Object body(HttpExchange ex) throws IOException {
        try {
            return Json.parse(app.readBody(ex));
        } catch (RuntimeException e) {
            app.sendError(ex, 400, "body must be JSON");
            return null;
        }
    }

    private User requireUser(HttpExchange ex) throws IOException {
        User u = app.bearerUser(ex);
        if (u == null) app.sendError(ex, 401, "authentication required");
        return u;
    }

    public static Map<String, Object> toMap(Order o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.id);
        m.put("customerName", o.customerName);
        m.put("status", o.status);
        m.put("createdAt", o.createdAt);
        m.put("totalCents", o.totalCents());
        m.put("lines", o.lines == null ? java.util.List.of() : o.lines.stream().map(l -> {
            Map<String, Object> lm = new LinkedHashMap<>();
            lm.put("id", l.id);
            lm.put("productId", l.productId);
            lm.put("productSku", l.productSku);
            lm.put("productName", l.productName);
            lm.put("quantity", l.quantity);
            lm.put("unitPriceCents", l.unitPriceCents);
            return lm;
        }).toList());
        return m;
    }
}
