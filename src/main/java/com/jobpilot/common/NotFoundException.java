package com.jobpilot.common;

/** Something asked for by id (a job, a draft, a contact) doesn't exist: answered with 404. */
public class NotFoundException extends RuntimeException {
    public NotFoundException(String what) {
        super(what + " not found");
    }
}
