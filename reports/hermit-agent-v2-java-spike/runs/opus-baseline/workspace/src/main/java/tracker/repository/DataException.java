package tracker.repository;

/** A database failure the caller can't fix (a 500, not a 4xx). */
public class DataException extends RuntimeException {
    public DataException(String message, Throwable cause) { super(message, cause); }
}
