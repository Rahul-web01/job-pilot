package com.jobpilot.source;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;

/**
 * Microsoft and Qualcomm careers (both run on Eightfold): their jobs in India from the public search behind
 * their career sites. Applying needs your own account on each company's site: sign in once and the extension fills
 * the rest.
 */
@Component
public class EightfoldSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(EightfoldSource.class);

    record Site(String company, String host, String domain) {
    }

    static final List<Site> SITES = List.of(new Site("Microsoft", "apply.careers.microsoft.com", "microsoft.com"),
            new Site("Qualcomm", "careers.qualcomm.com", "qualcomm.com"));
    private static final int MAX_PER_SITE = 40;

    private final RestClient http;

    public EightfoldSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "eightfold";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<JobPosting> out = new ArrayList<>();
        for (Site site : SITES) {
            Map<String, JsonNode> found = new LinkedHashMap<>();
            for (String q : BigEmployers.QUERIES) {
                for (int start = 0; start < 30 && found.size() < MAX_PER_SITE; start += 10) {
                    JsonNode res = get("https://" + site.host() + "/api/pcsx/search?domain=" + site.domain() + "&query="
                            + q.replace(" ", "+") + "&location=India&start=" + start);
                    JsonNode positions = res == null ? null : res.path("data").path("positions");
                    if (positions == null || !positions.isArray() || positions.isEmpty()) break;
                    for (JsonNode p : positions) {
                        String title = Json.text(p, "name");
                        if (title != null && JobMatcher.titleWanted(title, titles, exclude)
                                && BigEmployers.inIndia(p.path("locations").toString())) {
                            found.putIfAbsent(Json.text(p, "id"), p);
                        }
                    }
                    BigEmployers.pause(1500); // Eightfold refuses fast bursts
                }
            }
            for (JsonNode p : found.values()) {
                String id = Json.text(p, "id");
                JsonNode d = get("https://" + site.host() + "/api/pcsx/position_details?position_id=" + id + "&domain=" + site.domain() + "&hl=en");
                JsonNode data = d == null ? p : d.path("data");
                String url = Json.text(data, "publicUrl") != null ? Json.text(data, "publicUrl") : "https://" + site.host() + "/careers/job/" + id;
                long ts = p.path("postedTs").asLong(0);
                List<String> places = new ArrayList<>();
                p.path("locations").forEach(l -> places.add(l.asString()));
                out.add(new JobPosting("eightfold", site.domain() + "/" + id, site.domain(), site.company(), Json.text(p, "name").strip(),
                        String.join("; ", places), url, Json.htmlToText(Json.text(data, "jobDescription"), false),
                        ts > 0 ? Instant.ofEpochSecond(ts) : null));
                BigEmployers.pause(800);
            }
            log.info("Eightfold {}: {} jobs in India matching your titles", site.company(), found.size());
        }
        return out;
    }

    private JsonNode get(String url) {
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return http.get().uri(java.net.URI.create(url)).header("User-Agent", BigEmployers.UA).retrieve().body(JsonNode.class);
            } catch (RestClientException e) {
                BigEmployers.pause(5000L * (attempt + 1)); // "Please try again later": wait and retry
            }
        }
        return null;
    }
}
