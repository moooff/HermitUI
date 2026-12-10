package shop.service;

import shop.model.Order;
import shop.model.OrderLine;
import shop.model.Product;
import shop.repository.OrderRepository;
import shop.repository.ProductRepository;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

public class OrderService {
    private final OrderRepository orders;
    private final ProductRepository products;

    public OrderService(OrderRepository orders, ProductRepository products) {
        this.orders = orders;
        this.products = products;
    }

    public List<Order> list(String status) {
        if (status != null && !status.isBlank()
                && !List.of("draft", "placed", "shipped", "cancelled").contains(status)) {
            throw ServiceException.badRequest("status must be one of draft, placed, shipped, cancelled");
        }
        return orders.list(status == null || status.isBlank() ? null : status);
    }

    public Order get(long id) {
        return orders.findById(id).orElseThrow(() -> ServiceException.notFound("order " + id + " not found"));
    }

    public Order create(String customerName) {
        if (customerName == null || customerName.isBlank())
            throw ServiceException.badRequest("customer_name must not be empty");
        long id = orders.insert(customerName.trim(), "draft", System.currentTimeMillis());
        return get(id);
    }

    public void delete(long id) {
        Order o = get(id);
        if (!"draft".equals(o.status))
            throw ServiceException.conflict("only draft orders can be deleted, order " + id + " is " + o.status);
        orders.delete(id);
    }

    public OrderLine addLine(long orderId, long productId, long quantity, Long unitPriceCents) {
        Order o = requireDraft(orderId);
        Product p = products.findById(productId)
                .orElseThrow(() -> ServiceException.badRequest("product " + productId + " not found"));
        if (quantity < 1) throw ServiceException.badRequest("quantity must be at least 1");
        long price = unitPriceCents == null ? p.priceCents : unitPriceCents;
        if (price <= 0) throw ServiceException.badRequest("price must be above 0");
        long lineId = orders.insertLine(orderId, productId, quantity, price);
        return orders.lines(orderId).stream().filter(l -> l.id == lineId).findFirst().orElseThrow();
    }

    public OrderLine changeLine(long orderId, long lineId, long quantity, Long unitPriceCents) {
        Order o = requireDraft(orderId);
        OrderLine l = o.lines.stream().filter(x -> x.id == lineId).findFirst()
                .orElseThrow(() -> ServiceException.notFound("line " + lineId + " not found in order " + orderId));
        if (quantity < 1) throw ServiceException.badRequest("quantity must be at least 1");
        long price = unitPriceCents == null ? l.unitPriceCents : unitPriceCents;
        if (price <= 0) throw ServiceException.badRequest("price must be above 0");
        orders.updateLine(lineId, quantity, price);
        return orders.lines(orderId).stream().filter(x -> x.id == lineId).findFirst().orElseThrow();
    }

    public void removeLine(long orderId, long lineId) {
        Order o = requireDraft(orderId);
        if (o.lines.stream().noneMatch(x -> x.id == lineId))
            throw ServiceException.notFound("line " + lineId + " not found in order " + orderId);
        orders.deleteLine(lineId);
    }

    public Order place(long orderId) {
        Order o = get(orderId);
        if (!"draft".equals(o.status))
            throw ServiceException.conflict("order " + o.id + " can't be placed from status " + o.status);
        if (o.lines.isEmpty())
            throw ServiceException.conflict("order " + o.id + " is empty and can't be placed");
        // Check stock for every line before touching anything.
        Map<Long, Long> needed = new java.util.LinkedHashMap<>();
        for (OrderLine l : o.lines) needed.merge(l.productId, l.quantity, Long::sum);
        for (Map.Entry<Long, Long> e : needed.entrySet()) {
            Product p = products.findById(e.getKey()).orElseThrow(() -> ServiceException.conflict(
                    "product " + e.getKey() + " no longer exists"));
            if (p.stock < e.getValue())
                throw ServiceException.conflict("not enough stock for " + p.sku + " (" + p.stock + " available, " + e.getValue() + " needed)");
        }
        // One transaction: take stock of every line and write the movements.
        boolean ok = false;
        try {
            dbAutoCommit(false);
            for (Map.Entry<Long, Long> e : needed.entrySet()) {
                Product p = products.findById(e.getKey()).orElseThrow();
                products.setStock(e.getKey(), p.stock - e.getValue());
                products.insertMovement(e.getKey(), -e.getValue(), "order " + o.id + " placed", null, System.currentTimeMillis());
            }
            orders.setStatus(o.id, "placed");
            dbCommit();
            ok = true;
        } finally {
            if (!ok) dbRollback();
        }
        return get(o.id);
    }

    public Order ship(long orderId) {
        Order o = get(orderId);
        if (!"placed".equals(o.status))
            throw ServiceException.conflict("order " + o.id + " can't be shipped from status " + o.status);
        orders.setStatus(o.id, "shipped");
        return get(o.id);
    }

    public Order cancel(long orderId) {
        Order o = get(orderId);
        if (!"draft".equals(o.status) && !"placed".equals(o.status))
            throw ServiceException.conflict("order " + o.id + " can't be cancelled from status " + o.status);
        boolean ok = false;
        try {
            dbAutoCommit(false);
            if ("placed".equals(o.status)) {
                for (OrderLine l : o.lines) {
                    Product p = products.findById(l.productId).orElseThrow();
                    products.setStock(l.productId, p.stock + l.quantity);
                    products.insertMovement(l.productId, l.quantity, "order " + o.id + " cancelled", null, System.currentTimeMillis());
                }
            }
            orders.setStatus(o.id, "cancelled");
            dbCommit();
            ok = true;
        } finally {
            if (!ok) dbRollback();
        }
        return get(o.id);
    }

    public java.util.Map<String, Object> summary() {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("orders", java.util.Map.of(
                "draft", orders.countByStatus("draft"),
                "placed", orders.countByStatus("placed"),
                "shipped", orders.countByStatus("shipped"),
                "cancelled", orders.countByStatus("cancelled")));
        m.put("revenue_shipped_cents", orders.revenueShippedCents());
        m.put("low_stock", products.search(null, true, "name", 1000, 0).stream()
                .map(shop.http.ProductHandler::toMap).toList());
        return m;
    }

    private Order requireDraft(long orderId) {
        Order o = get(orderId);
        if (!"draft".equals(o.status))
            throw ServiceException.conflict("lines can only be changed while the order is a draft, order " + o.id + " is " + o.status);
        return o;
    }

    private void dbAutoCommit(boolean on) {
        try { orders.dbConnection().setAutoCommit(on); } catch (SQLException e) { throw new RuntimeException(e); }
    }
    private void dbCommit() {
        try { orders.dbConnection().commit(); } catch (SQLException e) { throw new RuntimeException(e); }
    }
    private void dbRollback() {
        try { orders.dbConnection().rollback(); orders.dbConnection().setAutoCommit(true); }
        catch (SQLException e) { throw new RuntimeException(e); }
    }
}
