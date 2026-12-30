package com.jobpilot.source;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.jobpilot.profile.ProfileService;

/**
 * Adds companies from the career-ops employer registry (https://github.com/career-ops-hq/career-ops, employers/;
 * data CC BY 4.0, career-ops contributors): tens of thousands of company job boards on Greenhouse, Lever, Ashby,
 * SmartRecruiters, Recruitee, Breezy, Pinpoint, Rippling and Keka. Each board is read once from the company's own
 * public job API; boards with openings in India go into your company lists, so every search reads them.
 * Nothing about you is sent anywhere: only the registry files and the companies' public job lists are fetched.
 * Boards without India openings are checked again after 30 days. Progress is kept in data/registry-checked.txt.
 */
@Service
public class CompanyRegistryImport {

    private static final Logger log = LoggerFactory.getLogger(CompanyRegistryImport.class);
    private static final String TREE = "https://api.github.com/repos/career-ops-hq/career-ops/git/trees/main?recursive=1";
    private static final String RAW = "https://raw.githubusercontent.com/career-ops-hq/career-ops/main/";
    private static final Pattern BOARD_FILE = Pattern.compile("\"path\"\\s*:\\s*\"(employers/boards/(greenhouse|lever|ashby|smartrecruiters|recruitee|breezy|pinpoint|rippling|keka)/[^\"]+\\.ndjson)\"");
    private static final Pattern ROW = Pattern.compile("\"ats\"\\s*:\\s*\"([a-z-]+)\".*?\"board\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern REGION = Pattern.compile("\"region\"\\s*:\\s*\"([a-z]+)\"");
    /** An opening placed in India (Mumbai alone doesn't count: you skip Mumbai). */
    static final Pattern INDIA = Pattern.compile("(?i)\\b(india|bengaluru|bangalore|hyderabad|pune|chennai|gurgaon|gurugram|noida|"
            + "new delhi|delhi ncr|kolkata|ahmedabad|kochi|jaipur|indore|coimbatore|chandigarh|thiruvananthapuram|trivandrum)\\b");
    static final int AT_ONCE = 12;
    static final int RECHECK_DAYS = 30;

    private final ProfileService profiles;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private volatile String note = "";
    private volatile boolean running;

    public CompanyRegistryImport(ProfileService profiles) {
        this.profiles = profiles;
    }

    public String note() {
        return note;
    }

    public boolean running() {
        return running;
    }

    /** Weekly, starting 20 minutes after JobPilot starts (after the first search). */
    @Scheduled(initialDelay = 20 * 60_000, fixedDelay = 7L * 24 * 60 * 60_000)
    public void scheduled() {
        importAll();
    }

