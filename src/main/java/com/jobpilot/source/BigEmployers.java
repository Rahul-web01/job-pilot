package com.jobpilot.source;

import java.util.List;
import java.util.regex.Pattern;

/** What the big-employer sources share: the searches a fresher needs, and what counts as a job in India. */
final class BigEmployers {

    /** Search words for entry-level roles; each result still has to match your target titles and experience. */
    static final List<String> QUERIES = List.of("software engineer", "graduate", "intern", "associate", "analyst", "trainee", "developer");

    /** A place in India (Mumbai is kept here: the "places you skip" filter drops it later). */
    static final Pattern INDIA = Pattern.compile("(?i)\\bindia\\b|\\bIND\\b|\\bIN\\b$|bengaluru|bangalore|hyderabad|pune|chennai|"
            + "gurugram|gurgaon|noida|delhi|mumbai|kolkata|ahmedabad|kochi|coimbatore|jaipur|indore|chandigarh|thiruvananthapuram");

    static final String UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";

    private BigEmployers() {
    }

    static boolean inIndia(String place) {
        return place != null && INDIA.matcher(place).find();
    }

    static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
