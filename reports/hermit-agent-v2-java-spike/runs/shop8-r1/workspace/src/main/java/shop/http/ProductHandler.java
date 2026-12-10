package shop.http;

import com.sun.net.httpserver.HttpExchange;
import shop.model.Product;
import shop.model.StockMovement;
import shop.model.User;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ProductHandler {
    private final App app;

    public ProductHandler(App app) { this.app = app; }

    public void list(HttpExchange ex) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        Map<String, String> q = app.query(ex);
        String query = q.get("q");
        boolean lowStock = Boolean.parseBoolean(q.getOrDefault("lowStock", "false"));
        String sort = q.get("sort");
        int limit = 50, offset = 0;
        try {
            if (q.containsKey("limit")) limit = Integer.parseInt(q.get("limit"));
            if (q.containsKey("offset")) offset = Integer.parseInt(q.get("offset"));
        } catch (NumberFormatException e) { app.sendError(ex, 400, "limit and offset must be numbers"); return; }
        try {
            List<Product> items = app.products.search(query, lowStock, sort, limit, offset);
            long total = app.products.repo().countSearch(query, lowStock);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", total);
            out.put("limit", limit);
            out.put("offset", offset);
            out.put("items", items.stream().map(ProductHandler::toMap).toList());
            app.sendJson(ex, 200, out);
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void get(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        try {
            app.sendJson(ex, 200, toMap(app.products.get(id)));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void create(HttpExchange ex) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        String sku = Json.str(o, "sku"), name = Json.str(o, "name");
        Long price = Json.lng(o, "priceCents", null), stock = Json.lng(o, "stock", null);
        Long reorder = Json.lng(o, "reorderLevel", 0L);
        if (sku == null || name == null || price == null || stock == null || reorder == null)
            { app.sendError(ex, 400, "sku, name, priceCents and stock are required"); return; }
        try {
            Product p = app.products.create(sku, name, price, stock, reorder);
            app.sendJson(ex, 201, toMap(p));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void update(HttpExchange ex, long id) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        String sku = Json.str(o, "sku"), name = Json.str(o, "name");
        Long price = Json.lng(o, "priceCents", null), reorder = Json.lng(o, "reorderLevel", null);
        if (sku == null || name == null) { app.sendError(ex, 400, "sku and name are required"); return; }
        Product current;
        try { current = app.products.get(id); }
        catch (shop.service.ServiceException e) { app.sendError(ex, e.status, e.getMessage()); return; }
        if (price == null) price = current.priceCents;
        if (reorder == null) reorder = current.reorderLevel;
        try {
            Product p = app.products.update(id, sku, name, price, reorder);
            app.sendJson(ex, 200, toMap(p));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void delete(HttpExchange ex, long id) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        try {
            app.products.delete(id);
            app.sendJson(ex, 200, Map.of("ok", true));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void adjust(HttpExchange ex, long id) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        Object o = body(ex);
        if (o == null) return;
        Long change = Json.lng(o, "change", null);
        String reason = Json.str(o, "reason");
        if (change == null) { app.sendError(ex, 400, "change is required"); return; }
        try {
            Product p = app.products.adjust(id, change, reason);
            app.sendJson(ex, 200, toMap(p));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void movements(HttpExchange ex, long id) throws IOException {
        User u = requireUser(ex);
        if (u == null) return;
        try {
            List<StockMovement> ms = app.products.movements(id);
            app.sendJson(ex, 200, Map.of("items", ms.stream().map(m -> {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("id", m.id);
                x.put("productId", m.productId);
                x.put("change", m.change);
                x.put("reason", m.reason);
                x.put("username", m.username);
                x.put("time", m.time);
                return x;
            }).toList()));
        } catch (shop.service.ServiceException e) {
            app.sendError(ex, e.status, e.getMessage());
        }
    }

    public void exportCsv(HttpExchange ex) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        app.send(ex, 200, "text/csv", app.products.exportCsv());
    }

    public void importCsv(HttpExchange ex) throws IOException {
        User u = requireAdmin(ex);
        if (u == null) return;
        String csv = app.readBody(ex);
        try {
            int n = app.products.importCsv(csv);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("imported", n);
            app.sendJson(ex, 200, out);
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

    private User requireAdmin(HttpExchange ex) throws IOException {
        User u = app.bearerUser(ex);
        if (u == null) { app.sendError(ex, 401, "authentication required"); return null; }
        if (!"admin".equals(u.role)) { app.sendError(ex, 403, "admin role required"); return null; }
        return u;
    }

    public static Map<String, Object> toMap(Product p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id);
        m.put("sku", p.sku);
        m.put("name", p.name);
        m.put("priceCents", p.priceCents);
        m.put("stock", p.stock);
        m.put("reorderLevel", p.reorderLevel);
        return m;
    }
}
