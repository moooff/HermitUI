package shop.service;

import shop.auth.PasswordHasher;
import shop.model.User;
import shop.repository.UserRepository;

import java.util.List;

public class UserService {
    private final UserRepository users;

    public UserService(UserRepository users) { this.users = users; }

    public List<User> list() {
        return users.all().stream().map(this::withoutHash).toList();
    }

    public User create(String username, String password, String role) {
        if (username == null || username.isBlank()) throw ServiceException.badRequest("username must not be empty");
        if (password == null || password.length() < 4) throw ServiceException.badRequest("password must be at least 4 characters");
        if (!List.of("admin", "clerk").contains(role)) throw ServiceException.badRequest("role must be admin or clerk");
        if (users.findByUsername(username.trim()).isPresent())
            throw ServiceException.conflict("username " + username + " already exists");
        long id = users.insert(username.trim(), PasswordHasher.hash(password), role);
        return withoutHash(users.findById(id).orElseThrow());
    }

    public User changeRole(long id, String role) {
        User u = users.findById(id).orElseThrow(() -> ServiceException.notFound("user " + id + " not found"));
        if (!List.of("admin", "clerk").contains(role)) throw ServiceException.badRequest("role must be admin or clerk");
        if ("clerk".equals(role) && "admin".equals(u.role) && users.countAdmins() == 1)
            throw ServiceException.conflict("can't demote the last admin");
        users.updateRole(id, role);
        return withoutHash(users.findById(id).orElseThrow());
    }

    public void delete(long id) {
        User u = users.findById(id).orElseThrow(() -> ServiceException.notFound("user " + id + " not found"));
        if ("admin".equals(u.role) && users.countAdmins() == 1)
            throw ServiceException.conflict("can't delete the last admin");
        users.delete(id);
    }

    private User withoutHash(User u) {
        User c = new User(u.id, u.username, null, u.role);
        return c;
    }
}
