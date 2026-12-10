package shop.model;

public class User {
    public long id;
    public String username;
    public String passwordHash; // salted PBKDF2 hex: saltHash
    public String role;         // "admin" or "clerk"

    public User() {}
    public User(long id, String username, String passwordHash, String role) {
        this.id = id;
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role;
    }
}
