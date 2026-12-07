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
    private static final String API = "https://www.careers-page.com/api/v1.0/c/{c}/jobs/?search={q}&page={p}";
    private static final String COMPANY = "https://www.careers-page.com/api/v1.0/c/{c}/";
    /** 20 jobs a page; the search also matches descriptions, so the first pages hold the best matches. */
    private static final int MAX_PAGES = 2;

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
        Map<String, JobPosting> out = new LinkedHashMap<>();
        for (String company : Profile.lines(profile.getManatalCompanies())) {
            String name = companyName(company);
            for (String title : titles) {
                for (int page = 1; page <= MAX_PAGES; page++) {
                    try {
                        JsonNode root = http.get().uri(API, company, title, page).retrieve().body(JsonNode.class);
                        if (root == null) {
                            break;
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
                        log.warn("Manatal company '{}' search '{}' failed: {}", company, title, e.getMessage());
                        break;
                    }
                }
            }
        }
        return new ArrayList<>(out.values());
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
        } catch (Exception e) {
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
        List<JobPosting> out = new ArrayList<>();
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
}
