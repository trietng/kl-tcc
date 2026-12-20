package com.trietng.scheduler.domain.exception;

public class ResourceNotFoundException extends SchedulerException {

    public ResourceNotFoundException(String errorCode, String message) {
        super(errorCode, message);
    }
}