    public synchronized int importAll() {
        running = true;
        try {
            List<String[]> boards = registry();
            Path file = profiles.dataDir().resolve("registry-checked.txt");
            Map<String, String> checked = new LinkedHashMap<>(); // "ats:board" -> "date result"
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file)) {
                    int sp = line.indexOf(' ');
                    if (sp > 0) checked.put(line.substring(0, sp), line.substring(sp + 1));
                }
            }
            LocalDate today = LocalDate.now();
            List<String[]> todo = boards.stream().filter(b -> due(checked.get(b[0] + ":" + b[1]), today)).toList();
            AtomicInteger done = new AtomicInteger();
            List<Map.Entry<String, String>> found = Collections.synchronizedList(new ArrayList<>());
            Map<String, String> results = Collections.synchronizedMap(new LinkedHashMap<>());
            note = "Checking " + todo.size() + " company job boards from the career-ops list for openings in India…";
            Parallel.each(new ArrayList<>(todo), AT_ONCE, (String[] b) -> {
                Boolean india = hasIndiaOpenings(b[0], b[1]);
                if (india != null) {
                    results.put(b[0] + ":" + b[1], today + (india ? " india" : " none"));
                    if (india) found.add(Map.entry(b[0].toUpperCase(Locale.ROOT), b[1]));
                }
                int n = done.incrementAndGet();
                if (n % 200 == 0) {
                    note = "career-ops list: " + n + " of " + todo.size() + " boards checked, " + found.size() + " with openings in India.";
                    save(file, checked, results); // progress survives a restart
                }
            });
            save(file, checked, results);
            var added = profiles.addCompanies(new ArrayList<>(found));
            note = "career-ops list: " + todo.size() + " boards checked on " + today + ", " + found.size() + " have openings in India, "
                    + added.size() + " new companies added to your searches.";
            log.info(note);
            return added.size();
        } catch (IOException | RuntimeException e) {
            note = "Couldn't read the career-ops company list: " + e.getMessage();
            log.warn(note);
            return 0;
        } finally {
            running = false;
        }
    }

    static boolean due(String last, LocalDate today) {
        if (last == null) return true;
        if (last.endsWith(" india")) return false; // already in your lists
        try {
            return LocalDate.parse(last.substring(0, 10)).isBefore(today.minusDays(RECHECK_DAYS));
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static synchronized void save(Path file, Map<String, String> checked, Map<String, String> results) {
        Map<String, String> all = new LinkedHashMap<>(checked);
        synchronized (results) {
            all.putAll(results);
        }
        List<String> lines = new ArrayList<>();
        all.forEach((k, v) -> lines.add(k + " " + v));
        try {
            Files.write(file, lines);
        } catch (IOException e) {
            log.warn("Couldn't save {}: {}", file, e.getMessage());
        }
    }

    /** {ats, board} for every board JobPilot can read (EU-hosted Greenhouse and Lever boards are left out). */
    List<String[]> registry() throws IOException {
        String tree = get(TREE);
        if (tree == null) throw new IOException("GitHub didn't send the file list");
        List<String> paths = new ArrayList<>();
        Matcher m = BOARD_FILE.matcher(tree);
        while (m.find()) paths.add(m.group(1));
        List<String[]> out = Collections.synchronizedList(new ArrayList<>());
        Parallel.each(paths, 8, (String path) -> {
            String body = get(RAW + path);
            if (body == null) return;
            out.addAll(rows(body));
        });
        if (out.isEmpty()) throw new IOException("the list was empty");
        return out;
    }

    static List<String[]> rows(String ndjson) {
        List<String[]> out = new ArrayList<>();
        for (String line : ndjson.split("\\R")) {
            Matcher r = ROW.matcher(line);
            if (!r.find()) continue;
            Matcher region = REGION.matcher(line);
            if (region.find() && region.group(1).equals("eu")) continue;
            out.add(new String[] { r.group(1), r.group(2) });
        }
        return out;
    }

    /** True or false from the board's public job list; null when it couldn't be read (checked again next time). */
    Boolean hasIndiaOpenings(String ats, String board) {
        String b = java.net.URLEncoder.encode(board, java.nio.charset.StandardCharsets.UTF_8);
        String url = switch (ats) {
            case "greenhouse" -> "https://boards-api.greenhouse.io/v1/boards/" + b + "/jobs";
            case "lever" -> "https://api.lever.co/v0/postings/" + b + "?mode=json";
            case "ashby" -> "https://api.ashbyhq.com/posting-api/job-board/" + b;
            case "smartrecruiters" -> "https://api.smartrecruiters.com/v1/companies/" + b + "/postings?country=in&limit=1";
            case "recruitee" -> "https://" + b + ".recruitee.com/api/offers/";
            case "breezy" -> "https://" + b + ".breezy.hr/json";
            case "pinpoint" -> "https://" + b + ".pinpointhq.com/postings.json";
            case "rippling" -> "https://api.rippling.com/platform/api/ats/v1/board/" + b + "/jobs";
            case "keka" -> "https://" + b + ".keka.com/careers/"; // Keka companies are almost all Indian
            default -> null;
        };
        if (url == null) return false;
        String body = get(url);
        if (body == null) return null;
        if (ats.equals("keka")) return true;
        if (ats.equals("smartrecruiters")) return body.matches("(?s).*\"totalFound\"\\s*:\\s*[1-9].*");
        return INDIA.matcher(body).find();
    }

    private String get(String url) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "JobPilot/0.1 (personal job search)").GET().build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? r.body() : null;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
