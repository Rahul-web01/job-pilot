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

import tools.jackson.databind.JsonNode;

/**
 * Workable's public job search (https://jobs.workable.com). Thousands of companies post here, and their
 * application forms need no account. Searches each of your target titles in your country.
 */
@Component
public class WorkableSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(WorkableSource.class);
    private static final String SEARCH = "https://jobs.workable.com/api/v1/jobs?query={q}&location={l}";
    /** About 10 jobs per page; 3 pages per title keeps a search quick and polite. */
    private static final int MAX_PAGES = 3;

    private final RestClient http;

    public WorkableSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "workable";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        String country = profile.getCountry() == null || profile.getCountry().isBlank() ? "India" : profile.getCountry();
        Map<String, JobPosting> out = new LinkedHashMap<>();
        for (String title : Profile.lines(profile.getTargetTitles())) {
            String token = null;
            for (int page = 0; page < MAX_PAGES; page++) {
                try {
                    JsonNode root = token == null
                            ? http.get().uri(SEARCH, title, country).retrieve().body(JsonNode.class)
                            : http.get().uri(SEARCH + "&pageToken={t}", title, country, token).retrieve().body(JsonNode.class);
                    if (root == null) {
                        break;
                    }
                    for (JobPosting p : parse(root)) {
                        out.putIfAbsent(p.sourceId(), p);
                    }
                    token = Json.text(root, "nextPageToken");
                    if (token == null || token.isBlank()) {
                        break;
                    }
                } catch (org.springframework.web.client.RestClientException e) {
                    log.warn("Workable search '{}' failed: {}", title, e.getMessage());
                    break;
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    /** One page of search results. */
    static List<JobPosting> parse(JsonNode root) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root.path("jobs")) {
            String location = location(j);
            String description = Json.htmlToText(
                    nz(Json.text(j, "description")) + "\n" + nz(Json.text(j, "requirementsSection")), false);
            out.add(new JobPosting(
                    "workable",
                    Json.text(j, "id"),
                    null,
                    Json.text(j.path("company"), "title"),
                    Json.text(j, "title"),
                    location,
                    Json.text(j, "url"),
                    description,
                    Json.parseInstant(Json.text(j, "created"))));
        }
        return out;
    }

    /** "Bengaluru, Karnataka, India", or "Remote (India)" for work-from-anywhere jobs. */
    static String location(JsonNode j) {
        String first = null;
        for (JsonNode l : j.path("locations")) {
            first = l.asString();
            break;
        }
        String country = Json.text(j.path("location"), "countryName");
        if (first == null || first.isBlank() || first.equalsIgnoreCase("TELECOMMUTE")) {
            return "Remote" + (country == null || country.isBlank() ? "" : " (" + country + ")");
        }
        return first;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
