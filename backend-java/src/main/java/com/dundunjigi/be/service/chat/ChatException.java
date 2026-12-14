package com.dundunjigi.be.service.chat;

public class ChatException extends RuntimeException {
    public enum Reason { USER_NOT_FOUND, NOT_FOUND, REPLY_IN_PROGRESS }

    private final Reason reason;

    ChatException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
