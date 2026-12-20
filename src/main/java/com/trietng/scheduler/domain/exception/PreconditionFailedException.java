package com.trietng.scheduler.domain.exception;

public class PreconditionFailedException extends SchedulerException {

    public PreconditionFailedException(String errorCode, String message) {
        super(errorCode, message);
    }
}
