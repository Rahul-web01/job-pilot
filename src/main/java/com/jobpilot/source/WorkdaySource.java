package com.jobpilot.source;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;

/**
 * Big employers' Workday career sites (&lt;company&gt;.wd&lt;n&gt;.myworkdayjobs.com/&lt;site&gt;), their jobs in India, read
 * through Workday's public job search. Applying needs your own account on each company's Workday site: create it
 * once and the Autofill extension fills the rest. Workday limits fast requests, so this reads slowly.
 */
@Component
public class WorkdaySource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(WorkdaySource.class);
    private static final Pattern SITE = Pattern.compile("^([a-z0-9-]+)\\.(wd\\d+)/([A-Za-z0-9_-]+)$");
    private static final Pattern INDIA = Pattern.compile("(?i)india|\\bIND\\b|bengaluru|bangalore|hyderabad|pune|chennai|gurugram|gurgaon|noida|delhi|mumbai|kolkata");
    private static final int MAX_DETAILS_PER_SITE = 25;

    private final RestClient http;

    public WorkdaySource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "workday";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getWorkdaySites()), (String site) -> {
            Matcher m = SITE.matcher(site.strip());
            if (!m.find()) {
                return;
            }
            String tenant = m.group(1), wd = m.group(2), name = m.group(3);
            String base = "https://" + tenant + "." + wd + ".myworkdayjobs.com";
            Map<String, JsonNode> found = new LinkedHashMap<>();
            for (String q : List.of("software India", "intern India", "graduate India", "associate engineer India")) {
                try {
                    pause();
                    JsonNode root = http.post().uri(base + "/wday/cxs/" + tenant + "/" + name + "/jobs")
                            .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                            .body(Map.of("appliedFacets", Map.of(), "limit", 20, "offset", 0, "searchText", q))
                            .retrieve().body(JsonNode.class);
                    for (JsonNode j : root == null ? List.<JsonNode>of() : iterable(root.path("jobPostings"))) {
                        String title = Json.text(j, "title");
                        if (title != null && INDIA.matcher(nz(Json.text(j, "locationsText")) + " " + title).find()
                                && JobMatcher.titleWanted(title, titles, exclude)) {
                            found.putIfAbsent(Json.text(j, "externalPath"), j);
                        }
                    }
                } catch (Exception e) {
                    log.warn("Workday {} search '{}' failed: {}", site, q, e.getMessage());
                    if (String.valueOf(e.getMessage()).startsWith("422") || String.valueOf(e.getMessage()).startsWith("404")) {
                        break; // this site refuses the public search: its other searches would fail the same way
                    }
                }
            }
            int details = 0;
            for (var e : found.entrySet()) {
                if (details++ >= MAX_DETAILS_PER_SITE) {
                    break;
                }
                JsonNode j = e.getValue();
                String description = "";
                try {
                    pause();
                    JsonNode full = http.get().uri(base + "/wday/cxs/" + tenant + "/" + name + e.getKey())
                            .accept(MediaType.APPLICATION_JSON).retrieve().body(JsonNode.class);
                    description = Json.htmlToText(Json.text(full == null ? j : full.path("jobPostingInfo"), "jobDescription"), false);
                } catch (Exception ex) {
                    log.debug("Workday detail {} failed: {}", e.getKey(), ex.getMessage());
                }
                out.add(new JobPosting("workday", tenant + e.getKey(), tenant, cap(tenant), Json.text(j, "title").strip(),
                        nz(Json.text(j, "locationsText")).isBlank() ? "India" : Json.text(j, "locationsText") + ", India",
                        base + "/en-US/" + name + e.getKey(), description, posted(Json.text(j, "postedOn"), Instant.now())));
            }
        });
        return out;
    }

    /** "Posted Today", "Posted Yesterday", "Posted 15 Days Ago", "Posted 30+ Days Ago" → a date. */
    static Instant posted(String s, Instant now) {
        if (s == null) {
            return null;
        }
        String t = s.toLowerCase();
        if (t.contains("today")) {
            return now;
        }
        if (t.contains("yesterday")) {
            return now.minus(Duration.ofDays(1));
        }
        Matcher m = Pattern.compile("(\\d+)\\+?\\s*days?").matcher(t);
        return m.find() ? now.minus(Duration.ofDays(Long.parseLong(m.group(1)))) : null;
    }

    private static void pause() throws InterruptedException {
        Thread.sleep(1500); // Workday answers "too many requests" to fast callers
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static Iterable<JsonNode> iterable(JsonNode n) {
        List<JsonNode> l = new ArrayList<>();
        n.forEach(l::add);
        return l;
    }
}
