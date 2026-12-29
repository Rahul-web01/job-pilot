package com.jobpilot.source;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/**
 * Company job boards on Recruitee (&lt;name&gt;.recruitee.com), read through Recruitee's public offers API.
 * Their application form needs no account, so the Autofill extension can submit it on its own.
 */
@Component
public class RecruiteeSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(RecruiteeSource.class);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'");

    private final RestClient http;

    public RecruiteeSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "recruitee";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getRecruiteeCompanies()), (String company) -> {
            try {
                JsonNode root;
                try {
                    root = http.get().uri("https://{c}.recruitee.com/api/offers/", company).retrieve().body(JsonNode.class);
                } catch (org.springframework.web.client.ResourceAccessException slow) { // big boards time out now and then
                    root = http.get().uri("https://{c}.recruitee.com/api/offers/", company).retrieve().body(JsonNode.class);
                }
                if (root != null) {
                    out.addAll(parse(root, company));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Recruitee company '{}' failed: {}", company, e.getMessage());
            }
        });
        return out;
    }

    static List<JobPosting> parse(JsonNode root, String company) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root.path("offers")) {
            String title = Json.text(j, "title");
            String url = Json.text(j, "careers_url");
            if (title == null || url == null) {
                continue;
            }
            String place = String.join(", ", java.util.stream.Stream.of(Json.text(j, "city"), Json.text(j, "country"))
                    .filter(x -> x != null && !x.isBlank()).toList());
            if (j.path("remote").asBoolean(false)) {
                place = "Remote" + (place.isBlank() ? "" : " (" + place + ")");
            }
            String description = Json.htmlToText(Json.text(j, "description"), false) + "\n\n"
                    + Json.htmlToText(Json.text(j, "requirements"), false);
            out.add(new JobPosting("recruitee", company + "/" + j.path("id").asString(), company,
                    Json.text(j, "company_name") != null ? Json.text(j, "company_name") : company,
                    title.strip(), place, url, description.strip(), date(Json.text(j, "published_at"))));
        }
        return out;
    }

    static Instant date(String s) {
        try {
            return s == null ? null : LocalDateTime.parse(s, WHEN).toInstant(ZoneOffset.UTC);
        } catch (org.springframework.web.client.RestClientException e) {
            return null;
        }
    }
}
