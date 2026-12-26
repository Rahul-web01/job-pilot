package com.jobpilot.source;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.ProfileService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Finds the company-site job boards (Greenhouse, Lever, Ashby, SmartRecruiters, Keka) of companies that hire in India,
 * by asking each ATS's public API whether a board exists under the company's likely name. Boards found are added to
 * your company lists, so every search reads those companies' own openings (and their forms send confirmations).
 * Companies are checked once; the list of checked ones is kept in data/ats-probed.txt.
 */
@Service
public class AtsProber {

    private static final Logger log = LoggerFactory.getLogger(AtsProber.class);
    static final int AT_ONCE = 24;

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    public AtsProber(JobRepository jobs, ProfileService profiles) {
        this.jobs = jobs;
        this.profiles = profiles;
    }

    /** Weekly, and once a few minutes after start: new companies keep arriving from searches and the directory. */
    @Scheduled(initialDelay = 5 * 60_000, fixedDelay = 7L * 24 * 60 * 60_000)
    public void scheduled() {
        probeAll();
    }

    public synchronized int probeAll() {
        Path file = profiles.dataDir().resolve("ats-probed.txt");
        Set<String> done = new LinkedHashSet<>();
        try {
            if (Files.exists(file)) {
                done.addAll(Files.readAllLines(file));
            }
        } catch (IOException e) {
            log.warn("Couldn't read {}: {}", file, e.getMessage());
        }
        Map<String, Set<String>> companies = new LinkedHashMap<>();
        for (Job j : jobs.findAll()) {
            boolean india = j.getLocation() != null && j.getLocation().toLowerCase(Locale.ROOT).matches(".*\\b(india|bengaluru|bangalore|"
                    + "hyderabad|pune|chennai|gurgaon|gurugram|noida|delhi|mumbai|kolkata|ahmedabad|jaipur|indore|kochi|lucknow|remote)\\b.*");
            if (j.getCompany() == null || !(india || j.getStatus() == JobStatus.PROSPECT)) {
                continue;
            }
            String key = norm(j.getCompany());
            if (key.length() < 2 || done.contains(key)) {
                continue;
            }
            companies.computeIfAbsent(key, k -> new LinkedHashSet<>()).addAll(slugs(j.getCompany(), j.getCompanyDomain()));
        }
        List<Map.Entry<String, String>> found = Collections.synchronizedList(new ArrayList<>());
        Parallel.each(new ArrayList<>(companies.entrySet()), AT_ONCE, (Map.Entry<String, Set<String>> c) -> {
            for (String slug : c.getValue()) {
                String board = probe(slug);
                if (board != null) {
                    found.add(Map.entry(board, slug));
                    break;
                }
            }
        });
        var added = profiles.addCompanies(found);
        done.addAll(companies.keySet());
        try {
            Files.write(file, done);
        } catch (IOException e) {
            log.warn("Couldn't save {}: {}", file, e.getMessage());
        }
        log.info("ATS check: {} companies checked, {} company job boards added: {}", companies.size(), added.size(), added);
        return added.size();
    }

    /** Which ATS has a live board under this name, or null. */
    String probe(String slug) {
        if (ok("https://boards-api.greenhouse.io/v1/boards/" + slug + "/jobs", "\"jobs\"")) {
            return "GREENHOUSE";
        }
        if (ok("https://api.lever.co/v0/postings/" + slug + "?mode=json&limit=1", "[")) {
            return "LEVER";
        }
        if (ok("https://api.ashbyhq.com/posting-api/job-board/" + slug, "\"jobs\"")) {
            return "ASHBY";
        }
        String sr = get("https://api.smartrecruiters.com/v1/companies/" + slug + "/postings?limit=1");
        if (sr != null && sr.matches("(?s).*\"totalFound\"\\s*:\\s*[1-9].*")) {
            return "SMARTRECRUITERS";
        }
        String keka = get("https://" + slug + ".keka.com/careers/");
        if (keka != null && keka.contains("embedjobs") || keka != null && keka.matches("(?s).*[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}.*")
                && keka.toLowerCase(Locale.ROOT).contains("career")) {
            return "KEKA";
        }
        return null;
    }

    private boolean ok(String url, String mustContain) {
        String body = get(url);
        return body != null && body.contains(mustContain);
    }

    private String get(String url) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "JobPilot/0.1 (personal job search)").GET().build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? r.body() : null;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Likely board names: the website's name ("razorpay.com" → razorpay), the company name without spaces, with dashes. */
    static List<String> slugs(String company, String domain) {
        Set<String> out = new LinkedHashSet<>();
        if (domain != null && !domain.isBlank()) {
            out.add(domain.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "").split("\\.")[0]);
        }
        String base = company.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(private|pvt|limited|ltd|llp|inc|technologies|technology|solutions|software|india|labs)\\b\\.?", " ")
                .replaceAll("[^a-z0-9 ]", " ").strip().replaceAll("\\s+", " ");
        if (!base.isEmpty()) {
            out.add(base.replace(" ", ""));
            out.add(base.replace(" ", "-"));
        }
        out.removeIf(s -> s.length() < 3);
        return new ArrayList<>(out);
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }
}
