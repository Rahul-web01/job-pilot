package com.jobpilot.source;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.JobMatcher;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Startup jobs from Y Combinator's public job board (ycombinator.com/jobs): jobs at YC startups in India and remote.
 * Each job page carries schema.org JobPosting data. Applying goes through YC's "Work at a Startup", which needs
 * your own account (you sign in once; JobPilot never creates accounts).
 */
@Component
public class YcStartupJobsSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(YcStartupJobsSource.class);
    static final String BASE = "https://www.ycombinator.com";
    static final List<String> LISTS = List.of("/jobs/location/india", "/jobs/role/software-engineer/india",
            "/jobs/location/remote", "/jobs/role/software-engineer/remote", "/jobs/role/software-engineer",
            "/jobs/role/software-engineer/backend", "/jobs/role/software-engineer/full-stack", "/jobs/role/software-engineer/frontend");
    private static final Pattern JOB_LINK = Pattern.compile("/companies/[a-z0-9-]+/jobs/[A-Za-z0-9]+-[a-z0-9-]+");

    @Override
    public String name() {
        return "ycombinator";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        Set<String> links = Collections.synchronizedSet(new LinkedHashSet<>());
        Parallel.each(LISTS, 4, (String path) -> {
            try {
                Matcher m = JOB_LINK.matcher(Jsoup.connect(BASE + path).userAgent("Mozilla/5.0 (JobPilot)").timeout(20_000).get().html());
                while (m.find()) {
                    links.add(m.group());
                }
            } catch (java.io.IOException e) {
                log.debug("YC list {} failed: {}", path, e.getMessage());
            }
        });
        List<JobPosting> out = Collections.synchronizedList(new ArrayList<>());
        Parallel.each(new ArrayList<>(links), 6, (String link) -> {
            String titleFromLink = link.substring(link.lastIndexOf('/') + 1).replaceFirst("^[A-Za-z0-9]+-", "").replace('-', ' ');
            if (!JobMatcher.worthOpening(titleFromLink, profile)) {
                return;
            }
            try {
                Document d = Jsoup.connect(BASE + link).userAgent("Mozilla/5.0 (JobPilot)").timeout(20_000).get();
                JobPosting p = IndiaBoardsSource.parse("ycombinator", BASE + link, d);
                if (p != null) {
                    out.add(p);
                }
            } catch (java.io.IOException e) {
                log.debug("YC job {} failed: {}", link, e.getMessage());
            }
        });
        log.info("ycombinator: {} job links, {} read", links.size(), out.size());
        return out;
    }
}
