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
    static final Duration EVERY = Duration.ofHours(2);
    /** At most this many job pages per site per round: an ordinary person's pace, so the sites don't flag your account. */
    public static final int PAGES_PER_SITE = 150;

    /** What's searched for on each site when your profile doesn't say. */
    static final List<String> DEFAULT_SEARCHES = List.of("software engineer fresher", "java developer", "backend developer",
            "software developer intern", "full stack developer fresher", "associate software engineer", "graduate engineer trainee",
            "python developer fresher", "react developer fresher", "software engineer trainee", "systems engineer fresher",
            "programmer analyst trainee", "sdet fresher", "spring boot developer fresher", "data engineer fresher");

    /** LinkedIn's numbers for big Indian cities (its search ignores a typed place and uses your own area otherwise). */
    static final java.util.Map<String, String> CITY_GEO = java.util.Map.of("hyderabad", "105556991", "bengaluru", "105214831",
            "bangalore", "105214831", "pune", "114806696", "chennai", "106888327", "noida", "104869687", "gurugram", "106442238",
            "delhi", "106187582");

    public record Search(String board, String url) {
    }

    private volatile Instant last = Instant.EPOCH;
    private volatile boolean wanted = true;

    /** Search the sites on the extension's next check. */
    public void want() {
        wanted = true;
    }

    /** Searches of the current round not handed out yet. */
    private final java.util.ArrayDeque<Search> pending = new java.util.ArrayDeque<>();

    /** Searches handed out per check: small, so applying to jobs never waits long behind a whole round. */
    static final int CHUNK = 6;

    /**
     * The next few search pages to read, or none when it isn't time yet. A round is handed out a few searches at
     * a time; asking hands them out (once).
     */
    public synchronized List<Search> due(Profile profile) {
        if (pending.isEmpty()) {
            if (!wanted && last.plus(EVERY).isAfter(Instant.now())) {
                return List.of();
            }
            wanted = false;
            last = Instant.now();
            pending.addAll(searches(profile));
        }
        List<Search> out = new ArrayList<>();
        while (!pending.isEmpty() && out.size() < CHUNK) {
            out.add(pending.poll());
        }
        return out;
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
        // your focus places first-class: their own searches on each site (LinkedIn knows big Indian cities by number)
        for (String place : Profile.lines(profile.getFocusPlaces())) {
            String geo = CITY_GEO.get(place.toLowerCase(Locale.ROOT));
            for (String w : words) {
                String q = URLEncoder.encode(w, StandardCharsets.UTF_8);
                out.add(0, new Search("linkedin", "https://www.linkedin.com/jobs/search/?keywords=" + q + "&location="
                        + URLEncoder.encode(place + ", India", StandardCharsets.UTF_8) + (geo == null ? "" : "&geoId=" + geo)
                        + "&f_TPR=r604800&f_E=1%2C2&sortBy=DD"));
                out.add(1, new Search("naukri", "https://www.naukri.com/" + slug(w) + "-jobs-in-" + slug(place) + "?experience=0&jobAge=7"));
                String state = "{\"searchQuery\":\"" + w.replace("\"", "") + " " + place + "\",\"dateFetchedPastNDays\":14}";
                out.add(2, new Search("hiringcafe", "https://hiringcafe.com/?searchState=" + URLEncoder.encode(state, StandardCharsets.UTF_8)));
            }
        }
        // hiring.cafe: jobs gathered from companies' own hiring sites, each linking straight to the company's form
        for (String w : words) {
            String state = "{\"searchQuery\":\"" + w.replace("\"", "") + " India\",\"dateFetchedPastNDays\":14}";
            out.add(new Search("hiringcafe", "https://hiringcafe.com/?searchState=" + URLEncoder.encode(state, StandardCharsets.UTF_8)));
        }
        // Google Jobs: every job site's postings in one place; only jobs that link to the company's own hiring site are kept
        // Indeed India: entry-level, last 7 days; only "Apply on company site" jobs are kept
        for (String w : words) {
            String q = URLEncoder.encode(w + " jobs India", StandardCharsets.UTF_8);
            out.add(new Search("google", "https://www.google.com/search?q=" + q + "&udm=8"));
            String s = slug(w);
            String qw = URLEncoder.encode(w, StandardCharsets.UTF_8);
            // Indian job sites read in your Chrome (sign in once where a site asks; Chrome remembers it)
            out.add(new Search("foundit", "https://www.foundit.in/srp/results?query=" + qw + "&experienceRanges=0~1&sort=1"));
            out.add(new Search("timesjobs", "https://www.timesjobs.com/candidate/job-search.html?searchType=personalizedSearch&from=submit&txtKeywords=" + qw + "&cboWorkExp1=0"));
            out.add(new Search("hirist", "https://www.hirist.tech/search/" + s + "?minexp=0&maxexp=1"));
            out.add(new Search("freshersworld", "https://www.freshersworld.com/jobs/jobsearch/" + s + "-jobs"));
            out.add(new Search("instahyre", "https://www.instahyre.com/search-jobs/?q=" + qw + "&years=0"));
            out.add(new Search("glassdoor", "https://www.glassdoor.co.in/Job/jobs.htm?sc.keyword=" + qw + "&locT=N&locId=115&fromAge=7"));
            out.add(new Search("indeed", "https://in.indeed.com/jobs?q=" + URLEncoder.encode(w, StandardCharsets.UTF_8)
                    + "&l=India&fromage=7&sort=date"));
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
