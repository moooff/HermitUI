package tracker.service;

/** Service-level failure carrying the HTTP status to return. */
public class ServiceException extends RuntimeException {
    public final int status;

    public ServiceException(int status, String message) {
        super(message);
        this.status = status;
    }
}
