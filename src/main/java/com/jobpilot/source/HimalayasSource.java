package com.jobpilot.source;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/**
 * Himalayas remote jobs (https://himalayas.app/jobs/api): remote roles that hire from your country.
 * Searches each of your target titles; 20 results a page.
 */
@Component
public class HimalayasSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(HimalayasSource.class);
    private static final String SEARCH = "https://himalayas.app/jobs/api/search?q={q}&country={c}&page={p}";
    private static final int MAX_PAGES = 3;

    private final RestClient http;

    public HimalayasSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "himalayas";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        String country = profile.getCountry() == null || profile.getCountry().isBlank() ? "India" : profile.getCountry();
        Map<String, JobPosting> out = new LinkedHashMap<>();
        long until = System.currentTimeMillis() + 150_000; // a slow API: never hold the whole search up for long
        titles:
        for (String title : Profile.lines(profile.getTargetTitles())) {
            for (int page = 1; page <= MAX_PAGES; page++) {
                if (System.currentTimeMillis() > until) {
                    break titles;
                }
                try {
                    Thread.sleep(1500); // the free API allows only a few requests a minute
                    JsonNode root = http.get().uri(SEARCH, title, country, page).retrieve().body(JsonNode.class);
                    List<JobPosting> found = root == null ? List.of() : parse(root);
                    found.forEach(p -> out.putIfAbsent(p.sourceId(), p));
                    if (found.size() < 20) {
                        break;
                    }
                } catch (org.springframework.web.client.RestClientException e) {
                    log.warn("Himalayas search '{}' failed: {}", title, e.getMessage());
                    if (String.valueOf(e.getMessage()).startsWith("429")) {
                        break titles; // rate limit: keep what we have, try again next search
                    }
                    break;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break titles;
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    static List<JobPosting> parse(JsonNode root) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root.path("jobs")) {
            List<String> seniority = new ArrayList<>();
            j.path("seniority").forEach(s -> seniority.add(s.asString()));
            String description = Json.htmlToText(Json.text(j, "description"), false);
            if (!seniority.isEmpty()) {
                description = "Seniority: " + String.join(", ", seniority) + "\n" + (description == null ? "" : description);
            }
            out.add(new JobPosting(
                    "himalayas",
                    Json.text(j, "guid"),
                    Json.text(j, "companySlug"),
                    Json.text(j, "companyName"),
                    Json.text(j, "title"),
                    location(j),
                    Json.text(j, "applicationLink"),
                    description,
                    j.path("pubDate").isNumber() ? Instant.ofEpochSecond(j.path("pubDate").asLong()) : null));
        }
        return out;
    }

    /** "Remote (India, United States)", or "Remote (Worldwide)" when anyone can apply. */
    static String location(JsonNode j) {
        List<String> where = new ArrayList<>();
        j.path("locationRestrictions").forEach(l -> where.add(l.asString()));
        return "Remote (" + (where.isEmpty() ? "Worldwide" : String.join(", ", where)) + ")";
    }
}
