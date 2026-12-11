package com.jobpilot.source;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jobpilot.profile.ProfileService;

/**
 * Grows your company lists by itself: whenever a job, a pasted link or a page the extension fills turns out to be on a
 * hiring tool JobPilot can submit to without an account (Greenhouse, Lever, Ashby, Manatal, Recruitee, Breezy), that
 * company is added, so every later search reads all its jobs.
 */
@Service
public class CompanyDiscovery {

    private static final Logger log = LoggerFactory.getLogger(CompanyDiscovery.class);

    /** Which Profile list a hiring tool's companies go in. */
    public enum Board { GREENHOUSE, LEVER, ASHBY, MANATAL, RECRUITEE, BREEZY, PINPOINT, RIPPLING }

    public record Found(Board board, String company) {
    }

    private static final Map<Board, Pattern> LINKS = new LinkedHashMap<>();
    static {
        LINKS.put(Board.GREENHOUSE, Pattern.compile("(?:job-boards|boards)(?:\\.eu)?\\.greenhouse\\.io/(?:embed/job_app\\?for=)?([a-z0-9_-]+)"));
        LINKS.put(Board.LEVER, Pattern.compile("jobs\\.(?:eu\\.)?lever\\.co/([a-z0-9_.-]+)"));
        LINKS.put(Board.ASHBY, Pattern.compile("jobs\\.ashbyhq\\.com/([a-z0-9_.%-]+)"));
        LINKS.put(Board.MANATAL, Pattern.compile("(?:www\\.)?careers-page\\.com/([a-z0-9_-]+)/(?:job/|$|\\?|#)"));
        LINKS.put(Board.RECRUITEE, Pattern.compile("(?<![a-z0-9-])([a-z0-9-]+)\\.recruitee\\.com"));
        LINKS.put(Board.BREEZY, Pattern.compile("(?<![a-z0-9-])([a-z0-9-]+)\\.breezy\\.hr"));
        LINKS.put(Board.PINPOINT, Pattern.compile("(?<![a-z0-9-])([a-z0-9-]+)\\.pinpointhq\\.com"));
        LINKS.put(Board.RIPPLING, Pattern.compile("ats\\.rippling\\.com/(?:[a-z]{2}-[a-z]{2}/)?([a-z0-9_-]+)/jobs"));
    }
    /** Words that sit where a company name goes in some links but aren't companies. */
    private static final Set<String> NOT_COMPANIES = Set.of("embed", "api", "www", "jobs", "job", "careers", "career", "app", "apply",
            "static", "assets", "cdn", "help", "support", "blog", "v0", "v1", "posting-api", "job_app", "s", "c");

    private final ProfileService profiles;

    public CompanyDiscovery(ProfileService profiles) {
        this.profiles = profiles;
    }

    /** Every company on a no-login hiring tool that the text links to. */
    public static List<Found> find(String text) {
        Set<Found> out = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String t = text.toLowerCase(Locale.ROOT);
        for (var e : LINKS.entrySet()) {
            Matcher m = e.getValue().matcher(t);
            while (m.find()) {
                String company = m.group(1).replaceAll("[.%-]+$", "");
                if (company.length() >= 2 && !NOT_COMPANIES.contains(company)) {
                    out.add(new Found(e.getKey(), company));
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** Adds the companies the text links to (ones not already listed); returns what was new. */
    public List<Found> learn(String text) {
        List<Found> found = find(text);
        if (found.isEmpty()) {
            return List.of();
        }
        List<Found> added = profiles.addCompanies(found.stream()
                .map(f -> Map.entry(f.board().name(), f.company())).toList()).stream()
                .map(e -> new Found(Board.valueOf(e.getKey()), e.getValue())).toList();
        if (!added.isEmpty()) {
            log.info("Discovered {} new companies: {}", added.size(), added);
        }
        return added;
    }
}
