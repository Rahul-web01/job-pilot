package com.jobpilot.source;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.BoardSearch;
import com.jobpilot.search.JobMatcher;

/**
 * LinkedIn jobs from its public (signed-out) job list, so searching doesn't depend on LinkedIn's changing signed-in
 * pages. Only entry-level and internship jobs from the last 14 days in India, and only jobs that apply on the
 * company's own site: Easy Apply jobs are left out. Applying still happens in your Chrome (the extension presses
 * "Apply on company website").
 */
@Component
public class LinkedInGuestSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(LinkedInGuestSource.class);
    private static final String UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final String LIST = "https://www.linkedin.com/jobs-guest/jobs/api/seeMoreJobPostings/search?location=India"
            + "&f_TPR=r1209600&f_E=1%2C2&keywords=";
    private static final String POSTING = "https://www.linkedin.com/jobs-guest/jobs/api/jobPosting/";
    static final int PAGES = 3;
    /** LinkedIn's "Remote" workplace filter. */
    static final String REMOTE = "&f_WT=2";
    /** Job pages read per search round: LinkedIn slows down (429) anyone reading faster than a person. */
    static final int MAX_POSTINGS = 260;
    private static final Pattern ID = Pattern.compile("jobPosting:(\\d+)");

    @Override
    public String name() {
        return "linkedin";
    }

    record Card(String id, String title, String company, String location, String date) {
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> words = Profile.lines(profile.getBoardSearches());
        if (words.isEmpty()) {
            words = BoardSearch.DEFAULT_SEARCHES;
        }
        Map<String, Card> cards = Collections.synchronizedMap(new LinkedHashMap<>());
        // each search twice: all jobs in India, and remote jobs open to people in India (LinkedIn's "Remote" filter)
        List<String> searches = new ArrayList<>();
        for (String w : words) {
            String q = java.net.URLEncoder.encode(w, java.nio.charset.StandardCharsets.UTF_8);
            searches.add(q);
            searches.add(q + REMOTE);
        }
        // stops reading in time to hand back what it has: the search gives each source 12 minutes, then drops it
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(10).toNanos();
        long listsUntil = System.nanoTime() + java.time.Duration.ofMinutes(4).toNanos();
        Parallel.each(searches, 1, (String q) -> {
            for (int page = 0; page < PAGES && System.nanoTime() < listsUntil; page++) {
                Document d = get(LIST + q + "&start=" + page * 10);
                if (d == null) {
                    return;
                }
                List<Card> found = cards(d);
                found.forEach(c -> cards.putIfAbsent(c.id(), c));
                if (found.size() < 10) {
                    return;
                }
            }
        });
        List<Card> todo = new ArrayList<>(cards.values()).stream()
                .filter(c -> c.title() != null && JobMatcher.worthOpening(c.title(), profile)).limit(MAX_POSTINGS).toList();
        List<JobPosting> out = Collections.synchronizedList(new ArrayList<>());
        int[] easy = {0};
        Parallel.each(todo, 2, (Card c) -> {
            if (System.nanoTime() > deadline) {
                return;
            }
            Document d = get(POSTING + c.id());
            if (d == null) {
                return;
            }
            if (!offsite(d)) { // Easy Apply: not used
                synchronized (easy) {
                    easy[0]++;
                }
                return;
            }
            Element body = d.selectFirst(".show-more-less-html__markup, .description__text");
            out.add(new JobPosting("linkedin", c.id(), "linkedin", c.company() == null || c.company().isBlank() ? "Unknown company" : c.company(),
                    c.title(), c.location(), "https://www.linkedin.com/jobs/view/" + c.id() + "/", body == null ? "" : body.text(),
                    posted(c.date())));
        });
        log.info("linkedin (public list): {} cards, {} worth opening, {} apply on company site, {} Easy Apply left out",
                cards.size(), todo.size(), out.size(), easy[0]);
        return out;
    }

    /** True when the job applies on the company's own site (LinkedIn shows "Apply" with an off-site icon). */
    static boolean offsite(Document d) {
        return d.html().contains("offsite-apply");
    }

    static List<Card> cards(Document d) {
        List<Card> out = new ArrayList<>();
        for (Element li : d.select("li")) {
            Element card = li.selectFirst("[data-entity-urn]");
            Matcher m = ID.matcher(card == null ? li.html() : card.attr("data-entity-urn"));
            if (!m.find()) {
                continue;
            }
            Element time = li.selectFirst("time[datetime]");
            out.add(new Card(m.group(1), text(li, ".base-search-card__title"), text(li, ".base-search-card__subtitle"),
                    text(li, ".job-search-card__location"), time == null ? null : time.attr("datetime")));
        }
        return out;
    }

    private static String text(Element e, String css) {
        Element x = e.selectFirst(css);
        return x == null ? null : x.text().strip();
    }

    static java.time.Instant posted(String date) {
        try {
            return date == null ? null : LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    /** One page, waiting and trying again once when LinkedIn says "too many requests". */
    private static Document get(String url) {
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                Thread.sleep(1500 + (long) (Math.random() * 1500));
                return Jsoup.connect(url).userAgent(UA).timeout(20_000).get();
            } catch (org.jsoup.HttpStatusException e) {
                if (e.getStatusCode() != 429) {
                    return null;
                }
                try {
                    Thread.sleep(15_000L * (attempt + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            } catch (java.io.IOException e) {
                log.debug("LinkedIn page {} failed: {}", url, e.getMessage());
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }
}
