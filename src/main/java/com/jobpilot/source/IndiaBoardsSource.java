package com.jobpilot.source;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Indian job sites (and Jobspresso for remote) whose search pages can be read without a browser: Shine, Cutshort, Apna,
 * Internshala, Jobspresso. Each job page is read for its title, company, place, date and description (from the page's
 * own job data when it has it). Only titles that could fit you are opened.
 */
@Component
public class IndiaBoardsSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(IndiaBoardsSource.class);
    private static final String UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final int MAX_DETAILS = 600;

    record Board(String name, String base, String search, Pattern link) {
        String url(String words) {
            String slug = words.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
            String first = slug.split("-")[0];
            return search.replace("{first}", first).replace("{slug}", slug).replace("{q}", URLEncoder.encode(words, StandardCharsets.UTF_8));
        }
    }

    static final List<Board> BOARDS = List.of(
            new Board("shine", "https://www.shine.com", "https://www.shine.com/job-search/{slug}-jobs", Pattern.compile("/jobs/[a-z0-9-]+/[a-z0-9-]+/\\d{6,}")),
            new Board("cutshort", "https://cutshort.io", "https://cutshort.io/jobs/{first}-jobs", Pattern.compile("/job/[A-Za-z0-9-]{10,}")),
            new Board("apna", "https://apna.co", "https://apna.co/jobs?search=true&text={q}", Pattern.compile("/job/[a-z0-9-]+/[a-z0-9-]+-\\d{6,}")),
            new Board("internshala", "https://internshala.com", "https://internshala.com/jobs/keywords-{q}/", Pattern.compile("/job/detail/[a-z0-9-]+\\d{6,}")),
            new Board("jobspresso", "https://jobspresso.co", "https://jobspresso.co/remote-work/?search_keywords={q}", Pattern.compile("https://jobspresso\\.co/job/[a-z0-9-]+/?")));

    static final List<String> SEARCHES = List.of("software engineer", "java developer", "python developer", "backend developer",
            "full stack developer", "frontend developer", "react developer", "web developer", "software developer",
            "node js developer", "trainee software engineer", "graduate engineer trainee", "qa automation", "associate software engineer",
            "fresher software", "spring boot developer", "software engineer fresher", "junior developer", "javascript developer",
            "sde", "software engineer intern", "data analyst fresher", "devops engineer fresher", "mern stack developer", "angular developer",
            "django developer", "flutter developer", "android developer", "c++ developer", "test engineer fresher");

    private final Predicate<String> known;
    private final Set<String> checked = ConcurrentHashMap.newKeySet();

    @Autowired
    public IndiaBoardsSource(com.jobpilot.job.JobRepository jobs) {
        this(url -> jobs.existsByUrlContaining(url));
    }

    IndiaBoardsSource(Predicate<String> known) {
        this.known = known;
    }

    @Override
    public String name() {
        return "india-boards";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> words = new ArrayList<>(Profile.lines(profile.getBoardSearches()));
        for (String s : SEARCHES) if (!words.contains(s)) words.add(s);
        // 1. every search page of every site at once: collect job links
        record Hit(Board board, String url, String title) { }
        List<Hit> hits = Collections.synchronizedList(new ArrayList<>());
        Set<String> seen = ConcurrentHashMap.newKeySet();
        List<Runnable> pages = new ArrayList<>();
        for (Board b : BOARDS) for (String w : words) pages.add(() -> {
            Document d = get(b.url(w));
            if (d == null) return;
            for (Element a : d.select("a[href]")) {
                String href = a.attr("abs:href").replaceAll("[?#].*$", "");
                Matcher m = b.link().matcher(href);
                if (!m.find() || !seen.add(href) || checked.contains(href)) continue;
                hits.add(new Hit(b, href, a.text()));
            }
        });
        Parallel.each(pages, 12, Runnable::run);
        // 2. open the ones whose link text or address could be your role, newest sites first, skipping known jobs
        List<Hit> open = hits.stream()
                .filter(h -> JobMatcher.worthOpening(h.title().isBlank() ? h.url().replaceAll(".*/", "").replace('-', ' ') : h.title(), profile)
                        || JobMatcher.worthOpening(h.url().replaceAll("^https?://[^/]+", "").replace('-', ' ').replace('/', ' '), profile))
                .filter(h -> !known.test(h.url()))
                .limit(MAX_DETAILS).toList();
        List<JobPosting> out = Collections.synchronizedList(new ArrayList<>());
        Parallel.each(open, 8, h -> {
            checked.add(h.url());
            JobPosting p = read(h.board(), h.url());
            if (p != null) out.add(p);
        });
        log.info("India boards: {} job links, {} opened, {} read", hits.size(), open.size(), out.size());
        return out;
    }

    private static Document get(String url) {
        try {
            return Jsoup.connect(url).userAgent(UA).timeout(20000).followRedirects(true).ignoreHttpErrors(false).get();
        } catch (java.io.IOException | org.springframework.web.client.RestClientException e) {
            log.debug("{} failed: {}", url, e.getMessage());
            return null;
        }
    }

    /** A job page: its own JobPosting data when it has it, otherwise the visible title, company and text. */
    static JobPosting read(Board b, String url) {
        Document d = get(url);
        if (d == null) return null;
        return parse(b.name(), url, d);
    }

    static JobPosting parse(String source, String url, Document d) {
        String id = url.replaceAll("^https?://[^/]+/", "").replaceAll("/$", "");
        for (Element s : d.select("script[type=application/ld+json]")) {
            try {
                JsonNode root = JSON.readTree(s.data());
                JsonNode j = jobPosting(root);
                if (j == null) continue;
                String title = Json.text(j, "title");
                String company = Json.text(j.path("hiringOrganization"), "name");
                String place = place(j.path("jobLocation"));
                if (j.path("jobLocationType").asString("").contains("TELECOMMUTE")) place = place.isBlank() ? "Remote" : "Remote; " + place;
                String desc = Json.htmlToText(Json.text(j, "description"), true);
                JsonNode exp = j.path("experienceRequirements");
                int months = exp.path("monthsOfExperience").asInt(-1);
                String expText = months < 0 ? "" : months == 0 ? "Experience: 0 years (freshers welcome)\n\n"
                        : months >= 12 ? "Experience required: minimum " + (months / 12) + " years\n\n" : "Experience: 0-1 years\n\n";
                Instant posted = Json.parseInstant(Json.text(j, "datePosted"));
                if (title != null) return new JobPosting(source, id, null, company, title, place, url, expText + (desc == null ? "" : desc), posted);
            } catch (org.springframework.web.client.RestClientException e) {
                // not job data: try the next block
            }
        }
        // no job data: the page itself (Internshala and others)
        String title = d.select("h1").text();
        if (title.isBlank()) return null;
        String company = first(d, ".company_name a, .company-name, .company_name, [class*=company] a, [class*=company]");
        String place = first(d, "#location_names, .location_link, [class*=location]");
        String text = first(d, ".internship_details, .text-container, [class*=description], main, article");
        if (text.isBlank()) text = d.body() == null ? "" : d.body().text();
        if (source.equals("internshala") && !text.toLowerCase(Locale.ROOT).contains("experience")) {
            text = "Experience: 0-1 years (Internshala fresher job)\n\n" + text;
        }
        return new JobPosting(source, id, null, company.isBlank() ? null : company, title, place, url, text, null);
    }

    private static String first(Document d, String css) {
        Element e = d.selectFirst(css);
        return e == null ? "" : e.text().strip();
    }

    private static JsonNode jobPosting(JsonNode n) {
        if (n == null) return null;
        if (n.isArray()) {
            for (JsonNode x : n) { JsonNode j = jobPosting(x); if (j != null) return j; }
            return null;
        }
        if (n.path("@graph").isArray()) return jobPosting(n.path("@graph"));
        return "JobPosting".equals(n.path("@type").asString("")) ? n : null;
    }

    private static String place(JsonNode loc) {
        Set<String> out = new LinkedHashSet<>();
        for (JsonNode l : loc.isArray() ? loc : List.of(loc)) {
            JsonNode a = l.path("address");
            String city = Json.text(a, "addressLocality");
            String country = a.path("addressCountry").isObject() ? Json.text(a.path("addressCountry"), "name") : Json.text(a, "addressCountry");
            if ("IN".equalsIgnoreCase(country) || "IND".equalsIgnoreCase(country)) country = "India";
            String s = String.join(", ", java.util.stream.Stream.of(city, Json.text(a, "addressRegion"), country)
                    .filter(x -> x != null && !x.isBlank()).distinct().toList());
            if (!s.isBlank()) out.add(s);
        }
        return String.join("; ", out);
    }
}
