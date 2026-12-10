package issuetracker.service;

/** Business-rule error. status is the HTTP status the handler should answer with. */
public class ServiceException extends RuntimeException {
    public final int status;

    public ServiceException(int status, String message) {
        super(message);
        this.status = status;
    }
}
