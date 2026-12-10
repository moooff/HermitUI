package shop.repository;

import shop.model.User;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class UserRepository {
    private final Db db;

    public UserRepository(Db db) { this.db = db; }

    public List<User> all() {
        List<User> out = new ArrayList<>();
        try (Statement st = db.conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, username, password_hash, role FROM users ORDER BY id")) {
            while (rs.next()) out.add(row(rs));
        } catch (SQLException e) { throw new RuntimeException(e); }
        return out;
    }

    public Optional<User> findById(long id) {
        try (PreparedStatement st = db.conn.prepareStatement("SELECT id, username, password_hash, role FROM users WHERE id = ?")) {
            st.setLong(1, id);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return Optional.of(row(rs));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return Optional.empty();
    }

    public Optional<User> findByUsername(String username) {
        try (PreparedStatement st = db.conn.prepareStatement("SELECT id, username, password_hash, role FROM users WHERE username = ?")) {
            st.setString(1, username);
            try (ResultSet rs = st.executeQuery()) {
                if (rs.next()) return Optional.of(row(rs));
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
        return Optional.empty();
    }

    public long countAdmins() {
        try (Statement st = db.conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM users WHERE role = 'admin'")) {
            if (rs.next()) return rs.getLong(1);
        } catch (SQLException e) { throw new RuntimeException(e); }
        return 0;
    }

    public long insert(String username, String passwordHash, String role) {
        try (PreparedStatement st = db.conn.prepareStatement(
                "INSERT INTO users (username, password_hash, role) VALUES (?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            st.setString(1, username);
            st.setString(2, passwordHash);
            st.setString(3, role);
            st.executeUpdate();
            try (ResultSet keys = st.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void updateRole(long id, String role) {
        try (PreparedStatement st = db.conn.prepareStatement("UPDATE users SET role = ? WHERE id = ?")) {
            st.setString(1, role);
            st.setLong(2, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    public void delete(long id) {
        try (PreparedStatement st = db.conn.prepareStatement("DELETE FROM users WHERE id = ?")) {
            st.setLong(1, id);
            st.executeUpdate();
        } catch (SQLException e) { throw new RuntimeException(e); }
    }

    private static User row(ResultSet rs) throws SQLException {
        return new User(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4));
    }
}
