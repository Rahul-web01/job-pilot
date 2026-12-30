package com.jobpilot.source;

import java.net.URI;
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
 * Oracle and JPMorgan Chase careers (Oracle Recruiting Cloud): their jobs in India from the public job search behind
 * their career sites. Applying needs your own account on each company's site: sign in once and the extension fills
 * the rest.
 */
@Component
public class OracleRecruitingSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(OracleRecruitingSource.class);

    record Site(String company, String host, String siteNumber) {
    }

    static final List<Site> SITES = List.of(new Site("Oracle", "eeho.fa.us2.oraclecloud.com", "CX_45001"),
            new Site("JPMorgan Chase", "jpmc.fa.oraclecloud.com", "CX_1001"),
            new Site("American Express", "egug.fa.us2.oraclecloud.com", "CX_1"));
    private static final int MAX_PER_SITE = 40;

    private final RestClient http;

    public OracleRecruitingSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "oraclehcm";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<JobPosting> out = new ArrayList<>();
        for (Site site : SITES) {
            String api = "https://" + site.host() + "/hcmRestApi/resources/latest/";
            Map<String, JsonNode> found = new LinkedHashMap<>();
            for (String q : BigEmployers.QUERIES) {
                JsonNode res = get(api + "recruitingCEJobRequisitions?onlyData=true&expand=requisitionList&finder=findReqs;siteNumber="
                        + site.siteNumber() + ",keyword=" + q.replace(" ", "%20") + ",location=India,limit=100,sortBy=POSTING_DATES_DESC");
                JsonNode list = res == null ? null : res.path("items").path(0).path("requisitionList");
                if (list == null || !list.isArray()) continue;
                for (JsonNode r : list) {
                    String title = Json.text(r, "Title");
                    if (found.size() < MAX_PER_SITE && title != null && JobMatcher.titleWanted(title, titles, exclude)
                            && ("IN".equals(Json.text(r, "PrimaryLocationCountry")) || BigEmployers.inIndia(Json.text(r, "PrimaryLocation")))) {
                        found.putIfAbsent(Json.text(r, "Id"), r);
                    }
                }
            }
            for (JsonNode r : found.values()) {
                String id = Json.text(r, "Id");
                JsonNode d = get(api + "recruitingCEJobRequisitionDetails?expand=all&onlyData=true&finder=ById;Id=%22" + id
                        + "%22,siteNumber=" + site.siteNumber());
                JsonNode item = d == null ? null : d.path("items").path(0);
                String description = item == null ? Json.text(r, "ShortDescriptionStr")
                        : String.join("\n\n", java.util.stream.Stream.of("ExternalDescriptionStr", "ExternalResponsibilitiesStr", "ExternalQualificationsStr")
                                .map(f -> Json.htmlToText(Json.text(item, f), false)).filter(s -> s != null && !s.isBlank()).toList());
                out.add(new JobPosting("oraclehcm", site.siteNumber() + "/" + id, site.host(), site.company(), Json.text(r, "Title").strip(),
                        Json.text(r, "PrimaryLocation"), "https://" + site.host() + "/hcmUI/CandidateExperience/en/sites/" + site.siteNumber() + "/job/" + id,
                        description, posted(Json.text(r, "PostedDate"))));
            }
            log.info("Oracle Recruiting {}: {} jobs in India matching your titles", site.company(), found.size());
        }
        return out;
    }

    static java.time.Instant posted(String date) {
        try {
            return date == null ? null : java.time.LocalDate.parse(date.substring(0, 10)).atStartOfDay(java.time.ZoneOffset.UTC).toInstant();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private JsonNode get(String url) {
        try {
            return http.get().uri(URI.create(url)).header("User-Agent", BigEmployers.UA).retrieve().body(JsonNode.class);
        } catch (RestClientException | IllegalArgumentException e) {
            log.debug("Oracle Recruiting {} failed: {}", url, e.getMessage());
            return null;
        }
    }
}
