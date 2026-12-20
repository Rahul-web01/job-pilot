package com.jobpilot.apply;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.job.TaskState;
import com.jobpilot.tailor.TailorService;

/**
 * "Apply to these links": you paste application links, JobPilot reads each page, saves it as a shortlisted job,
 * tailors your resume and cover letter for it, then asks the Autofill extension to fill and submit it.
 */
@Service
public class LinkApplyService {

    private static final Logger log = LoggerFactory.getLogger(LinkApplyService.class);
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+");
    static final int MAX_LINKS = 300;
    /** Pages read at the same time when many links are added at once. */
    static final int READ_AT_ONCE = 8;

    private final JobRepository jobs;
    private final TailorService tailor;
    private final com.jobpilot.source.CompanyDiscovery discovery;
    /** Hands finished jobs to the extension (set by the web layer, which owns the extension's run queue). */
    private volatile Consumer<List<Long>> sendToExtension = ids -> { };

    private final com.jobpilot.profile.ProfileService profiles;

    public LinkApplyService(JobRepository jobs, TailorService tailor, com.jobpilot.source.CompanyDiscovery discovery,
            com.jobpilot.profile.ProfileService profiles) {
        this.profiles = profiles;
        this.discovery = discovery;
        this.jobs = jobs;
        this.tailor = tailor;
    }

    public void onReady(Consumer<List<Long>> sendToExtension) {
        this.sendToExtension = sendToExtension;
    }

    /** Jobs found by the extension on a job site (LinkedIn, Naukri, Wellfound): tailored, then applied to, one by one. */
    public void tailorAndSend(List<Long> ids) {
        if (!ids.isEmpty()) {
            Thread.ofVirtual().name("board-jobs").start(() -> tailorThenApply(ids));
        }
    }

    public record Added(List<Job> jobs, List<String> problems) {
    }

    /** Every distinct http(s) link in the text, without trailing punctuation, at most {@link #MAX_LINKS}. */
    static List<String> links(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = URL.matcher(text == null ? "" : text);
        while (m.find() && out.size() < MAX_LINKS) {
            out.add(m.group().replaceAll("[).,;]+$", ""));
        }
        return new ArrayList<>(out);
    }

    /**
     * Saves the links as jobs and sends them to the extension. Pages are read 8 at a time in the background, so even
     * 300 links return at once; a page that can't be read is still added (the extension reads it in Chrome).
     */
    public Added add(String text) {
        List<String> all = links(text);
        List<String> problems = new ArrayList<>();
        List<String> todo = new ArrayList<>();
        for (String link : all) {
            Job known = jobs.findByExternalKey("link:" + link).orElse(null);
            if (known != null && known.getStatus() == JobStatus.APPLIED) {
                problems.add(link + ": you already applied to this one.");
            } else {
                todo.add(link);
            }
        }
        List<Job> placeholders = new ArrayList<>();
        for (String link : todo) {
            Job j = new Job();
            j.setExternalKey("link:" + link);
            j.setUrl(link);
            placeholders.add(j);
        }
        if (!todo.isEmpty()) {
            Thread.ofVirtual().name("apply-links").start(() -> readAll(todo));
        }
        return new Added(placeholders, problems);
    }

