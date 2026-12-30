package com.jobpilot.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;

/** IBM careers: entry-level jobs in India from the public search behind careers.ibm.com. Applying needs an IBM account. */
@Component
public class IbmSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(IbmSource.class);
    private static final String API = "https://www-api.ibm.com/search/api/v2";

    private final RestClient http;

    public IbmSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "ibm";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        Map<String, JsonNode> found = new LinkedHashMap<>();
        for (String q : List.of("entry level India", "intern India", "associate India", "software engineer India", "graduate India")) {
            JsonNode res = search(q);
            if (res == null) continue;
            for (JsonNode h : res.path("hits").path("hits")) {
                JsonNode s = h.path("_source");
                String title = Json.text(s, "title");
                String place = Json.text(s, "field_keyword_19");
                if (title != null && JobMatcher.titleWanted(title, titles, exclude) && BigEmployers.inIndia(place)) {
                    found.putIfAbsent(Json.text(s, "url"), s);
                }
            }
        }
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode s : found.values()) {
            String url = Json.text(s, "url");
            String id = url.replaceFirst(".*jobId=", "");
            out.add(new JobPosting("ibm", id, "ibm", "IBM", Json.text(s, "title").strip(), Json.text(s, "field_keyword_19"), url,
                    Json.htmlToText(Json.text(s, "description"), false), null));
        }
        log.info("IBM: {} jobs in India matching your titles", out.size());
        return out;
    }

    private JsonNode search(String q) {
        try {
            return http.post().uri(java.net.URI.create(API)).header("User-Agent", BigEmployers.UA).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("appId", "careers", "scopes", List.of("careers2"), "query", Map.of("bool", Map.of("must", List.of())),
                            "size", 100, "from", 0, "lang", "zz", "localeSelector", Map.of(), "sm", Map.of("query", q, "lang", "zz"),
                            "_source", List.of("_id", "title", "url", "description", "field_keyword_18", "field_keyword_19")))
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            log.debug("IBM search '{}' failed: {}", q, e.getMessage());
            return null;
        }
    }
}
