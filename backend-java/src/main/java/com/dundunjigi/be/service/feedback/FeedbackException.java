package com.dundunjigi.be.service.feedback;

public class FeedbackException extends RuntimeException {
    public enum Reason { NOT_FOUND, NOT_CONFIRMED, CONFLICT }

    private final Reason reason;

    FeedbackException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
