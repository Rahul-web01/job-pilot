package com.jobpilot.source;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/**
 * Company career pages on Keka (&lt;name&gt;.keka.com/careers), used by many Indian startups.
 * The page holds the company's id; its job list comes from the same public API the page itself calls.
 * Applying needs no account or OTP.
 */
@Component
public class KekaSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(KekaSource.class);
    private static final Pattern ORG_ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern NUMBER = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private final RestClient http;

    public KekaSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "keka";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<JobPosting> out = java.util.Collections.synchronizedList(new ArrayList<>());
        Parallel.each(Profile.lines(profile.getKekaCompanies()), (String company) -> {
            try {
                String page = http.get().uri("https://{c}.keka.com/careers/", company).retrieve().body(String.class);
                Matcher m = page == null ? null : ORG_ID.matcher(page);
                if (m == null || !m.find()) {
                    log.warn("Keka company '{}': no careers page found", company);
                    return;
                }
                JsonNode root = http.get()
                        .uri("https://{c}.keka.com/careers/api/embedjobs/default/active/{org}", company, m.group())
                        .retrieve()
                        .body(JsonNode.class);
                if (root != null) {
                    out.addAll(parse(root, company));
                }
            } catch (org.springframework.web.client.RestClientException e) {
                log.warn("Keka company '{}' failed: {}", company, e.getMessage());
            }
        });
        return out;
    }

    static List<JobPosting> parse(JsonNode root, String company) {
        List<JobPosting> out = new ArrayList<>();
        for (JsonNode j : root) {
            String id = Json.text(j, "id");
            String description = Json.htmlToText(Json.text(j, "description"), false);
            String experience = experienceLine(Json.text(j, "experience"));
            if (experience != null) {
                description = experience + "\n\n" + (description == null ? "" : description);
            }
            out.add(new JobPosting(
                    "keka",
                    id,
                    company,
                    AshbySource.company(company),
                    Json.text(j, "title"),
                    location(j),
                    "https://" + company + ".keka.com/careers/jobdetails/" + id,
                    description,
                    Json.parseInstant(Json.text(j, "publishedOn"))));
        }
        return out;
    }

    /** "Hyderabad, India; Pune, India". */
    static String location(JsonNode j) {
        List<String> parts = new ArrayList<>();
        for (JsonNode l : j.path("jobLocations")) {
            String city = Json.text(l, "city");
            String name = city != null && !city.isBlank() ? city : Json.text(l, "name");
            String country = Json.text(l, "countryName");
            if (name == null || name.isBlank()) {
                continue;
            }
            parts.add(country != null && !country.isBlank() && !name.toLowerCase(Locale.ROOT).contains(country.toLowerCase(Locale.ROOT))
                    ? name + ", " + country : name);
        }
        return String.join("; ", parts);
    }

    /**
     * Keka's experience box ("0-1", "1.5 Yrs - 3 Yrs") as a sentence the matcher reads the same way as a job post:
     * "Experience: 1 to 3 years of experience."
     */
    static String experienceLine(String experience) {
        if (experience == null || experience.isBlank()) {
            return null;
        }
        Matcher m = NUMBER.matcher(experience);
        List<Integer> nums = new ArrayList<>();
        while (m.find() && nums.size() < 2) {
            nums.add((int) Math.floor(Double.parseDouble(m.group(1))));
        }
        if (nums.isEmpty()) {
            return null;
        }
        return nums.size() == 1 ? "Experience: " + nums.get(0) + " years of experience."
                : "Experience: " + nums.get(0) + " to " + nums.get(1) + " years of experience.";
    }
}
