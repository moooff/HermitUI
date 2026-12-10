package tracker.service;

/** The input is malformed or incomplete: a missing title, an unknown priority. */
public class ValidationException extends RuntimeException {
    public ValidationException(String message) { super(message); }
}
