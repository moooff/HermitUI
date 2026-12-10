package it.service;

import it.model.Issue;

/** Business-rule violation with the HTTP status it maps to. */
public class ServiceException extends RuntimeException {
    private final int status;

    public ServiceException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
