package com.jobpilot.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Job sites that signed you out. The extension skips their jobs until you sign in again, so the board shows
 * a banner naming them (otherwise "Apply all" seems to do nothing). Read from the extension's log lines.
 */
public final class SignInNotice {

    private static final Pattern WANTS = Pattern.compile("^([\\w.-]+\\.[a-z]{2,}): wants you signed in");
    private static final Pattern APPLIED = Pattern.compile("\\(([\\w.-]+\\.[a-z]{2,}) shows this job as Applied\\)|^.*: ([\\w.-]+\\.[a-z]{2,}) shows this job as Applied");
    private static final Map<String, Instant> waiting = new ConcurrentHashMap<>();

    private SignInNotice() {
    }

    static void seen(String line) {
        Matcher m = WANTS.matcher(line);
        if (m.find()) {
            waiting.put(m.group(1), Instant.now());
            return;
        }
        Matcher a = APPLIED.matcher(line);
        if (a.find()) {
            String host = a.group(1) != null ? a.group(1) : a.group(2);
            waiting.remove(host); // an application went through there: you're signed in again
        }
    }

    /** Sites that asked for a sign-in in the last 6 hours and haven't accepted an application since. */
    public static List<String> sites() {
        Instant cutoff = Instant.now().minus(Duration.ofHours(6));
        waiting.values().removeIf(t -> t.isBefore(cutoff));
        return waiting.keySet().stream().sorted().toList();
    }
}
