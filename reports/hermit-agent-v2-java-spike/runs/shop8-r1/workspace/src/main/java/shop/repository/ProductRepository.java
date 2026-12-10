package shop.repository;

import shop.model.Product;
import shop.model.StockMovement;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ProductRepository {
    private final Db db;

    public ProductRepository(Db db) { this.db = db; }

    public java.sql.Connection dbConnection() { return db.conn; }

    public List<Product> search(String q, boolean lowStock, String sort, int limit, int offset) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (sku LIKE ? OR name LIKE ?)");
            args.add("%" + q.trim() + "%");
            args.add("%" + q.trim() + "%");
        }
        if (lowStock) where.append(" AND stock <= reorder_level");
        String order;
        switch (sort == null ? "name" : sort) {
            case "sku" -> order = "ORDER BY sku COLLATE NOCASE";
            case "stock" -> order = "ORDER BY stock";
            default -> order = "ORDER BY name COLLATE NOCASE";
        }
        String sql = "SELECT id, sku, name, price_cents, stock, reorder_level FROM products"
                + where + " " + order + " LIMIT ? OFFSET ?";
        List<Product> out = new ArrayList<>();
        try (PreparedStatement st = db.conn.prepareStatement(sql)) {
            int i = 1;
            for (Object a : args) st.setObject(i++, a);
            st.setInt(i++, limit);
            st.setInt(i++, offset);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.add(row(rs));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return out;
    }

    public long countSearch(String q, boolean lowStock) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (sku LIKE ? OR name LIKE ?)");
            args.add("%" + q.trim() + "%");
            args.add("%" + q.trim() + "%");
        }
        if (lowStock) where.append(" AND stock <= reorder_level");
        try (PreparedStatement st = db.conn.prepareStatement("SELECT COUNT(*) FROM products" + where)) {
            int i = 1;
            for (Object a : args) st.setObject(i++, a);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return rs.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return 0;
    }

    public Optional<Product> findById(long id) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "SELECT id, sku, name, price_cents, stock, reorder_level FROM products WHERE id = ?")) {
            st.setLong(1, id);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return Optional.of(row(rs));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return Optional.empty();
    }

    public Optional<Product> findBySku(String sku) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "SELECT id, sku, name, price_cents, stock, reorder_level FROM products WHERE sku = ?")) {
            st.setString(1, sku);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return Optional.of(row(rs));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return Optional.empty();
    }

    public long insert(String sku, String name, long priceCents, long stock, long reorderLevel) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "INSERT INTO products (sku, name, price_cents, stock, reorder_level) VALUES (?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            st.setString(1, sku);
            st.setString(2, name);
            st.setLong(3, priceCents);
            st.setLong(4, stock);
            st.setLong(5, reorderLevel);
            st.executeUpdate();
            try (ResultSet keys = st.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void update(long id, String sku, String name, long priceCents, long reorderLevel) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "UPDATE products SET sku = ?, name = ?, price_cents = ?, reorder_level = ? WHERE id = ?")) {
            st.setString(1, sku);
            st.setString(2, name);
            st.setLong(3, priceCents);
            st.setLong(4, reorderLevel);
            st.setLong(5, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void setStock(long id, long stock) {
        try (PreparedStatement st = db.conn.prepareStatement("UPDATE products SET stock = ? WHERE id = ?")) {
            st.setLong(1, stock);
            st.setLong(2, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void delete(long id) {
        try (PreparedStatement st = db.conn.prepareStatement("DELETE FROM products WHERE id = ?")) {
            st.setLong(1, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public boolean usedInOrders(long id) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "SELECT COUNT(*) FROM order_lines WHERE product_id = ? AND quantity > 0")) {
            st.setLong(1, id);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return rs.getLong(1) > 0;
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return false;
    }

    public List<StockMovement> movements(long productId) {
        List<StockMovement> out = new ArrayList<>();
        try (PreparedStatement st = db.conn.prepareStatement(
                "SELECT id, product_id, change, reason, username, time FROM stock_movements WHERE product_id = ? ORDER BY id DESC")) {
            st.setLong(1, productId);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) out.add(new StockMovement(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                        rs.getString(4), rs.getString(5), rs.getLong(6)));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return out;
    }

    public long insertMovement(long productId, long change, String reason, String username, long time) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "INSERT INTO stock_movements (product_id, change, reason, username, time) VALUES (?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            st.setLong(1, productId);
            st.setLong(2, change);
            st.setString(3, reason);
            st.setString(4, username);
            st.setLong(5, time);
            st.executeUpdate();
            try (ResultSet keys = st.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    private static Product row(ResultSet rs) throws SQLException {
        return new Product(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getLong(6));
    }
}
