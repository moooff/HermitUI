package shop.repository;

import shop.model.Order;
import shop.model.OrderLine;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class OrderRepository {
    private final Db db;

    public OrderRepository(Db db) { this.db = db; }

    public java.sql.Connection dbConnection() { return db.conn; }

    public List<Order> list(String status) {
        String sql = "SELECT id, customer_name, status, created_at FROM orders"
                + (status == null || status.isBlank() ? "" : " WHERE status = ?")
                + " ORDER BY id";
        List<Order> out = new ArrayList<>();
        try (PreparedStatement st = db.conn.prepareStatement(sql)) {
            if (status != null && !status.isBlank()) st.setString(1, status);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.add(order(rs));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return out;
    }

    public Optional<Order> findById(long id) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "SELECT id, customer_name, status, created_at FROM orders WHERE id = ?")) {
            st.setLong(1, id);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) {
                    Order o = order(rs);
                    o.lines = lines(o.id);
                    return Optional.of(o);
                }
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return Optional.empty();
    }

    public List<OrderLine> lines(long orderId) {
        List<OrderLine> out = new ArrayList<>();
        try (PreparedStatement st = db.conn.prepareStatement(
                "SELECT l.id, l.product_id, p.sku, p.name, l.quantity, l.unit_price_cents " +
                "FROM order_lines l JOIN products p ON p.id = l.product_id WHERE l.order_id = ? ORDER BY l.id")) {
            st.setLong(1, orderId);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.add(new OrderLine(rs.getLong(1), rs.getLong(2), rs.getString(3),
                        rs.getString(4), rs.getLong(5), rs.getLong(6)));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return out;
    }

    public long insert(String customerName, String status, long createdAt) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "INSERT INTO orders (customer_name, status, created_at) VALUES (?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            st.setString(1, customerName);
            st.setString(2, status);
            st.setLong(3, createdAt);
            st.executeUpdate();
            try (ResultSet keys = st.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void setStatus(long id, String status) {
        try (PreparedStatement st = db.conn.prepareStatement("UPDATE orders SET status = ? WHERE id = ?")) {
            st.setString(1, status);
            st.setLong(2, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void delete(long id) {
        try (PreparedStatement st = db.conn.prepareStatement("DELETE FROM orders WHERE id = ?")) {
            st.setLong(1, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public long insertLine(long orderId, long productId, long quantity, long unitPriceCents) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "INSERT INTO order_lines (order_id, product_id, quantity, unit_price_cents) VALUES (?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            st.setLong(1, orderId);
            st.setLong(2, productId);
            st.setLong(3, quantity);
            st.setLong(4, unitPriceCents);
            st.executeUpdate();
            try (ResultSet keys = st.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void updateLine(long lineId, long quantity, long unitPriceCents) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "UPDATE order_lines SET quantity = ?, unit_price_cents = ? WHERE id = ?")) {
            st.setLong(1, quantity);
            st.setLong(2, unitPriceCents);
            st.setLong(3, lineId);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void deleteLine(long lineId) {
        try (PreparedStatement st = db.conn.prepareStatement("DELETE FROM order_lines WHERE id = ?")) {
            st.setLong(1, lineId);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public long countByStatus(String status) {
        try (PreparedStatement st = db.conn.prepareStatement("SELECT COUNT(*) FROM orders WHERE status = ?")) {
            st.setString(1, status);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return rs.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return 0;
    }

    public long revenueShippedCents() {
        try (Statement st = db.conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT COALESCE(SUM(l.quantity * l.unit_price_cents), 0) FROM order_lines l " +
                     "JOIN orders o ON o.id = l.order_id WHERE o.status = 'shipped'")) {
            if (rs.next()) return rs.getLong(1);
        } catch (SQLException e) { throw new RuntimeException(e); }
        return 0;
    }

    private static Order order(ResultSet rs) throws SQLException {
        return new Order(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), new ArrayList<>());
    }
}
