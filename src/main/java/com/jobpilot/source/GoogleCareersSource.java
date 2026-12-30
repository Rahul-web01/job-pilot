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
 * Google careers: early-career jobs in India, read from the public results pages. Applying needs your own Google
 * account signed in to Google careers; the extension fills the form after that.
 */
@Component
public class GoogleCareersSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(GoogleCareersSource.class);
    private static final String BASE = "https://www.google.com/about/careers/applications/";
    private static final Pattern LINK = Pattern.compile("jobs/results/(\\d{6,})-([a-z0-9-]+)");
    private static final Pattern TITLE = Pattern.compile("<title>([^<]+?)(?:\\s+—\\s+Google Careers)?</title>");
    private static final Pattern PLACE = Pattern.compile("(?:[A-Z][a-zA-Z]+(?: [A-Z][a-zA-Z]+)?, [A-Z][a-zA-Z]+(?: [A-Z][a-zA-Z]+)?, India)");
    private static final int MAX = 40;

    private final RestClient http;

    public GoogleCareersSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "googlecareers";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        Map<String, String> links = new LinkedHashMap<>(); // id -> slug
        for (String level : List.of("EARLY", "INTERN_AND_APPRENTICE")) {
            for (int page = 1; page <= 4; page++) {
                String html = get(BASE + "jobs/results?location=India&target_level=" + level + "&page=" + page);
                if (html == null) break;
                Matcher m = LINK.matcher(html);
                int before = links.size();
                while (m.find()) links.putIfAbsent(m.group(1), m.group(2));
                if (links.size() == before) break;
                BigEmployers.pause(700);
            }
        }
        List<JobPosting> out = new ArrayList<>();
        for (Map.Entry<String, String> e : links.entrySet()) {
            String guess = e.getValue().replace('-', ' ');
            if (!JobMatcher.titleWanted(guess, titles, exclude) || out.size() >= MAX) continue;
            String url = BASE + "jobs/results/" + e.getKey() + "-" + e.getValue();
            String html = get(url);
            if (html == null) continue;
            JobPosting p = parse(e.getKey(), url, html);
            if (p != null && JobMatcher.titleWanted(p.title(), titles, exclude)) out.add(p);
            BigEmployers.pause(700);
        }
        log.info("Google careers: {} early-career jobs in India matching your titles ({} listed)", out.size(), links.size());
        return out;
    }

    static JobPosting parse(String id, String url, String html) {
        Matcher t = TITLE.matcher(html);
        if (!t.find()) return null;
        String text = Json.htmlToText(html.replaceAll("(?is)<script.*?</script>|<style.*?</style>", ""), false);
        int from = text.indexOf("Minimum qualifications");
        int to = text.indexOf("Information collected and processed");
        String description = from < 0 ? "" : text.substring(from, to > from ? to : Math.min(text.length(), from + 6000));
        List<String> places = new ArrayList<>();
        Matcher pm = PLACE.matcher(text);
        while (pm.find() && places.size() < 4) if (!places.contains(pm.group())) places.add(pm.group());
        return new JobPosting("googlecareers", id, "google", "Google", org.jsoup.parser.Parser.unescapeEntities(t.group(1).strip(), false),
                places.isEmpty() ? "India" : String.join("; ", places), url, description.strip(), null);
    }

    private String get(String url) {
        try {
            return http.get().uri(java.net.URI.create(url)).header("User-Agent", BigEmployers.UA).retrieve().body(String.class);
        } catch (RestClientException e) {
            log.debug("Google careers {} failed: {}", url, e.getMessage());
            return null;
        }
    }
}
