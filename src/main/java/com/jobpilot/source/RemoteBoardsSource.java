package com.jobpilot.source;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.parser.Parser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.jobpilot.profile.Profile;

import tools.jackson.databind.JsonNode;

/**
 * Free, no-key remote job feeds, read all at once: Remote OK, Jobicy, We Work Remotely, Working Nomads and Arbeitnow
 * (remote jobs only). Jobs limited to another country are dropped later by the place check.
 */
@Component
public class RemoteBoardsSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(RemoteBoardsSource.class);
    private static final String UA = "Mozilla/5.0 (X11; Linux x86_64) JobPilot personal job search";
    private static final List<String> WWR = List.of("remote-back-end-programming-jobs", "remote-full-stack-programming-jobs",
            "remote-front-end-programming-jobs", "remote-devops-sysadmin-jobs", "remote-programming-jobs");
    private static final List<String> TAGS = List.of("java", "python", "javascript", "react", "node", "backend", "dev",
            "engineer", "full stack", "junior");

    private final RestClient http;

    public RemoteBoardsSource(RestClient http) {
        this.http = http;
    }

    @Override
    public String name() {
        return "remote-boards";
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<JobPosting> out = Collections.synchronizedList(new ArrayList<>());
        List<Runnable> work = new ArrayList<>();
        for (String tag : TAGS) {
            work.add(() -> remoteOk(tag, out));
            work.add(() -> jobicy(tag, out));
        }
        WWR.forEach(c -> work.add(() -> weWorkRemotely(c, out)));
        work.add(() -> workingNomads(out));
        for (int page = 1; page <= 8; page++) {
            int p = page;
            work.add(() -> arbeitnow(p, out));
        }
        Parallel.each(work, 10, r -> {
            try {
                r.run();
            } catch (org.springframework.web.client.RestClientException e) {
                log.debug("Remote feed failed: {}", e.getMessage());
            }
        });
        // the same job can come from two tags: keep one
        var seen = new java.util.HashSet<String>();
        List<JobPosting> unique = new ArrayList<>();
        for (JobPosting p : out) {
            if (seen.add(p.url())) unique.add(p);
        }
        return unique;
    }

    private JsonNode get(String url) {
        return http.get().uri(url).header("User-Agent", UA).retrieve().body(JsonNode.class);
    }

    private static String place(String where) {
        return "Remote" + (where == null || where.isBlank() ? "" : " (" + where.trim() + ")");
    }

    private void remoteOk(String tag, List<JobPosting> out) {
        JsonNode root = get("https://remoteok.com/api?tag=" + tag.replace(' ', '+'));
        if (root == null) return;
        for (JsonNode j : root) {
            if (j.path("id").isMissingNode() || Json.text(j, "position") == null) continue; // first item is the terms
            out.add(new JobPosting("remoteok", Json.text(j, "id"), null, Json.text(j, "company"), Json.text(j, "position"),
                    place(Json.text(j, "location")), Json.text(j, "url"), Json.htmlToText(Json.text(j, "description"), false),
                    Json.parseInstant(Json.text(j, "date"))));
        }
    }

    private void jobicy(String tag, List<JobPosting> out) {
        JsonNode root = get("https://jobicy.com/api/v2/remote-jobs?count=50&tag=" + tag.replace(' ', '+'));
        if (root == null) return;
        for (JsonNode j : root.path("jobs")) {
            String posted = Json.text(j, "pubDate");
            Instant at = posted == null ? null : Json.parseInstant(posted.replace(' ', 'T'));
            out.add(new JobPosting("jobicy", Json.text(j, "id"), null, Json.text(j, "companyName"), Json.text(j, "jobTitle"),
                    place(Json.text(j, "jobGeo")), Json.text(j, "url"), Json.htmlToText(Json.text(j, "jobDescription"), false), at));
        }
    }

    private void workingNomads(List<JobPosting> out) {
        JsonNode root = get("https://www.workingnomads.com/api/exposed_jobs/");
        if (root == null) return;
        for (JsonNode j : root) {
            String url = Json.text(j, "url");
            out.add(new JobPosting("workingnomads", url, null, Json.text(j, "company_name"), Json.text(j, "title"),
                    place(Json.text(j, "location")), url, Json.htmlToText(Json.text(j, "description"), false),
                    Json.parseInstant(Json.text(j, "pub_date"))));
        }
    }

    private void arbeitnow(int page, List<JobPosting> out) {
        JsonNode root = get("https://www.arbeitnow.com/api/job-board-api?page=" + page);
        if (root == null) return;
        for (JsonNode j : root.path("data")) {
            if (!j.path("remote").asBoolean(false)) continue;
            long created = j.path("created_at").asLong(0);
            out.add(new JobPosting("arbeitnow", Json.text(j, "slug"), null, Json.text(j, "company_name"), Json.text(j, "title"),
                    place(Json.text(j, "location")), Json.text(j, "url"), Json.htmlToText(Json.text(j, "description"), false),
                    created > 0 ? Instant.ofEpochSecond(created) : null));
        }
    }

    private static final Pattern ITEM = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL);

    private static String tag(String item, String name) {
        Matcher m = Pattern.compile("<" + name + ">(.*?)</" + name + ">", Pattern.DOTALL).matcher(item);
        if (!m.find()) return null;
        String v = m.group(1).trim();
        if (v.startsWith("<![CDATA[")) v = v.substring(9, v.length() - 3);
        return Parser.unescapeEntities(v, false).trim();
    }

    private void weWorkRemotely(String category, List<JobPosting> out) {
        String xml = http.get().uri("https://weworkremotely.com/categories/" + category + ".rss").header("User-Agent", UA)
                .retrieve().body(String.class);
        if (xml == null) return;
        Matcher m = ITEM.matcher(xml);
        while (m.find()) {
            String item = m.group(1);
            String title = tag(item, "title");
            String link = tag(item, "link");
            if (title == null || link == null) continue;
            String company = null;
            int colon = title.indexOf(':');
            if (colon > 0) {
                company = title.substring(0, colon).trim();
                title = title.substring(colon + 1).trim();
            }
            Instant at = null;
            try {
                at = ZonedDateTime.parse(tag(item, "pubDate"), DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.ENGLISH)).toInstant();
            } catch (Exception ignored) {
            }
            out.add(new JobPosting("weworkremotely", link, null, company, title, place(tag(item, "region")), link,
                    Json.htmlToText(tag(item, "description"), false), at));
        }
    }
}
