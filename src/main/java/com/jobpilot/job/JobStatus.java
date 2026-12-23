package com.jobpilot.job;

/** Pipeline stages, in board order. */
public enum JobStatus {
    FOUND("Found"),
    SHORTLISTED("Shortlisted"),
    TAILORED("Resume tailored"),
    /** Chrome couldn't finish the form alone (robot check, sign-in, a question only you can answer): open it and apply. */
    NEEDS_YOU("Needs you"),
    APPLIED("Applied"),
    EMAILED("HR emailed"),
    INTERVIEW("Interview"),
    OFFER("Offer"),
    REJECTED("Rejected"),
    /** The job is closed (no longer taking applications), or you skipped it. */
    SKIPPED("Skipped"),
    /** Doesn't fit you (role, place, age, experience): kept out of sight, never on the board. */
    NOT_FIT("Not a fit");

    private final String label;

    JobStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
