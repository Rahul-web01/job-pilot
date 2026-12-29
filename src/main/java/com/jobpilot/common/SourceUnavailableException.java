package com.jobpilot.common;

/** A job source (API or website) couldn't be reached or answered with an error, even after retries. */
public class SourceUnavailableException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public SourceUnavailableException(String source, Throwable cause) {
        super(source + " unavailable: " + (cause == null ? "" : cause.getMessage()), cause);
    }
}
