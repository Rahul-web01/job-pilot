package com.jobpilot.source;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;

/**
 * Infosys careers: every open Infosys job (career.infosys.com) from the public list behind the site. Infosys states
 * each job's experience range, so only jobs that start at 0-1 years are kept. Applying needs your own Infosys
 * careers account; the extension fills the form after you sign in.
 */
@Component
public class InfosysSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(InfosysSource.class);
    private static final String API = "https://intapgateway.infosysapps.com/careersci/search/intapjbsrch/getCareerSearchJobs?sourceId=1,21&searchText=ALL&pageSize=2000&pageNo=1";

    private final RestClient http;

    public InfosysSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "infosys";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        JsonNode all;
        try {
            all = http.get().uri(URI.create(API)).header("User-Agent", BigEmployers.UA).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn("Infosys careers failed: {}", e.getMessage());
            return List.of();
        }
        List<JobPosting> out = new ArrayList<>();
        int total = 0;
        for (JsonNode j : all == null ? List.<JsonNode>of() : iterable(all)) {
            total++;
            JobPosting p = toPosting(j);
            if (p != null && fresher(j) && (JobMatcher.titleWanted(p.title(), titles, exclude)
                    || JobMatcher.titleWanted(Json.text(j, "roleDesignation") == null ? "" : Json.text(j, "roleDesignation"), titles, exclude))) {
                out.add(p);
            }
        }
        log.info("Infosys: {} open jobs, {} for 0-1 years matching your titles", total, out.size());
        return out;
    }

    /** Infosys gives each job a minimum experience in years: a fresher fits only 0 or 1. */
    static boolean fresher(JsonNode j) {
        try {
            return Integer.parseInt(String.valueOf(Json.text(j, "minExperienceLevel")).strip()) <= 1;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static JobPosting toPosting(JsonNode j) {
        String title = Json.text(j, "postingTitle");
        String ref = Json.text(j, "referenceCode");
        if (title == null || ref == null) return null;
        String place = Json.text(j, "location") == null ? null : Json.text(j, "location").strip();
        String city = place == null || place.isEmpty() ? "" : place.charAt(0) + place.substring(1).toLowerCase(java.util.Locale.ROOT);
        StringBuilder d = new StringBuilder();
        for (String f : List.of("rolesResponsibilities", "technicalRequirement", "additionalResponsibility", "preferredSkills", "educationalRequirement")) {
            String v = Json.text(j, f);
            if (v != null && !v.isBlank() && !v.equals("None")) d.append(v.strip()).append("\n\n");
        }
        d.append("Experience: ").append(Json.text(j, "minExperienceLevel")).append("-").append(Json.text(j, "maxExperienceLevel")).append(" years.");
        // Infosys's role name (Systems Engineer, Technology Analyst...) says more than the job's title, so it goes in too
        String role = Json.text(j, "roleDesignation");
        String shown = title.strip();
        if (role != null && !role.isBlank() && !shown.toLowerCase(java.util.Locale.ROOT).contains(role.strip().toLowerCase(java.util.Locale.ROOT))
                && !role.matches("(?i).*\\b(senior|lead|manager|principal|architect)\\b.*")) {
            shown += " (" + role.strip() + ")";
        }
        return new JobPosting("infosys", ref, "infosys", "Infosys", shown, city.isBlank() ? "India" : city + ", India",
                "https://career.infosys.com/jobdesc?jobReferenceCode=" + ref + "&sourceId=" + Json.text(j, "sourceId"), d.toString().strip(),
                Json.parseInstant(Json.text(j, "createdOn")));
    }

    private static Iterable<JsonNode> iterable(JsonNode n) {
        List<JsonNode> l = new ArrayList<>();
        n.forEach(l::add);
        return l;
    }
}
