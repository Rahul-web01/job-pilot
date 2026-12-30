package com.jobpilot.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Apple jobs in India (jobs.apple.com), read from the search pages: each page carries its results as data. Applying
 * needs your own Apple ID; the extension fills the form after you sign in.
 */
@Component
public class AppleSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(AppleSource.class);
    private static final String SEARCH = "https://jobs.apple.com/en-in/search?location=india-INDC&search=";
    private static final Pattern DATA = Pattern.compile("window\\.__staticRouterHydrationData\\s*=\\s*JSON\\.parse\\((\".*?\")\\);", Pattern.DOTALL);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient http;

    public AppleSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "apple";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        Map<String, JobPosting> found = new LinkedHashMap<>();
        int listed = 0;
        for (String q : BigEmployers.QUERIES) {
            for (int page = 1; page <= 3; page++) {
                String html = get(SEARCH + q.replace(" ", "+") + "&page=" + page);
                List<JobPosting> jobs = html == null ? List.of() : parse(html);
                listed += jobs.size();
                jobs.stream().filter(p -> JobMatcher.titleWanted(p.title(), titles, exclude)).forEach(p -> found.putIfAbsent(p.sourceId(), p));
                if (jobs.size() < 20) break;
                BigEmployers.pause(1500);
            }
        }
        log.info("Apple: {} jobs in India matching your titles ({} listed)", found.size(), listed);
        return new ArrayList<>(found.values());
    }

    /** The results a search page carries in its page data. */
    static List<JobPosting> parse(String html) {
        Matcher m = DATA.matcher(html);
        List<JobPosting> out = new ArrayList<>();
        if (!m.find()) return out;
        try {
            JsonNode results = JSON.readTree(JSON.readValue(m.group(1), String.class)).path("loaderData").path("search").path("searchResults");
            for (JsonNode r : results) {
                String id = Json.text(r, "positionId");
                String title = Json.text(r, "postingTitle");
                if (id == null || title == null) continue;
                List<String> places = new ArrayList<>();
                for (JsonNode l : r.path("locations")) {
                    String n = Json.text(l, "name");
                    if (n != null && !n.isBlank()) places.add(n.equals("India") ? "India" : n + ", India");
                }
                String team = Json.text(r.path("team"), "teamCode");
                out.add(new JobPosting("apple", id, "apple", "Apple", title.replaceFirst("^IN-", "").strip(),
                        places.isEmpty() ? "India" : String.join("; ", places),
                        "https://jobs.apple.com/en-in/details/" + id + "/" + Json.text(r, "transformedPostingTitle") + (team == null ? "" : "?team=" + team),
                        String.valueOf(Json.text(r, "jobSummary")), Json.parseInstant(Json.text(r, "postDateInGMT"))));
            }
        } catch (JacksonException e) {
            log.debug("Apple page data unreadable: {}", e.getMessage());
        }
        return out;
    }

    private String get(String url) {
        try {
            return http.get().uri(java.net.URI.create(url)).header("User-Agent", BigEmployers.UA).retrieve().body(String.class);
        } catch (RestClientException e) {
            log.warn("Apple jobs failed: {}", e.getMessage());
            return null;
        }
    }
}
