package shop.service;

import shop.model.User;

/** Errors the service layer throws; the HTTP layer maps them to status codes. */
public class ServiceException extends RuntimeException {
    public final int status;

    public ServiceException(int status, String message) {
        super(message);
        this.status = status;
    }

    public static ServiceException badRequest(String message) { return new ServiceException(400, message); }
    public static ServiceException notFound(String message) { return new ServiceException(404, message); }
    public static ServiceException forbidden(String message) { return new ServiceException(403, message); }
    public static ServiceException conflict(String message) { return new ServiceException(409, message); }
}
