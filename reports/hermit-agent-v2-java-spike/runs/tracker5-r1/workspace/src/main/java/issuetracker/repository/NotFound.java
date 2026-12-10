package issuetracker.repository;

/** Thrown when a requested row does not exist. */
public class NotFound extends RuntimeException {
    public NotFound(String message) {
        super(message);
    }
}
