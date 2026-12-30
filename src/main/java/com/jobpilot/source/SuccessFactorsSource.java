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
 * Wipro and HCLTech careers (SAP SuccessFactors career sites): their jobs in India from the search behind the site.
 * The job text is built in the browser, so jobs come with title and place; the extension reads the full page when
 * it applies. Applying needs your own account on each company's site.
 */
@Component
public class SuccessFactorsSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(SuccessFactorsSource.class);

    record Site(String company, String host) {
    }

    static final List<Site> SITES = List.of(new Site("Wipro", "careers.wipro.com"), new Site("HCLTech", "careers.hcltech.com"));
    private static final int MAX_PER_SITE = 60;

    private final RestClient http;

    public SuccessFactorsSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "successfactors";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<JobPosting> out = new ArrayList<>();
        for (Site site : SITES) {
            Map<String, JsonNode> found = new LinkedHashMap<>();
            for (String q : BigEmployers.QUERIES) {
                for (int page = 0; page < 3 && found.size() < MAX_PER_SITE; page++) {
                    JsonNode res = search(site, q, page, "India");
                    // some sites (HCLTech) find nothing for the place "India": search everywhere, keep India's jobs
                    if (res != null && res.path("totalJobs").asInt(-1) == 0) res = search(site, q + " India", page, "");
                    JsonNode list = res == null ? null : res.path("jobSearchResult");
                    if (list == null || !list.isArray() || list.isEmpty()) break;
                    for (JsonNode item : list) {
                        JsonNode r = item.path("response");
                        String title = Json.text(r, "unifiedStandardTitle");
                        if (title != null && JobMatcher.titleWanted(title, titles, exclude) && BigEmployers.inIndia(place(r) + " " + r.path("jobLocationCountry"))) {
                            found.putIfAbsent(Json.text(r, "id"), r);
                        }
                    }
                }
            }
            for (JsonNode r : found.values()) {
                String id = Json.text(r, "id");
                String url = "https://" + site.host() + "/job/" + Json.text(r, "urlTitle") + "/" + id + "-en_US/";
                out.add(new JobPosting("successfactors", site.host() + "/" + id, site.host(), site.company(),
                        Json.text(r, "unifiedStandardTitle").strip(), place(r), url, "", OracleRecruitingSource.posted(start(r))));
            }
            log.info("SuccessFactors {}: {} jobs in India matching your titles", site.company(), found.size());
        }
        return out;
    }

    static String place(JsonNode r) {
        JsonNode p = r.path("jobLocationShort");
        String first = p.isArray() && !p.isEmpty() ? p.get(0).asString() : "";
        String place = first.replace("<br/>", "").replaceAll("\\s+", " ").strip();
        if (place.isEmpty()) { // HCLTech: city and country in their own fields
            String city = Json.text(r, "custprimecity");
            JsonNode country = r.path("custCountryRegion");
            String c = country.isArray() && !country.isEmpty() ? country.get(0).asString() : "";
            place = String.join(", ", java.util.stream.Stream.of(city, c).filter(x -> x != null && !x.isBlank() && !x.equals("Others")).toList());
        }
        return place;
    }

    /** "12/9/26" (month/day/year) as 2026-12-09, or null. */
    static String start(JsonNode r) {
        String s = Json.text(r, "unifiedStandardStart");
        if (s == null || !s.matches("\\d{1,2}/\\d{1,2}/\\d{2}")) return null;
        String[] p = s.split("/");
        return String.format("20%s-%02d-%02d", p[2], Integer.parseInt(p[0]), Integer.parseInt(p[1]));
    }

    private JsonNode search(Site site, String q, int page, String location) {
        try {
            return http.post().uri(java.net.URI.create("https://" + site.host() + "/services/recruiting/v1/jobs"))
                    .header("User-Agent", BigEmployers.UA).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.ofEntries(Map.entry("locale", "en_US"), Map.entry("pageNumber", page), Map.entry("sortBy", "date"),
                            Map.entry("keywords", q), Map.entry("location", location), Map.entry("facetFilters", Map.of()),
                            Map.entry("brand", ""), Map.entry("skills", List.of()), Map.entry("categoryId", 0),
                            Map.entry("alertId", ""), Map.entry("rcmCandidateId", "")))
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            log.debug("SuccessFactors {} search failed: {}", site.host(), e.getMessage());
            return null;
        }
    }
}
