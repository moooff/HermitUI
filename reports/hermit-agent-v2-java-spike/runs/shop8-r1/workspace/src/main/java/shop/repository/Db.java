package shop.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** Owns the single SQLite connection and creates the schema on startup. */
public class Db {
    public final String dbFile;
    public Connection conn;

    public Db(String dbFile) throws SQLException {
        this.dbFile = dbFile;
        this.conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile);
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON");
        }
        createSchema();
    }

    private void createSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    username TEXT NOT NULL UNIQUE,
                    password_hash TEXT NOT NULL,
                    role TEXT NOT NULL CHECK (role IN ('admin','clerk'))
                );""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS products (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    sku TEXT NOT NULL UNIQUE,
                    name TEXT NOT NULL,
                    price_cents INTEGER NOT NULL CHECK (price_cents > 0),
                    stock INTEGER NOT NULL CHECK (stock >= 0),
                    reorder_level INTEGER NOT NULL DEFAULT 0
                );""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS orders (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    customer_name TEXT NOT NULL,
                    status TEXT NOT NULL CHECK (status IN ('draft','placed','shipped','cancelled')),
                    created_at INTEGER NOT NULL
                );""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS order_lines (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    order_id INTEGER NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
                    product_id INTEGER NOT NULL REFERENCES products(id),
                    quantity INTEGER NOT NULL CHECK (quantity >= 1),
                    unit_price_cents INTEGER NOT NULL CHECK (unit_price_cents > 0)
                );""");
            st.execute("""
                CREATE TABLE IF NOT EXISTS stock_movements (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    product_id INTEGER NOT NULL REFERENCES products(id) ON DELETE CASCADE,
                    change INTEGER NOT NULL,
                    reason TEXT NOT NULL,
                    username TEXT,
                    time INTEGER NOT NULL
                );""");
        }
    }

    public void close() {
        try { conn.close(); } catch (SQLException ignored) {}
    }
}
