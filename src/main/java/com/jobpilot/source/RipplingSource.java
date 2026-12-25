package com.jobpilot.source;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;

/**
 * Company job boards on Rippling (ats.rippling.com/&lt;name&gt;), through Rippling's public board API. The list has
 * no descriptions, so they're fetched only for jobs whose title matches yours. No account to apply.
 */
@Component
public class RipplingSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(RipplingSource.class);
    private static final String API = "https://api.rippling.com/platform/api/ats/v1/board/{c}/jobs";
    private static final int MAX_DETAILS_PER_COMPANY = 30;

    private final RestClient http;

    public RipplingSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "rippling";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getRipplingCompanies()), (String company) -> {
            try {
                JsonNode list = http.get().uri(API, company).retrieve().body(JsonNode.class);
                int details = 0;
                for (JsonNode j : list == null ? List.<JsonNode>of() : iterable(list)) {
                    String title = Json.text(j, "name");
                    if (title == null || !JobMatcher.titleWanted(title, titles, exclude) || details++ >= MAX_DETAILS_PER_COMPANY) {
                        continue;
                    }
                    String description = "";
                    try {
                        JsonNode full = http.get().uri(API + "/{id}", company, Json.text(j, "uuid")).retrieve().body(JsonNode.class);
                        if (full != null) {
                            description = Json.htmlToText(Json.text(full.path("description"), "role"), false) + "\n\n"
                                    + Json.htmlToText(Json.text(full.path("description"), "company"), false);
                        }
                    } catch (org.springframework.web.client.RestClientException e) {
                        log.debug("Rippling detail {} failed: {}", Json.text(j, "uuid"), e.getMessage());
                    }
                    out.add(toPosting(j, company, description));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Rippling company '{}' failed: {}", company, e.getMessage());
            }
        });
        return out;
    }

    static JobPosting toPosting(JsonNode j, String company, String description) {
        String place = Json.text(j.path("workLocation"), "label");
        return new JobPosting("rippling", company + "/" + Json.text(j, "uuid"), company, company, Json.text(j, "name").strip(),
                place, Json.text(j, "url"), description == null ? "" : description.strip(), null);
    }

    private static Iterable<JsonNode> iterable(JsonNode n) {
        List<JsonNode> l = new ArrayList<>();
        n.forEach(l::add);
        return l;
    }
}
