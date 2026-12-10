package issuetracker.service;

/** Business-rule violation: mapped to an HTTP error by the http layer. */
public class AppException extends RuntimeException {
    public enum Kind { BAD_REQUEST, NOT_FOUND, CONFLICT }

    private final Kind kind;

    public AppException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind getKind() { return kind; }

    public static AppException badRequest(String msg) { return new AppException(Kind.BAD_REQUEST, msg); }
    public static AppException notFound(String msg) { return new AppException(Kind.NOT_FOUND, msg); }
    public static AppException conflict(String msg) { return new AppException(Kind.CONFLICT, msg); }
}
