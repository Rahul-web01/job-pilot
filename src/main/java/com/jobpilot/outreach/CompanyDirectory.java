package com.jobpilot.outreach;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Tech companies to email with an open application, independent of job posts: the free public Y Combinator company
 * directory (active companies in India, and hiring companies that are fully remote). Each company becomes a hidden
 * PROSPECT entry with its website and one-line description, so the email finder can look for its published HR inbox.
 */
@Service
public class CompanyDirectory {

    private static final Logger log = LoggerFactory.getLogger(CompanyDirectory.class);
    static final String ALL = "https://yc-oss.github.io/api/companies/all.json";
    static final String HIRING = "https://yc-oss.github.io/api/companies/hiring.json";
    static final String TITLE = "Software Engineer – Fresher (open application)";

    private final JobRepository jobs;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ObjectMapper json = new ObjectMapper();

    public CompanyDirectory(JobRepository jobs) {
        this.jobs = jobs;
    }

    /** Adds companies not seen before. Returns how many were added. */
    public synchronized int importCompanies() {
        Set<String> known = new HashSet<>();
        jobs.findAll().forEach(j -> {
            known.add(norm(j.getCompany()));
            if (j.getCompanyDomain() != null) {
                known.add(j.getCompanyDomain().toLowerCase(Locale.ROOT));
            }
        });
        int added = 0;
        for (String url : List.of(ALL, HIRING)) {
            JsonNode list = fetch(url);
            if (list == null) {
                continue;
            }
            for (JsonNode c : list) {
                if (!wanted(c, url.equals(HIRING))) {
                    continue;
                }
                String domain = domain(c.path("website").asString(""));
                String name = c.path("name").asString("").strip();
                if (domain == null || name.isEmpty() || known.contains(domain) || known.contains(norm(name))) {
                    continue;
                }
                known.add(domain);
                known.add(norm(name));
                jobs.save(prospect(c, name, domain));
                added++;
            }
        }
        log.info("Company directory: {} new companies to look for HR emails at", added);
        return added;
    }

    /** Active software companies in India, or hiring companies that work fully remote. */
    static boolean wanted(JsonNode c, boolean hiringList) {
        if (!"Active".equals(c.path("status").asString(""))) {
            return false;
        }
        String regions = c.path("regions").toString();
        boolean india = regions.contains("\"India\"");
        boolean remote = hiringList && regions.contains("Fully Remote");
        if (!india && !remote) {
            return false;
        }
        String what = (c.path("industry").asString("") + " " + c.path("tags").toString()).toLowerCase(Locale.ROOT);
        return !what.matches(".*\\b(hardware|biotech|healthcare services|manufacturing|real estate|food)\\b.*") || what.contains("software");
    }

    private static Job prospect(JsonNode c, String name, String domain) {
        Job j = new Job();
        j.setExternalKey("directory:" + c.path("slug").asString(domain));
        j.setSource("directory");
        j.setCompany(name);
        j.setTitle(TITLE);
        j.setLocation(c.path("all_locations").asString(""));
        j.setUrl(c.path("website").asString(""));
        j.setDescription(c.path("long_description").asString(c.path("one_liner").asString("")));
        j.setCompanyDomain(domain);
        j.setCompanyAbout(c.path("one_liner").asString(""));
        j.setStatus(JobStatus.PROSPECT);
        j.setFoundAt(Instant.now());
        j.setScore(0);
        return j;
    }

    private JsonNode fetch(String url) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? json.readTree(r.body()) : null;
        } catch (java.io.IOException e) {
            log.warn("Company directory {} unavailable: {}", url, e.getMessage());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    static String domain(String website) {
        if (website == null || website.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(website.strip().contains("://") ? website.strip() : "https://" + website.strip()).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }
}
