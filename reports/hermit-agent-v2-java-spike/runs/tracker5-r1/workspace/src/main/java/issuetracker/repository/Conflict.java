package issuetracker.repository;

/** Thrown when a uniqueness constraint is violated. */
public class Conflict extends RuntimeException {
    public Conflict(String message) {
        super(message);
    }
}
