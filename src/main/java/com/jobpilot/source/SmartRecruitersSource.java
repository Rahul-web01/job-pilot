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
 * SmartRecruiters, through its free public APIs:
 * <ul>
 * <li>its job search across every company, by each city in your preferred locations (the search's newest 100 per city,
 * India only), so new postings show up without knowing the company;</li>
 * <li>the companies you list (jobs.smartrecruiters.com/&lt;Company&gt;), their India jobs from the last few months.</li>
 * </ul>
 * Lists have no descriptions, so they're fetched only for jobs whose title matches your target titles.
 * Applying needs no account or OTP (the site may show a human check first).
 */
@Component
public class SmartRecruitersSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(SmartRecruitersSource.class);
    private static final String API = "https://api.smartrecruiters.com/v1/companies/{c}/postings";
    /** Big employers list hundreds of jobs in India; this keeps one search from taking minutes. */
    private static final int MAX_DETAILS_PER_COMPANY = 60;
    private static final int MAX_DETAILS_PER_CITY = 40;
    private static final String SEARCH = "https://jobs.smartrecruiters.com/sr-jobs/search?keyword={k}&limit=100";
    /** Company feeds also keep postings from years ago; older ones are skipped. */
    private static final java.time.Duration MAX_AGE = java.time.Duration.ofDays(120);

    private final RestClient http;

    public SmartRecruitersSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "smartrecruiters";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.Set<String> seen = new java.util.HashSet<>();
        searchCities(profile, titles, exclude, out, seen);
        Parallel.each(Profile.lines(profile.getSmartRecruitersCompanies()), (String company) -> {
            try {
                int details = 0;
                for (int offset = 0; offset < 1000; offset += 100) {
                    JsonNode page = http.get()
                            .uri(API + "?country=in&limit=100&offset={o}", company, offset)
                            .retrieve()
                            .body(JsonNode.class);
                    if (page == null) {
                        break;
                    }
                    for (JsonNode j : page.path("content")) {
                        String title = Json.text(j, "name");
                        if (title == null || !JobMatcher.titleWanted(title, titles, exclude) || tooOld(j)
                                || !seen.add(Json.text(j, "id"))) {
                            continue;
                        }
                        if (details++ >= MAX_DETAILS_PER_COMPANY) {
                            break;
                        }
                        JsonNode full = http.get().uri(API + "/{id}", company, Json.text(j, "id")).retrieve().body(JsonNode.class);
                        out.add(parse(full != null ? full : j, company));
                    }
                    if (offset + 100 >= page.path("totalFound").asInt(0) || details >= MAX_DETAILS_PER_COMPANY) {
                        break;
                    }
                }
            } catch (Exception e) {
                log.warn("SmartRecruiters company '{}' failed: {}", company, e.getMessage());
            }
        });
        return out;
    }

    /** Newest jobs in each of your cities, from every company on SmartRecruiters. */
    private void searchCities(Profile profile, List<String> titles, List<String> exclude, List<JobPosting> out,
            java.util.Set<String> seen) {
        for (String place : Profile.lines(profile.getLocations())) {
            boolean remote = place.equalsIgnoreCase("remote") || place.equalsIgnoreCase("anywhere");
            String keyword = remote ? "India" : place;
            try {
                JsonNode page = http.get().uri(SEARCH + (remote ? "&locationType=REMOTE" : ""), keyword).retrieve().body(JsonNode.class);
                int details = 0;
                for (JsonNode j : page == null ? List.<JsonNode>of() : iterable(page.path("content"))) {
                    String title = Json.text(j, "name");
                    String detail = Json.text(j.path("actions"), "details");
                    if (!"in".equalsIgnoreCase(Json.text(j.path("location"), "country")) || title == null || detail == null
                            || !JobMatcher.titleWanted(title, titles, exclude) || !seen.add(Json.text(j, "id"))) {
                        continue;
                    }
                    if (details++ >= MAX_DETAILS_PER_CITY) {
                        break;
                    }
                    JsonNode full = http.get().uri(java.net.URI.create(detail)).retrieve().body(JsonNode.class);
                    if (full != null && full.has("uuid")) {
                        out.add(parse(full, Json.text(j.path("company"), "identifier")));
                    }
                }
            } catch (Exception e) {
                log.warn("SmartRecruiters search '{}' failed: {}", keyword, e.getMessage());
            }
        }
    }

    private static List<JsonNode> iterable(JsonNode array) {
        List<JsonNode> list = new ArrayList<>();
        array.forEach(list::add);
        return list;
    }

    static boolean tooOld(JsonNode j) {
        var released = Json.parseInstant(Json.text(j, "releasedDate"));
        return released != null && released.isBefore(java.time.Instant.now().minus(MAX_AGE));
    }

    /** One posting (the full one, with its job ad). The id kept is the uuid, which the apply form's address needs. */
    static JobPosting parse(JsonNode j, String company) {
        StringBuilder description = new StringBuilder();
        String level = Json.text(j.path("experienceLevel"), "label");
        if (level != null) {
            description.append("Experience level: ").append(level).append("\n\n");
        }
        JsonNode sections = j.path("jobAd").path("sections");
        for (String s : List.of("jobDescription", "qualifications", "additionalInformation", "companyDescription")) {
            String html = Json.text(sections.path(s), "text");
            if (html != null && !html.isBlank()) {
                String title = Json.text(sections.path(s), "title");
                description.append(title == null ? "" : title + "\n").append(Json.htmlToText(html, false)).append("\n\n");
            }
        }
        String name = Json.text(j.path("company"), "name");
        String id = Json.text(j.path("company"), "identifier");
        String url = Json.text(j, "postingUrl");
        if (url == null) {
            url = "https://jobs.smartrecruiters.com/" + (id != null ? id : company) + "/" + Json.text(j, "id");
        }
        return new JobPosting(
                "smartrecruiters",
                Json.text(j, "uuid"),
                id != null ? id : company,
                name != null ? name : AshbySource.company(company),
                Json.text(j, "name").strip(),
                location(j.path("location")),
                url,
                description.toString().strip(),
                Json.parseInstant(Json.text(j, "releasedDate")));
    }

    /** "Hyderabad, Telangana, India" from "Hyderabad, , India"; "Remote" added for remote jobs. */
    static String location(JsonNode l) {
        String full = Json.text(l, "fullLocation");
        if (full == null || full.isBlank()) {
            full = String.join(", ", java.util.stream.Stream.of(Json.text(l, "city"), Json.text(l, "country"))
                    .filter(s -> s != null && !s.isBlank()).toList());
        }
        full = full.replaceAll("(,\\s*)+", ", ").replaceAll("^, |, $", "").strip();
        if (l.path("remote").asBoolean(false) && !full.toLowerCase().contains("remote")) {
            full = full.isEmpty() ? "Remote" : full + " (Remote)";
        }
        return full;
    }
}
