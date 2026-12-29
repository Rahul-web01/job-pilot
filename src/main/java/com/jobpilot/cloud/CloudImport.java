package com.jobpilot.cloud;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.jobpilot.search.JobSearchService;

import tools.jackson.databind.JsonNode;

/**
 * On this laptop: every 20 minutes, adds the jobs the cloud search (GitHub Actions) found while JobPilot was off, and
 * keeps the cloud's copy of your search settings up to date. Uses the GitHub CLI you're signed in to.
 */
@Component
public class CloudImport {

    private static final Logger log = LoggerFactory.getLogger(CloudImport.class);
    static final String WORKFLOW = "cloud-search.yml";

    private final CloudSearch cloud;
    private final JobSearchService search;
    private final Environment env;
    private final Path dir;
    private final String repo;
    private volatile String lastNote = "Not checked yet.";

    public CloudImport(CloudSearch cloud, JobSearchService search, Environment env,
            @Value("${jobpilot.data-dir}") String dataDir, @Value("${jobpilot.cloud-repo:Rahul-web01/job-pilot}") String repo) {
        this.cloud = cloud;
        this.search = search;
        this.env = env;
        this.dir = Path.of(dataDir, "cloud");
        this.repo = repo;
    }

    public String lastNote() {
        return lastNote;
    }

    @Scheduled(fixedDelay = 20 * 60 * 1000, initialDelay = 90 * 1000)
    public void sync() {
        if (env.getProperty("jobpilot.cloud-search", Boolean.class, false)) return;
        // off until you turn it on: it sends your search settings to your GitHub repo as a private secret
        if (!java.nio.file.Files.exists(dir.resolve("enabled"))) return;
        try {
            Files.createDirectories(dir);
            pushSettings();
            int added = importNewRuns();
            lastNote = "Cloud search checked " + java.time.LocalTime.now().withNano(0) + ": " + added + " new jobs added.";
        } catch (Exception e) {
            lastNote = "Cloud search: " + e.getMessage();
            log.warn("Cloud search sync failed: {}", e.getMessage());
        }
    }

    /** The cloud searches with your current settings: re-sent only when they change. */
    void pushSettings() throws Exception {
        String settings = cloud.exportSettings();
        Path last = dir.resolve("settings-sent.json");
        if (Files.exists(last) && Files.readString(last).equals(settings)) return;
        Result r = gh(settings, "secret", "set", "JOBPILOT_SEARCH_SETTINGS", "-R", repo);
        if (r.code != 0) throw new IllegalStateException("couldn't save search settings to GitHub: " + r.out.strip());
        Files.writeString(last, settings);
        log.info("Cloud search: search settings sent to GitHub");
    }

    int importNewRuns() throws Exception {
        Result list = gh(null, "run", "list", "-R", repo, "--workflow", WORKFLOW, "--status", "success", "--json", "databaseId", "-L", "12");
        if (list.code != 0) throw new IllegalStateException("couldn't list cloud runs: " + list.out.strip());
        Path doneFile = dir.resolve("imported-runs.txt");
        List<String> done = Files.exists(doneFile) ? new ArrayList<>(Files.readAllLines(doneFile)) : new ArrayList<>();
        int added = 0;
        for (JsonNode run : CloudSearch.JSON.readTree(list.out)) {
            String id = run.path("databaseId").asString();
            if (id.isBlank() || done.contains(id)) continue;
            Path to = dir.resolve("run-" + id);
            Result dl = gh(null, "run", "download", id, "-R", repo, "-n", "found-jobs", "-D", to.toString());
            Path file = to.resolve("found-jobs.json");
            if (dl.code == 0 && Files.exists(file)) {
                added += search.importPostings(CloudSearch.read(Files.readString(file)));
                done.add(id);
            } else if (dl.code == 0 || dl.out.toLowerCase(java.util.Locale.ROOT).matches("(?s).*(no (valid )?artifact|expired).*")) {
                done.add(id); // the run has nothing to import, now or later
            } // otherwise (network, timeout): tried again next time
            if (Files.exists(to)) {
                try (var files = Files.walk(to)) {
                    files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
                }
            }
        }
        Files.write(doneFile, done.subList(Math.max(0, done.size() - 200), done.size()));
        return added;
    }

    record Result(int code, String out) {
    }

    private static Result gh(String stdin, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("gh"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        if (stdin != null) {
            try (var o = p.getOutputStream()) {
                o.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        } else {
            p.getOutputStream().close();
        }
        // read on another thread, so the 2-minute limit holds even when gh hangs without exiting
        var out = new java.util.concurrent.CompletableFuture<String>();
        Thread.ofVirtual().start(() -> {
            try {
                out.complete(new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
                out.complete("");
            }
        });
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            return new Result(-1, "timed out");
        }
        return new Result(p.exitValue(), out.get(10, TimeUnit.SECONDS));
    }
}