    private void readAll(List<String> todo) {
        java.util.concurrent.Semaphore gate = new java.util.concurrent.Semaphore(READ_AT_ONCE);
        List<Long> ids = java.util.Collections.synchronizedList(new ArrayList<>());
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (String link : todo) {
                pool.submit(() -> {
                    gate.acquireUninterruptibly();
                    try {
                        Long id = saveOne(link);
                        if (id != null) ids.add(id);
                    } finally {
                        gate.release();
                    }
                });
            }
        }
        tailorThenApply(new ArrayList<>(ids));
    }

    private synchronized Long saveJob(Job job) {
        return jobs.save(job).getId();
    }

    private Long saveOne(String link) {
        try {
            discovery.learn(link);
        } catch (Exception e) {
            // only a hint for later searches
        }
        try {
            Job job = jobs.findByExternalKey("link:" + link).orElse(null);
            if (job == null) {
                Document page;
                try {
                    page = fetch(link);
                } catch (Exception e) {
                    // blocked for scripts (or slow): the extension opens it in Chrome like a person would
                    log.info("Couldn't read {} ({}); adding it anyway", link, e.getMessage());
                    page = Jsoup.parse("<html><head></head><body></body></html>", link);
                }
                job = fromPage(link, page);
            } else {
                job.setStatus(JobStatus.SHORTLISTED);
                job.setStatusChangedAt(Instant.now());
                job.setExtensionTriedAt(null);
            }
            return saveJob(job);
        } catch (Exception e) {
            log.warn("Couldn't add {}: {}", link, e.getMessage());
            return null;
        }
    }

    /**
     * A page you're on in Chrome that JobPilot doesn't know yet ("Do this tab" on any site): saved as a shortlisted job
     * from what the extension read on the page, ready to fill right away with your main resume (no tailoring wait).
     */
    public Job fromBrowser(String url, String title, String text) {
        String link = url == null ? "" : url.strip();
        discovery.learn(link);
        Job existing = jobs.findByExternalKey("link:" + link).orElse(null);
        if (existing != null) {
            return existing;
        }
        Document page = Jsoup.parse("<html><head><title></title></head><body></body></html>", link);
        page.title(title == null ? "" : title);
        page.body().appendText(text == null ? "" : text);
        Job job = fromPage(link, page);
        return jobs.save(job);
    }

    /** One at a time: tailor (unless already done), then hand it to the extension right away. */
    /**
     * With auto-tailoring on, each job is tailored first (and sent even if tailoring fails); with it off, all jobs go
     * to the extension at once with your original resume.
     */
    private void tailorThenApply(List<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        if (!profiles.get().isAutoTailor()) {
            for (int i = 0; i < ids.size(); i += 60) {
                sendToExtension.accept(ids.subList(i, Math.min(ids.size(), i + 60)));
            }
            return;
        }
        for (Long id : ids) {
            try {
                Job job = jobs.findById(id).orElse(null);
                if (job == null) {
                    continue;
                }
                if (job.getTailorState() != TaskState.DONE) {
                    tailor.tailorNow(id);
                }
            } catch (Exception e) {
                log.warn("Tailoring the linked job {} failed: {}", id, e.getMessage());
            }
            sendToExtension.accept(List.of(id));
        }
    }

    private static Document fetch(String link) throws java.io.IOException {
        return Jsoup.connect(link)
                .userAgent("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36")
                .timeout(15_000)
                .followRedirects(true)
                .get();
    }

    /** The job as the page describes it; names fall back to the address when a page says little. */
    static Job fromPage(String link, Document page) {
        String host = host(link);
        String title = stripSiteSuffix(first(meta(page, "og:title"), page.title(), "Job at " + host));
        String site = meta(page, "og:site_name");
        String company = first(site == null || PLATFORMS.matcher(site).find() ? null : site, companyFromAddress(link), companyFromTitle(title), host);
        page.select("script, style, noscript, svg, nav, footer, header").remove();
        String text = page.body() == null ? "" : page.body().wholeText().replaceAll("[ \\t]+", " ").replaceAll("\\n\\s*\\n+", "\n\n").strip();
        String description = first(meta(page, "og:description"), meta(page, "description"), "") + "\n\n" + text;

        Job job = new Job();
        job.setExternalKey("link:" + link);
        job.setFingerprint(("link|" + link).substring(0, Math.min(600, link.length() + 5)));
        job.setSource("link");
        job.setBoard(host);
        job.setCompany(cut(company, 255));
        job.setTitle(cut(cleanTitle(title, company), 255));
        job.setLocation(cut(locationFrom(text), 255));
        job.setUrl(cut(link, 1000));
        job.setDescription(cut(description.strip(), 20_000));
        job.setFoundAt(Instant.now());
        job.setStatusChangedAt(Instant.now());
        job.setScore(100); // you picked it yourself
        job.setStatus(JobStatus.SHORTLISTED);
        return job;
    }

    /** Job boards and ATS names that pages give as their "site": not the company you'd be working for. */
    static final Pattern PLATFORMS = Pattern.compile("(?i)manatal|workable|lever|greenhouse|smartrecruiters|ashby|keka|zoho|"
            + "breezy|recruitee|indeed|linkedin|naukri|careers?[- ]page|job board");

    /** Drops endings like " | Career Page", " - Careers", " | Jobs by Workable" that pages add to the title. */
    static String stripSiteSuffix(String title) {
        Pattern suffix = Pattern.compile("(?i)\\s*[|\\-–—]\\s*(career page|careers?|jobs?( by \\w+)?|job board|apply( now)?|"
                + "manatal|workable|lever|greenhouse|smartrecruiters|ashby|keka|zoho|breezy|recruitee)\\s*$");
        String t = title.strip();
        String before;
        do {
            before = t;
            t = suffix.matcher(t).replaceAll("").strip();
        } while (!t.equals(before));
        return t.isBlank() ? title.strip() : t;
    }

    /** The company in a hiring site's address: labcorp.wd1.myworkdayjobs.com, jobs.lever.co/hevodata, boards.greenhouse.io/acme... */
    public static String companyFromAddress(String link) {
        java.util.regex.Matcher m = Pattern.compile("(?i)^https?://(?:"
                + "([a-z0-9-]+)\\.wd\\d+\\.myworkdayjobs\\.com"
                + "|(?:jobs\\.lever\\.co|(?:job-)?boards\\.greenhouse\\.io|jobs\\.ashbyhq\\.com|apply\\.workable\\.com|(?:www\\.)?careers-page\\.com|jobs\\.smartrecruiters\\.com)/([a-z0-9_.-]+)"
                + "|([a-z0-9-]+)\\.(?:zohorecruit\\.(?:com|in)|keka\\.com|breezy\\.hr|recruitee\\.com|pinpointhq\\.com))").matcher(link == null ? "" : link);
        if (!m.find()) {
            return null;
        }
        String slug = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
        if (slug == null || slug.matches("(?i)embed|job_app|careers?|jobs?|en-us|external")) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        for (String w : slug.replaceAll("-\\d+$", "").split("[-_.]+")) {
            if (!w.isEmpty()) {
                b.append(b.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return b.toString();
    }

    /** "Java Developer - Supersourcing" → Supersourcing; "Software Engineer at Acme" → Acme. */
    static String companyFromTitle(String title) {
        if (title == null) {
            return null;
        }
        Matcher at = Pattern.compile("(?i)\\bat\\s+([^|\\-–—]+)$").matcher(title.strip());
        if (at.find()) {
            return at.group(1).strip();
        }
        String[] parts = title.split("\\s+[|\\-–—]\\s+");
        return parts.length > 1 ? parts[parts.length - 1].strip() : null;
    }

    /** The job title without the company part that pages add ("Java Developer - Supersourcing" → Java Developer). */
    static String cleanTitle(String title, String company) {
        String t = title.strip();
        if (company != null && !company.isBlank()) {
            t = t.replaceAll("(?i)\\s+(at|[|\\-–—])\\s+" + Pattern.quote(company) + "\\s*$", "");
        }
        return t.isBlank() ? title.strip() : t;
    }

    /** The first Indian city or "Remote" the page mentions, so place rules still apply; empty when it says none. */
    static String locationFrom(String text) {
        Matcher m = Pattern.compile("(?i)\\b(remote|work from home|hyderabad|pune|chennai|noida|gurugram|gurgaon|delhi|kolkata|ahmedabad|jaipur|"
                + "indore|lucknow|kochi|coimbatore|chandigarh|bangalore|bengaluru|mumbai)\\b").matcher(text == null ? "" : text);
        if (!m.find()) {
            return "India";
        }
        String place = m.group(1).toLowerCase(Locale.ROOT);
        return place.startsWith("remote") || place.startsWith("work from") ? "Remote (India)"
                : Character.toUpperCase(place.charAt(0)) + place.substring(1) + ", India";
    }

    private static String meta(Document page, String name) {
        var el = page.selectFirst("meta[property=" + name + "], meta[name=" + name + "]");
        String v = el == null ? null : el.attr("content");
        return v == null || v.isBlank() ? null : v.strip();
    }

    private static String host(String link) {
        try {
            String h = URI.create(link).getHost();
            return h == null ? link : h.replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return link;
        }
    }

    private static String first(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.strip();
            }
        }
        return "";
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
