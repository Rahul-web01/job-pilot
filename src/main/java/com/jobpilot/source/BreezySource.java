package com.jobpilot.source;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/**
 * Company job boards on Breezy HR (&lt;name&gt;.breezy.hr), read through Breezy's public JSON feed.
 * The feed has no descriptions, so jobs are matched on their titles; the form itself needs no account.
 */
@Component
public class BreezySource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(BreezySource.class);

    private final RestClient http;

    public BreezySource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "breezy";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getBreezyCompanies()), (String company) -> {
            try {
                JsonNode root = http.get().uri("https://{c}.breezy.hr/json", company).retrieve().body(JsonNode.class);
                if (root != null) {
                    out.addAll(parse(root, company));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Breezy company '{}' failed: {}", company, e.getMessage());
            }
        });
        return out;
    }

    static List<JobPosting> parse(JsonNode root, String company) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root) {
            String title = Json.text(j, "name");
            String url = Json.text(j, "url");
            if (title == null || url == null) {
                continue;
            }
            JsonNode loc = j.path("location");
            String place = Json.text(loc, "name");
            String country = Json.text(loc.path("country"), "name");
            if (loc.path("is_remote").asBoolean(false)) {
                place = "Remote (" + (country == null ? "Worldwide" : country) + ")";
            } else if (country != null && place != null && !place.contains(country)) {
                place = place + ", " + country;
            }
            String companyName = Json.text(j.path("company"), "name");
            Instant posted = null;
            try {
                posted = Json.text(j, "published_date") == null ? null : Instant.parse(Json.text(j, "published_date"));
            } catch (org.springframework.web.client.RestClientException e) {
                // no date: not judged by age
            }
            String salary = Json.text(j, "salary");
            out.add(new JobPosting("breezy", company + "/" + Json.text(j, "id"), company,
                    companyName != null ? companyName : company, title.strip(), place, url,
                    salary == null ? "" : "Salary: " + salary, posted));
        }
        return out;
    }
}
