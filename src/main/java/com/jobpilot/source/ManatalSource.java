package com.jobpilot.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;

/**
 * Manatal career pages (www.careers-page.com/&lt;company&gt;), through their free public API. Many Indian
 * startups and staffing firms hire through them, and their application form is a single page with no account,
 * so the JobPilot Autofill extension can finish it on its own.
 * Searches each company you list for each of your target titles.
 */
@Component
public class ManatalSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(ManatalSource.class);
    private static final String API = "https://www.careers-page.com/api/v1.0/c/{c}/jobs/?search={q}&page={p}&page_size=20";
    private static final String COMPANY = "https://www.careers-page.com/api/v1.0/c/{c}/";
    /* 20 jobs a page; the search also matches descriptions, so the first pages hold the best matches. */
    /** All of a company's jobs (20 a page), filtered by your titles here: ~10x fewer requests than one search per title. */
    private static final int MAX_PAGES = 25;

    private final RestClient http;

    public ManatalSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "manatal";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        Map<String, JobPosting> out = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
        java.util.Map<String, Long> numbers = new java.util.concurrent.ConcurrentHashMap<>();
        Parallel.each(Profile.lines(profile.getManatalCompanies()), 2, (String company) -> { // Manatal blocks bursts
            String name = companyName(company);
            boolean[] blocked = { false }; // a 403 / 404 for one search means the same for every other one
            for (String title : List.of("")) {
                if (blocked[0]) {
                    break;
                }
                for (int page = 1; page <= MAX_PAGES; page++) {
                    try {
                        JsonNode root;
                        root = getPaced(company, title, page);
                        if (root == null) {
                            break;
                        }
                        for (JsonNode j : root.path("results")) {
                            if (j.path("id").isNumber() && Json.text(j, "hash") != null) {
                                numbers.put(company + "/" + Json.text(j, "hash"), j.path("id").asLong());
                            }
                        }
                        for (JobPosting p : parse(root, company, name)) {
                            if (JobMatcher.titleWanted(p.title(), titles, exclude)) {
                                out.putIfAbsent(p.sourceId(), p);
                            }
                        }
                        if (root.path("next").isNull() || root.path("next").isMissingNode()) {
                            break;
                        }
                    } catch (Exception e) {
                        blocked[0] = String.valueOf(e.getMessage()).matches("(?s)^(403|404|410).*");
                        log.warn("Manatal company '{}' search '{}' failed: {}", company, title, e.getMessage());
                        break;
                    }
                }
            }
        });
        long newest = Math.max(NUMBER_NOW, numbers.values().stream().mapToLong(Long::longValue).max().orElse(0));
        java.time.Instant now = java.time.Instant.now();
        List<JobPosting> dated = new ArrayList<>();
        for (JobPosting p : out.values()) {
            Long n = numbers.get(p.sourceId());
            dated.add(n == null ? p : new JobPosting(p.source(), p.sourceId(), p.board(), p.company(), p.title(), p.location(),
                    p.url(), p.description(), estimatePosted(n, newest, now)));
        }
        return dated;
    }

    /**
     * Manatal shows no posting date, but numbers every job with one counter shared by all companies: years named in
     * job descriptions put ~1.5 million in 2024, ~3 million in 2025 and ~4.6 million in December 2026, about 100,000
     * new jobs a month. A job's age is estimated from how far its number is behind the newest one seen.
     */
    static final long NUMBER_NOW = 4_600_000L; // the newest job number seen on 9 Dec 2026 (4,637,278)
    static final long JOBS_PER_DAY = 100_000L / 30;

    static java.time.Instant estimatePosted(long number, long newest, java.time.Instant now) {
        long daysBehind = Math.max(0, (newest - number) / JOBS_PER_DAY);
        return now.minus(java.time.Duration.ofDays(daysBehind));
    }

    /** The estimated posting date of the Manatal job at a careers-page.com link, or null when it can't be found. */
    public java.time.Instant postedAt(String url, String title) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("careers-page\\.com/([^/?#]+)/job/([A-Za-z0-9]+)").matcher(url == null ? "" : url);
        if (!m.find()) {
            return null;
        }
        String company = m.group(1);
        String hash = m.group(2);
        long newest = NUMBER_NOW;
        Long number = null;
        for (String q : java.util.Arrays.asList(title == null ? "" : title, "")) {
            for (int page = 1; page <= 3 && number == null; page++) {
                try {
                    JsonNode root = http.get().uri(API, company, q, page).retrieve().body(JsonNode.class);
                    if (root == null) {
                        break;
                    }
                    for (JsonNode j : root.path("results")) {
                        newest = Math.max(newest, j.path("id").asLong());
                        if (hash.equals(Json.text(j, "hash"))) {
                            number = j.path("id").asLong();
                        }
                    }
                    if (root.path("next").isNull() || root.path("next").isMissingNode()) {
                        break;
                    }
                } catch (org.springframework.web.client.RestClientException e) {
                    log.debug("Manatal age lookup {} failed: {}", url, e.getMessage());
                    break;
                }
            }
            if (number != null) {
                break;
            }
        }
        return number == null ? null : estimatePosted(number, newest, java.time.Instant.now());
    }

    /** The company's display name ("Supersourcing"), or its page name when the API doesn't say. */
    private String companyName(String company) {
        try {
            JsonNode c = http.get().uri(COMPANY, company).retrieve().body(JsonNode.class);
            String name = c == null ? null : Json.text(c, "name");
            // a page named just "Jobs" or "Careers" (Zyoin's is) says nothing: use its address instead
            if (name != null && !name.isBlank() && !name.strip().matches("(?i)(jobs?|careers?|career page|hiring|openings)")) {
                return name.strip();
            }
        } catch (org.springframework.web.client.RestClientException e) {
            log.debug("Manatal company '{}' name lookup failed: {}", company, e.getMessage());
        }
        return prettySlug(company);
    }

    static String prettySlug(String slug) {
        StringBuilder b = new StringBuilder();
        for (String w : slug.replaceAll("-\\d+$", "").split("[-_]+")) {
            if (!w.isEmpty()) {
                b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return b.toString();
    }

    static List<JobPosting> parse(JsonNode root, String company, String companyName) {
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        for (JsonNode j : root.path("results")) {
            String hash = Json.text(j, "hash");
            String title = Json.text(j, "position_name");
            if (hash == null || title == null) {
                continue;
            }
            out.add(new JobPosting(
                    "manatal",
                    company + "/" + hash,
                    company,
                    companyName,
                    title.strip(),
                    location(j, title),
                    "https://www.careers-page.com/" + company + "/job/" + hash,
                    Json.htmlToText(Json.text(j, "description"), false),
                    null));
        }
        return out;
    }

    /**
     * Where the job is. A title that says "Remote" counts as remote in the country the posting gives, or in India
     * when it gives none.
     */
    static String location(JsonNode j, String title) {
        String where = Json.text(j, "location_display");
        if (where == null || where.isBlank()) {
            where = String.join(", ", java.util.stream.Stream.of(Json.text(j, "city"), Json.text(j, "country"))
                    .filter(x -> x != null && !x.isBlank()).toList());
        }
        boolean remote = title.toLowerCase(java.util.Locale.ROOT).contains("remote");
        String country = Json.text(j, "country");
        if (remote) {
            // a US job board on Manatal lists real US remote jobs: only an Indian or unstated country means India
            return country == null || country.isBlank() || country.equalsIgnoreCase("India") ? "Remote (India)" : "Remote (" + country + ")";
        }
        return where.isBlank() ? "India" : where;
    }

    /**
     * One page, at a person's pace: Manatal's firewall refuses bursts with 403 "too many at once". A refusal is
     * tried again after 3, 10 and 25 seconds before the company is given up for this search.
     */
    private JsonNode getPaced(String company, String title, int page) throws InterruptedException {
        long[] waits = { 3_000, 10_000, 25_000 };
        for (int attempt = 0; ; attempt++) {
            Thread.sleep(400 + (long) (Math.random() * 400));
            try {
                return http.get().uri(API, company, title, page).header("User-Agent", "Mozilla/5.0 (JobPilot; personal job search)")
                        .retrieve().body(JsonNode.class);
            } catch (org.springframework.web.client.HttpClientErrorException.Forbidden
                    | org.springframework.web.client.HttpClientErrorException.TooManyRequests busy) {
                if (attempt >= waits.length) {
                    throw busy;
                }
                Thread.sleep(waits[attempt]);
            }
        }
    }
}
