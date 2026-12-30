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

/**
 * Goldman Sachs jobs in India (higher.gs.com), from the public search behind the site: early-career and
 * professional roles. Applying needs your own Goldman Sachs careers account; the extension fills the form after
 * you sign in.
 */
@Component
public class GoldmanSachsSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(GoldmanSachsSource.class);
    private static final String API = "https://api-higher.gs.com/gateway/api/v1/graphql";
    private static final String QUERY = "query GetRoles($searchQueryInput: RoleSearchQueryInput!) { roleSearch(searchQueryInput: $searchQueryInput) "
            + "{ totalCount items { roleId jobTitle corporateTitle descriptionHtml startDate externalSource { sourceId } locations { country city } } } }";
    private static final int PAGE = 50;

    private final RestClient http;

    public GoldmanSachsSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "goldmansachs";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        Map<String, JobPosting> found = new LinkedHashMap<>();
        int listed = 0;
        for (String q : BigEmployers.QUERIES) {
            for (int page = 0; page < 4; page++) {
                JsonNode items = search(q, page);
                if (items == null || items.isEmpty()) break;
                for (JsonNode r : items) {
                    listed++;
                    JobPosting p = toPosting(r);
                    if (p != null && JobMatcher.titleWanted(p.title(), titles, exclude)) found.putIfAbsent(p.sourceId(), p);
                }
                if (items.size() < PAGE) break;
                BigEmployers.pause(800);
            }
        }
        log.info("Goldman Sachs: {} jobs in India matching your titles ({} listed)", found.size(), listed);
        return new ArrayList<>(found.values());
    }

    private JsonNode search(String q, int page) {
        Map<String, Object> input = Map.of(
                "page", Map.of("pageSize", PAGE, "pageNumber", page),
                "sort", Map.of("sortStrategy", "POSTED_DATE", "sortOrder", "DESC"),
                "filters", List.of(Map.of("filterCategoryType", "LOCATION", "filters", List.of(Map.of("filter", "India", "subFilters", List.of())))),
                "experiences", List.of("EARLY_CAREER", "PROFESSIONAL"),
                "searchTerm", q);
        try {
            JsonNode res = http.post().uri(java.net.URI.create(API)).header("User-Agent", BigEmployers.UA).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("operationName", "GetRoles", "variables", Map.of("searchQueryInput", input), "query", QUERY))
                    .retrieve().body(JsonNode.class);
            return res == null ? null : res.path("data").path("roleSearch").path("items");
        } catch (RestClientException e) {
            log.warn("Goldman Sachs search failed: {}", e.getMessage());
            return null;
        }
    }

    /** One role; null when it isn't in India (the site's India filter also lets some others through). */
    static JobPosting toPosting(JsonNode r) {
        String title = Json.text(r, "jobTitle");
        String id = Json.text(r.path("externalSource"), "sourceId");
        if (title == null || id == null) return null;
        List<String> places = new ArrayList<>();
        for (JsonNode l : r.path("locations")) {
            if ("India".equalsIgnoreCase(Json.text(l, "country"))) {
                String city = Json.text(l, "city");
                places.add(city == null || city.isBlank() ? "India" : city + ", India");
            }
        }
        if (places.isEmpty()) return null;
        String desc = Json.text(r, "descriptionHtml");
        return new JobPosting("goldmansachs", id, "goldmansachs", "Goldman Sachs", title.replaceAll("\\s+", " ").strip(), String.join("; ", places),
                "https://higher.gs.com/roles/" + id, desc == null ? "" : Json.htmlToText(desc, false), Json.parseInstant(Json.text(r, "startDate")));
    }
}
