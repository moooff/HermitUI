package tracker.service;

/** The project, issue or comment doesn't exist. */
public class NotFoundException extends RuntimeException {
    public NotFoundException(String message) { super(message); }
}
