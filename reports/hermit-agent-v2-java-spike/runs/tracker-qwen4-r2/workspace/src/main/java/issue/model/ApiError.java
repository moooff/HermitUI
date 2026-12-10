package issue.model;

/**
 * Errors that carry an HTTP status code. The HTTP layer turns them into JSON responses, so the
 * business rules live in the service without knowing anything about HTTP.
 *
 * <p>Status codes: 400 invalid input, 404 unknown resource, 409 rule violation (for example an
 * illegal status move or deleting a project that still has open work), 409/400 for duplicate
 * project names.</p>
 */
public class ApiError extends RuntimeException {

    private final int status;
    private final String code;

    public ApiError(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiError badRequest(String code, String message) {
        return new ApiError(400, code, message);
    }

    public static ApiError notFound(String code, String message) {
        return new ApiError(404, code, message);
    }

    public static ApiError conflict(String code, String message) {
        return new ApiError(409, code, message);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }
}
