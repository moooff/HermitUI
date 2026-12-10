package tracker.http;

/** An error the HTTP layer answers directly: a malformed body, an unknown route, a wrong method. */
public class HttpError extends RuntimeException {
    final int status;

    public HttpError(int status, String message) {
        super(message);
        this.status = status;
    }
}
