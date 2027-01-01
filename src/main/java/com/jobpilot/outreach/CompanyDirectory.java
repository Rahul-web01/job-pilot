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
                if (save(prospect(c, name, domain))) added++;
            }
        }
        added += importRemoteInTech(known);
        added += importHiringWithoutWhiteboards(known);
        log.info("Company directory: {} new companies to look for HR emails at", added);
        return added;
    }

    static final String RIT_TREE = "https://api.github.com/repos/remoteintech/remote-jobs/git/trees/main?recursive=1";
    static final String RIT_RAW = "https://raw.githubusercontent.com/remoteintech/remote-jobs/main/";

    /** The free community list of remote-friendly tech companies (remoteintech.company): one Markdown file per company. */
    int importRemoteInTech(Set<String> known) {
        JsonNode tree = fetch(RIT_TREE);
        if (tree == null) {
            return 0;
        }
        int added = 0;
        for (JsonNode f : tree.path("tree")) {
            String path = f.path("path").asString("");
            if (!path.matches("src/companies/[^/]+\\.md")) {
                continue;
            }
            // skip a company already known by its file name before fetching it
            String slug = path.substring("src/companies/".length(), path.length() - 3);
            if (known.contains(norm(slug)) || known.contains("rit:" + slug)) {
                continue;
            }
            Job j = remoteInTechProspect(slug, fetchText(RIT_RAW + path));
            if (j == null || known.contains(j.getCompanyDomain()) || known.contains(norm(j.getCompany()))) {
                continue;
            }
            known.add(j.getCompanyDomain());
            known.add(norm(j.getCompany()));
            if (save(j)) added++;
        }
        return added;
    }

    /** A company file's front matter (title, website, region, remote_policy) and blurb as a hidden prospect. */
    static Job remoteInTechProspect(String slug, String md) {
        if (md == null || !md.startsWith("---")) {
            return null;
        }
        int end = md.indexOf("\n---", 3);
        if (end < 0) {
            return null;
        }
        String head = md.substring(3, end);
        String name = field(head, "title");
        String domain = domain(field(head, "website"));
        if (name.isEmpty() || domain == null) {
            return null;
        }
        String blurb = md.substring(end + 4).replaceAll("(?s)^.*?## Company blurb\\s*", "").replaceAll("(?s)\\n## .*", "")
                .replaceAll("\\[([^]]*)]\\([^)]*\\)", "$1").strip();
        Job j = new Job();
        j.setExternalKey("directory:rit:" + slug);
        j.setSource("directory");
        j.setCompany(name);
        j.setTitle(TITLE);
        j.setLocation(cut(("Remote " + field(head, "region")).strip(), 255));
        j.setUrl(field(head, "website"));
        j.setDescription(blurb.length() > 3000 ? blurb.substring(0, 3000) : blurb);
        j.setCompanyDomain(domain);
        j.setCompanyAbout(blurb.length() > 200 ? blurb.substring(0, 200) : blurb);
        j.setStatus(JobStatus.PROSPECT);
        j.setFoundAt(Instant.now());
        j.setScore(0);
        return j;
    }

    private static String field(String head, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^" + key + ":\\s*\"?([^\"\\n]*)\"?\\s*$").matcher(head);
        return m.find() ? m.group(1).strip() : "";
    }

    private String fetchText(String url) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? r.body() : null;
        } catch (java.io.IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    static final String HWW = "https://raw.githubusercontent.com/poteto/hiring-without-whiteboards/main/README.md";
    private static final java.util.regex.Pattern HWW_LINE = java.util.regex.Pattern.compile("(?m)^- \\[([^]]+)]\\((https?://[^)\\s]+)\\)\\s*\\|\\s*([^|\\n]*)");
    /** Job-board hosts: a careers link there doesn't name the company's own website. */
    private static final java.util.regex.Pattern ATS_HOST = java.util.regex.Pattern.compile(
            ".*(greenhouse|lever\\.co|ashbyhq|workable|rippling|smartrecruiters|recruitee|breezy|bamboohr|jobvite|myworkdayjobs|notion\\.site|angel\\.co|wellfound|github\\.(com|io)|linkedin).*");

    /** The public "hiring without whiteboards" list: tech companies, kept when they hire remotely or in India. */
    int importHiringWithoutWhiteboards(Set<String> known) {
        String md = fetchText(HWW);
        if (md == null) {
            return 0;
        }
        int added = 0;
        for (Job j : hwwProspects(md)) {
            if (known.contains(j.getCompanyDomain()) || known.contains(norm(j.getCompany()))) {
                continue;
            }
            known.add(j.getCompanyDomain());
            known.add(norm(j.getCompany()));
            if (save(j)) added++;
        }
        return added;
    }

    static List<Job> hwwProspects(String md) {
        List<Job> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = HWW_LINE.matcher(md);
        while (m.find()) {
            String name = m.group(1).strip(), url = m.group(2).strip(), place = m.group(3).strip();
            String domain = domain(url);
            if (domain == null || ATS_HOST.matcher(domain).matches() || !place.toLowerCase(Locale.ROOT).matches(".*(remote|india).*")) {
                continue;
            }
            Job j = new Job();
            j.setExternalKey("directory:hww:" + domain);
            j.setSource("directory");
            j.setCompany(name);
            j.setTitle(TITLE);
            j.setLocation(cut(place, 255));
            j.setUrl("https://" + domain + "/");
            j.setDescription(name + " is a tech company hiring in " + place + ".");
            j.setCompanyDomain(domain);
            j.setCompanyAbout("");
            j.setStatus(JobStatus.PROSPECT);
            j.setFoundAt(Instant.now());
            j.setScore(0);
            out.add(j);
        }
        return out;
    }

    /** Active software companies in India, or companies that hire remotely. */
    static boolean wanted(JsonNode c, boolean hiringList) {
        if (!"Active".equals(c.path("status").asString(""))) {
            return false;
        }
        String regions = c.path("regions").toString();
        boolean india = regions.contains("\"India\"");
        // any company that hires remotely (its regions list "Remote" or "Fully Remote"), hiring right now or not
        boolean remote = regions.contains("Remote");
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
        j.setLocation(cut(c.path("all_locations").asString(""), 255));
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

    /** One company that doesn't fit (an odd field) is skipped, not the end of the import. */
    private boolean save(Job j) {
        try {
            jobs.save(j);
            return true;
        } catch (RuntimeException e) {
            log.warn("Company directory: skipped {} ({})", j.getCompany(), e.getMessage());
            return false;
        }
    }

    static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }
}
