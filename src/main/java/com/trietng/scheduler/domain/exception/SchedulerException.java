package com.trietng.scheduler.domain.exception;

public abstract class SchedulerException extends RuntimeException {

    private final String errorCode;

    protected SchedulerException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    protected SchedulerException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
