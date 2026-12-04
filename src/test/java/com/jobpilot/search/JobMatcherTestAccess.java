package com.jobpilot.search;

/** Lets tests in other packages reach the matcher's package-private helpers. */
public final class JobMatcherTestAccess {

    private JobMatcherTestAccess() {
    }

    public static Integer yearsRequired(String description) {
        return JobMatcher.yearsRequired(description);
    }
}
