package shop.auth;

import shop.model.User;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory session tokens -> logged-in user. */
public class SessionManager {
    private final Map<String, User> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public String create(User user) {
        byte[] token = new byte[32];
        random.nextBytes(token);
        String t = HexFormat.of().formatHex(token);
        sessions.put(t, user);
        return t;
    }

    public User get(String token) {
        return token == null ? null : sessions.get(token);
    }

    public void destroy(String token) {
        if (token != null) sessions.remove(token);
    }
}
