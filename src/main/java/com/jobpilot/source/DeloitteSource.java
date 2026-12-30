package com.jobpilot.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;

/**
 * Deloitte's India offices (USI, usijobs.deloitte.com): jobs read from the public search pages. Applying needs your
 * own account on Deloitte's career site; the extension fills the form after that.
 */
@Component
public class DeloitteSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(DeloitteSource.class);
    private static final String BASE = "https://usijobs.deloitte.com/en_US/careersUSI/";
    private static final Pattern LINK = Pattern.compile("careersUSI/JobDetail/([A-Za-z0-9-]+)/(\\d+)");
    private static final Pattern TITLE = Pattern.compile("<title>\\s*([^<]+?)\\s*</title>");
    private static final int MAX = 40;

    private final RestClient http;

    public DeloitteSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "deloitte";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        Map<String, String> links = new LinkedHashMap<>(); // id -> slug
        for (String q : BigEmployers.QUERIES) {
            for (int offset = 0; offset < 40; offset += 10) {
                String html = get(BASE + "SearchJobs/?search=" + q.replace(" ", "+") + "&jobOffset=" + offset);
                if (html == null) break;
                int before = links.size();
                Matcher m = LINK.matcher(html);
                while (m.find()) links.putIfAbsent(m.group(2), m.group(1));
                if (links.size() == before) break;
                BigEmployers.pause(500);
            }
        }
        List<JobPosting> out = new ArrayList<>();
        for (Map.Entry<String, String> e : links.entrySet()) {
            // the link's words ("USI-EH27-Associate-Analyst-Audit-L25") are enough to skip jobs that can't match
            String guess = e.getValue().replaceFirst("^USI-[A-Z0-9]+-", "").replace('-', ' ');
            if (!JobMatcher.titleWanted(guess, titles, exclude) || out.size() >= MAX) continue;
            String url = BASE + "JobDetail/" + e.getValue() + "/" + e.getKey();
            String html = get(url);
            JobPosting p = html == null ? null : parse(e.getKey(), url, html);
            if (p != null && JobMatcher.titleWanted(p.title(), titles, exclude)) out.add(p);
            BigEmployers.pause(500);
        }
        log.info("Deloitte USI: {} jobs matching your titles ({} listed)", out.size(), links.size());
        return out;
    }

    static JobPosting parse(String id, String url, String html) {
        Matcher t = TITLE.matcher(html);
        if (!t.find()) return null;
        // "Services Specialist, IT Services: ITAM- Pune -  - 379291" -> the title without the id and trailing dashes
        String title = org.jsoup.parser.Parser.unescapeEntities(t.group(1), false).replaceAll("[\\s-]*\\d{4,}\\s*$", "").replaceAll("[\\s-]+$", "").strip();
        String text = Json.htmlToText(html.replaceAll("(?is)<script.*?</script>|<style.*?</style>|<header.*?</header>|<nav.*?</nav>", ""), false);
        int q = text.indexOf("Qualifications");
        String description = q < 0 ? text : text.substring(Math.max(0, q - 4000), Math.min(text.length(), q + 3000));
        Matcher city = BigEmployers.INDIA.matcher(title + " " + description);
        String place = city.find() ? city.group() + ", India" : "India";
        return new JobPosting("deloitte", id, "deloitte", "Deloitte", title, place, url, description.strip(), null);
    }

    private String get(String url) {
        try {
            return http.get().uri(java.net.URI.create(url)).header("User-Agent", BigEmployers.UA).retrieve().body(String.class);
        } catch (RestClientException e) {
            log.debug("Deloitte {} failed: {}", url, e.getMessage());
            return null;
        }
    }
}
