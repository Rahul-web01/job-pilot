package com.jobpilot.source;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/** Company job boards on Ashby (jobs.ashbyhq.com/&lt;name&gt;), read through Ashby's public posting API. */
@Component
public class AshbySource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(AshbySource.class);

    private final RestClient http;

    public AshbySource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "ashby";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getAshbyBoards()), (String board) -> {
            try {
                JsonNode root = http.get()
                        .uri("https://api.ashbyhq.com/posting-api/job-board/{board}?includeCompensation=true", board)
                        .retrieve()
                        .body(JsonNode.class);
                if (root != null) {
                    out.addAll(parse(root, board));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Ashby board '{}' failed: {}", board, e.getMessage());
            }
        });
        return out;
    }

    static List<JobPosting> parse(JsonNode root, String board) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root.path("jobs")) {
            if (j.has("isListed") && !j.path("isListed").asBoolean(true)) {
                continue;
            }
            String description = Json.text(j, "descriptionPlain");
            if (description == null || description.isBlank()) {
                description = Json.htmlToText(Json.text(j, "descriptionHtml"), false);
            }
            String pay = Json.text(j.path("compensation"), "compensationTierSummary");
            if (pay != null && !pay.isBlank()) {
                description = "Compensation: " + pay + "\n" + (description == null ? "" : description);
            }
            out.add(new JobPosting(
                    "ashby",
                    Json.text(j, "id"),
                    board,
                    company(board),
                    Json.text(j, "title"),
                    location(j),
                    Json.text(j, "jobUrl"),
                    description,
                    Json.parseInstant(Json.text(j, "publishedAt"))));
        }
        return out;
    }

    /** "Bengaluru, India", with the extra offices after it, or "Remote" when the job is remote. */
    static String location(JsonNode j) {
        List<String> parts = new ArrayList<>();
        String main = Json.text(j, "location");
        String country = Json.text(j.path("address").path("postalAddress"), "addressCountry");
        if (main != null && !main.isBlank()) {
            parts.add(country != null && !country.isBlank() && !main.toLowerCase(Locale.ROOT).contains(country.toLowerCase(Locale.ROOT))
                    ? main + ", " + country : main);
        }
        for (JsonNode s : j.path("secondaryLocations")) {
            String l = Json.text(s, "location");
            if (l != null && !l.isBlank()) {
                parts.add(l);
            }
        }
        if (j.path("isRemote").asBoolean(false) && parts.stream().noneMatch(p -> p.toLowerCase(Locale.ROOT).contains("remote"))) {
            parts.add("Remote");
        }
        return parts.isEmpty() ? "" : String.join("; ", parts);
    }

    /** "sarvam" -> "Sarvam" (the board API doesn't return the company's display name). */
    static String company(String board) {
        String[] words = board.replace('-', ' ').replace('_', ' ').trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (String w : words) {
            if (!w.isEmpty()) {
                out.append(out.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return out.toString();
    }
}
