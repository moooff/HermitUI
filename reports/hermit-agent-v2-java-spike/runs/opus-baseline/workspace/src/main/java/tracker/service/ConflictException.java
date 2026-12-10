package tracker.service;

/** The input is valid but clashes with the current state: a taken name, a forbidden status move. */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) { super(message); }
}
