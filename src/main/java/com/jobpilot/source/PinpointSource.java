package com.jobpilot.source;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/** Company job boards on Pinpoint (&lt;name&gt;.pinpointhq.com), through its public postings feed. No account to apply. */
@Component
public class PinpointSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(PinpointSource.class);

    private final RestClient http;

    public PinpointSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "pinpoint";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getPinpointCompanies()), (String company) -> {
            try {
                JsonNode root = http.get().uri("https://{c}.pinpointhq.com/postings.json", company).retrieve().body(JsonNode.class);
                if (root != null) {
                    out.addAll(parse(root, company));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Pinpoint company '{}' failed: {}", company, e.getMessage());
            }
        });
        return out;
    }

    static List<JobPosting> parse(JsonNode root, String company) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root.path("data")) {
            String title = Json.text(j, "title");
            String url = Json.text(j, "url");
            if (title == null || url == null) {
                continue;
            }
            JsonNode loc = j.path("location");
            String place = String.join(", ", java.util.stream.Stream.of(Json.text(loc, "city"), Json.text(loc, "name"))
                    .filter(x -> x != null && !x.isBlank()).distinct().toList());
            if ("remote".equalsIgnoreCase(Json.text(j, "workplace_type"))) {
                place = "Remote" + (place.isBlank() ? "" : " (" + place + ")");
            }
            StringBuilder d = new StringBuilder();
            if (j.path("compensation_visible").asBoolean(false) && j.has("compensation_maximum")) {
                d.append("Compensation: ").append(Json.text(j, "compensation_currency")).append(" ")
                        .append(j.path("compensation_minimum").asString()).append(" - ").append(j.path("compensation_maximum").asString())
                        .append(" ").append(Json.text(j, "compensation_frequency")).append("\n");
            }
            for (String f : List.of("description", "key_responsibilities", "skills_knowledge_expertise")) {
                String t = Json.htmlToText(Json.text(j, f), false);
                if (t != null && !t.isBlank()) {
                    d.append(t).append("\n\n");
                }
            }
            out.add(new JobPosting("pinpoint", company + "/" + Json.text(j, "id"), company, company, title.strip(),
                    place.isBlank() ? null : place, url, d.toString().strip(), null));
        }
        return out;
    }
}
