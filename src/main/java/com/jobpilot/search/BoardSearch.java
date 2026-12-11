package com.jobpilot.search;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;

import com.jobpilot.profile.Profile;

/**
 * The job sites that only show jobs to signed-in people (LinkedIn, Naukri, Wellfound). JobPilot can't read them
 * itself, so the Chrome extension reads them in your own Chrome, where you signed in once. This decides when
 * (every few hours, and with every search) and which search pages it opens.
 */
@Service
public class BoardSearch {

    /** How often the job sites get read without being asked. */
    static final Duration EVERY = Duration.ofHours(4);
    /** At most this many job pages per site per round: an ordinary person's pace, so the sites don't flag your account. */
    public static final int PAGES_PER_SITE = 40;

    /** What's searched for on each site when your profile doesn't say. */
    static final List<String> DEFAULT_SEARCHES = List.of("software engineer fresher", "java developer", "backend developer",
            "software developer intern");

    public record Search(String board, String url) {
    }

    private volatile Instant last = Instant.EPOCH;
    private volatile boolean wanted = true;

    /** Search the sites on the extension's next check. */
    public void want() {
        wanted = true;
    }

    /** The search pages to read now, or none when it isn't time yet. Asking hands them out (once). */
    public synchronized List<Search> due(Profile profile) {
        if (!wanted && last.plus(EVERY).isAfter(Instant.now())) {
            return List.of();
        }
        wanted = false;
        last = Instant.now();
        return searches(profile);
    }

    static List<Search> searches(Profile profile) {
        List<String> words = Profile.lines(profile.getBoardSearches());
        if (words.isEmpty()) {
            words = DEFAULT_SEARCHES;
        }
        List<Search> out = new ArrayList<>();
        for (String w : words) {
            String q = URLEncoder.encode(w, StandardCharsets.UTF_8);
            // entry level + internships, posted in the last week, newest first
            out.add(new Search("linkedin", "https://www.linkedin.com/jobs/search/?keywords=" + q
                    + "&location=India&geoId=102713980&f_TPR=r604800&f_E=1%2C2&sortBy=DD"));
            out.add(new Search("naukri", "https://www.naukri.com/" + slug(w) + "-jobs?experience=0&jobAge=7"));
        }
        // hiring.cafe: jobs gathered from companies' own hiring sites, each linking straight to the company's form
        for (String w : words) {
            String state = "{\"searchQuery\":\"" + w.replace("\"", "") + " India\",\"dateFetchedPastNDays\":14}";
            out.add(new Search("hiringcafe", "https://hiring.cafe/?searchState=" + URLEncoder.encode(state, StandardCharsets.UTF_8)));
        }
        // Wellfound lists by role, not by free words
        out.add(new Search("wellfound", "https://wellfound.com/role/l/software-engineer/india"));
        out.add(new Search("wellfound", "https://wellfound.com/role/l/backend-engineer/india"));
        return out;
    }

    static String slug(String words) {
        return words.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }
}
