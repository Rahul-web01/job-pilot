package com.jobpilot.source;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/**
 * Amazon's jobs in India (amazon.jobs public search). Applying needs your own amazon.jobs account: sign in once and
 * the Autofill extension fills the rest. Off unless "Amazon" is ticked on the Profile page.
 */
@Component
public class AmazonSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(AmazonSource.class);
    private static final String SEARCH = "https://amazon.jobs/en/search.json?base_query={q}&country=IND&result_limit=100&sort=recent";
    private static final DateTimeFormatter POSTED = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH);
    /** Amazon's own words for fresher roles; "SDE II" and up are left to the experience check. */
    private static final List<String> QUERIES = List.of("software development engineer", "university graduate", "intern", "SDE I");

    private final RestClient http;

    public AmazonSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "amazon";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        if (!profile.isAmazonJobs()) {
            return List.of();
        }
        Map<String, JobPosting> out = new LinkedHashMap<>();
        for (String q : QUERIES) {
            try {
                JsonNode root = http.get().uri(SEARCH, q).retrieve().body(JsonNode.class);
                if (root != null) {
                    parse(root).forEach(p -> out.putIfAbsent(p.sourceId(), p));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Amazon search '{}' failed: {}", q, e.getMessage());
            }
        }
        return new ArrayList<>(out.values());
    }

    static List<JobPosting> parse(JsonNode root) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root.path("jobs")) {
            String path = Json.text(j, "job_path");
            String title = Json.text(j, "title");
            if (path == null || title == null) {
                continue;
            }
            String description = String.join("\n\n", java.util.stream.Stream.of(
                    Json.htmlToText(Json.text(j, "description"), false),
                    "Basic qualifications:\n" + Json.htmlToText(Json.text(j, "basic_qualifications"), false),
                    "Preferred qualifications:\n" + Json.htmlToText(Json.text(j, "preferred_qualifications"), false))
                    .filter(s -> s != null && !s.isBlank()).toList());
            out.add(new JobPosting("amazon", Json.text(j, "id_icims") != null ? Json.text(j, "id_icims") : path, "amazon",
                    Json.text(j, "company_name") != null ? Json.text(j, "company_name") : "Amazon", title.strip(),
                    location(Json.text(j, "location")), "https://amazon.jobs" + path, description, posted(Json.text(j, "posted_date"))));
        }
        return out;
    }

    /** "IN, KA, Bengaluru" → "Bengaluru, India". */
    static String location(String s) {
        if (s == null || s.isBlank()) {
            return "India";
        }
        String[] parts = s.split("\\s*,\\s*");
        return parts[parts.length - 1] + ", India";
    }

    static Instant posted(String s) {
        try {
            return s == null ? null : LocalDate.parse(s.replaceAll("\\s+", " ").strip(), POSTED).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (org.springframework.web.client.RestClientException e) {
            return null;
        }
    }
}
