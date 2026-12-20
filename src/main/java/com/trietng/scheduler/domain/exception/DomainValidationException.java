package com.trietng.scheduler.domain.exception;

public class DomainValidationException extends SchedulerException {

    public DomainValidationException(String errorCode, String message) {
        super(errorCode, message);
    }
}
