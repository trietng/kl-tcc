package com.trietng.scheduler.domain.exception;

public class ResourceConflictException extends SchedulerException {

    public ResourceConflictException(String errorCode, String message) {
        super(errorCode, message);
    }

    public ResourceConflictException(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
