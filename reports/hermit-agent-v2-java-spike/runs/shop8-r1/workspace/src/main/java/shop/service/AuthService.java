package shop.service;

import shop.auth.PasswordHasher;
import shop.auth.SessionManager;
import shop.model.User;
import shop.repository.UserRepository;

public class AuthService {
    private final UserRepository users;
    private final SessionManager sessions;

    public AuthService(UserRepository users, SessionManager sessions) {
        this.users = users;
        this.sessions = sessions;
    }

    /** Create the initial admin when the database has no users yet. */
    public void bootstrapAdmin(String password) {
        if (!users.all().isEmpty()) return;
        users.insert("admin", PasswordHasher.hash(password), "admin");
    }

    public String login(String username, String password) {
        User u = users.findByUsername(username)
                .orElseThrow(() -> ServiceException.badRequest("unknown username or bad password"));
        if (!PasswordHasher.verify(password, u.passwordHash)) {
            throw ServiceException.badRequest("unknown username or bad password");
        }
        return sessions.create(u);
    }

    public void logout(String token) {
        sessions.destroy(token);
    }

    public User require(String token) {
        User u = sessions.get(token);
        if (u == null) throw new ServiceException(401, "authentication required");
        return u;
    }

    public User requireAdmin(String token) {
        User u = require(token);
        if (!"admin".equals(u.role)) throw ServiceException.forbidden("admin role required");
        return u;
    }
}
