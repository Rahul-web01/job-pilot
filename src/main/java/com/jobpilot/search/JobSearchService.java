package com.jobpilot.search;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.source.JobPosting;
import com.jobpilot.source.JobSource;

@Service
public class JobSearchService {

    private static final Logger log = LoggerFactory.getLogger(JobSearchService.class);

    /** perSource value = {fetched, matched, new} */
    public record RunSummary(Instant finishedAt, Map<String, int[]> perSource, int added, long seconds) {
    }

    /** A source that takes longer than this is abandoned for this run, so one slow site never holds up the rest. */
    static final java.time.Duration SOURCE_TIMEOUT = java.time.Duration.ofMinutes(12); // big sources (hundreds of company boards) take several minutes

    /** Metrics (Micrometer): time per source, jobs fetched / matched / new, failures. See /actuator/metrics. */
    private io.micrometer.core.instrument.MeterRegistry meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMeters(io.micrometer.core.instrument.MeterRegistry meters) {
        this.meters = meters;
    }

    private final List<JobSource> sources;
    private final JobMatcher matcher;
    private final JobRepository jobs;
    private final ProfileService profiles;
    private final ApplicationEventPublisher events;
    private final com.jobpilot.source.CompanyDiscovery discovery;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final BoardSearch boards;
    private volatile RunSummary lastRun;

    public JobSearchService(List<JobSource> sources, JobMatcher matcher, JobRepository jobs, ProfileService profiles,
            ApplicationEventPublisher events, com.jobpilot.source.CompanyDiscovery discovery, BoardSearch boards) {
        this.boards = boards;
        this.events = events;
        this.discovery = discovery;
        this.sources = sources;
        this.matcher = matcher;
        this.jobs = jobs;
        this.profiles = profiles;
    }

    public boolean isRunning() {
        return running.get();
    }

    public RunSummary getLastRun() {
        return lastRun;
    }

    /** Starts a search in the background; returns false if one is already running. */
    public boolean startInBackground() {
        if (running.get()) {
            return false;
        }
        Thread.ofVirtual().name("job-search").start(this::runSearch);
        return true;
    }

    /** Runs in its own thread: a search takes minutes and must not hold up the other timed jobs (auto-apply, inbox). */
    @Scheduled(cron = "${jobpilot.search-cron}")
    public void scheduledSearch() {
        startInBackground();
    }

    /**
     * Jobs the extension read on a job site in your own Chrome (LinkedIn, Naukri, Wellfound): the same rules as every
     * other source (recent, fresher, your places), then saved. Returns the new jobs that score at least {@code minScore}.
     */
    public List<Long> addFromBrowser(List<JobPosting> postings, int minScore) {
        for (JobPosting posting : postings) { // a company's own hiring site (Greenhouse, Lever…): read all its jobs from now on
            try {
                discovery.learn(posting.url());
            } catch (Exception e) {
                log.debug("Discovery failed for {}: {}", posting.url(), e.getMessage());
            }
        }
        Profile profile = profiles.get();
        List<Long> good = new java.util.ArrayList<>();
        for (JobPosting p : postings) {
            if (profile.tooOld(p.postedAt())) {
                continue;
            }
            var match = matcher.evaluate(p, profile);
            if (!match.keep() || !save(p, match, profile)) {
                continue;
            }
            if (match.score() >= minScore) {
                jobs.findByExternalKey(p.externalKey()).ifPresent(j -> {
                    j.setStatus(JobStatus.SHORTLISTED);
                    j.setStatusChangedAt(Instant.now());
                    jobs.save(j);
                    good.add(j.getId());
                });
            }
        }
        return good;
    }

    /** Jobs found elsewhere (the cloud search while this laptop was off): checked and saved like any search's. */
    public int importPostings(List<JobPosting> postings) {
        Profile profile = profiles.get();
        int added = 0;
        for (JobPosting p : postings) {
            if (profile.tooOld(p.postedAt())) continue;
            var match = matcher.evaluate(p, profile);
            if (match.keep() && save(p, match, profile)) added++;
        }
        if (added > 0) {
            log.info("Cloud search: added {} new jobs found while JobPilot was off", added);
            events.publishEvent(new SearchFinishedEvent(added));
        }
        return added;
    }

    public void runSearch() {
        boards.want(); // the job sites in your Chrome get searched on the next half-minute check too
        if (!running.compareAndSet(false, true)) {
            log.info("Search already running, skipping");
            return;
        }
        SearchFinishedEvent finished = null;
        try {
            Profile profile = profiles.get();
            Map<String, int[]> perSource = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
            int[] addedAll = { 0 };
            long searchStarted = System.nanoTime();
            // every source at once: each one's jobs are saved (and shortlisted) as soon as it finishes
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                for (JobSource source : sources) {
                    pool.submit(() -> {
                        long started = System.currentTimeMillis();
                        int[] counts = new int[3];
                        List<JobPosting> postings;
                        var timer = io.micrometer.core.instrument.Timer.start(meters);
                        // the fetching thread is kept, so a source that runs too long can really be interrupted
                        // (cancelling a CompletableFuture doesn't stop its thread)
                        var worker = new java.util.concurrent.atomic.AtomicReference<Thread>();
                        var fetch = java.util.concurrent.CompletableFuture.supplyAsync(() -> source.fetch(profile),
                                r -> worker.set(Thread.ofVirtual().name("fetch-" + source.name()).start(r)));
                        try {
                            postings = fetch.get(SOURCE_TIMEOUT.toSeconds(), java.util.concurrent.TimeUnit.SECONDS);
                            timer.stop(meters.timer("jobpilot.source.fetch", "source", source.name(), "outcome", "ok"));
                        } catch (java.util.concurrent.TimeoutException e) {
                            fetch.cancel(true);
                            Thread t = worker.get();
                            if (t != null) {
                                t.interrupt();
                            }
                            timer.stop(meters.timer("jobpilot.source.fetch", "source", source.name(), "outcome", "timeout"));
                            log.warn("{} took over {} min: skipped this run", source.name(), SOURCE_TIMEOUT.toMinutes());
                            return;
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        } catch (java.util.concurrent.ExecutionException e) {
                            timer.stop(meters.timer("jobpilot.source.fetch", "source", source.name(), "outcome", "error"));
                            log.warn("{} failed: {}", source.name(), e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
                            return;
                        }
                        counts[0] = postings.size();
                        // links in jobs to companies on no-login hiring tools: those companies get searched from now on
                        for (JobPosting p : postings) {
                            try {
                                discovery.learn(p.url() + "\n" + (p.description() == null ? "" : p.description()));
                            } catch (Exception e) {
                                log.debug("Discovery failed for {}: {}", p.url(), e.getMessage());
                            }
                        }
                        for (JobPosting p : postings) {
                            if (profile.tooOld(p.postedAt())) {
                                continue; // you only want recent postings
                            }
                            var match = matcher.evaluate(p, profile);
                            if (!match.keep()) {
                                continue;
                            }
                            counts[1]++;
                            if (save(p, match, profile)) {
                                counts[2]++;
                                synchronized (addedAll) {
                                    addedAll[0]++;
                                }
                            }
                        }
                        perSource.put(source.name(), counts);
                        meters.counter("jobpilot.source.jobs", "source", source.name(), "stage", "fetched").increment(counts[0]);
                        meters.counter("jobpilot.source.jobs", "source", source.name(), "stage", "matched").increment(counts[1]);
                        meters.counter("jobpilot.source.jobs", "source", source.name(), "stage", "new").increment(counts[2]);
                        log.info("{}: fetched {}, matched {}, new {} ({} s)", source.name(), counts[0], counts[1], counts[2],
                                (System.currentTimeMillis() - started) / 1000);
                    });
                }
            }
            int added = addedAll[0];
            long seconds = (System.nanoTime() - searchStarted) / 1_000_000_000L;
            meters.timer("jobpilot.search.total").record(java.time.Duration.ofSeconds(seconds));
            log.info("Search finished: {} new jobs from {} sources in {} s", added, perSource.size(), seconds);
            lastRun = new RunSummary(Instant.now(), perSource, added, seconds);
            finished = new SearchFinishedEvent(added);
        } catch (Exception e) {
            log.error("Job search failed", e);
        } finally {
            running.set(false);
        }
        if (finished != null) {
            events.publishEvent(finished); // Autopilot carries on from here
        }
    }

    /**
     * Re-scores every saved job with the current profile (after the niche changes).
     * New jobs that no longer match are moved to Skipped; jobs you already acted on are left alone.
     */
    public int[] rescoreAll() {
        Profile profile = profiles.get();
        int rescored = 0;
        int skipped = 0;
        for (Job j : jobs.findAll()) {
            JobPosting p = new JobPosting(j.getSource(), null, j.getBoard(), j.getCompany(), j.getTitle(),
                    j.getLocation(), j.getUrl(), j.getDescription(), j.getPostedAt());
            var match = matcher.evaluate(p, profile);
            // only the score columns are written, one job at a time: a status the extension or auto-sender sets
            // meanwhile is never overwritten with an old copy
            jobs.updateScore(j.getId(), match.score(), truncate(String.join(", ", match.matchedSkills()), 1000));
            rescored++;
            // jobs waiting to be applied to that no longer fit go too (not ones you pasted yourself, not ones you acted on)
            boolean waiting = j.getStatus() == JobStatus.FOUND
                    || ((j.getStatus() == JobStatus.SHORTLISTED || j.getStatus() == JobStatus.TAILORED) && !"link".equals(j.getSource()));
            if (!match.keep() && waiting && jobs.moveStatus(j.getId(), j.getStatus(), JobStatus.NOT_FIT, Instant.now()) == 1) {
                skipped++;
            }
        }
        return new int[] { rescored, skipped };
    }

    /** One at a time: two sources finding the same job at once must not save it twice. */
    private synchronized boolean save(JobPosting p, JobMatcher.Match match, Profile profile) {
        if (p.sourceId() == null) {
            return false;
        }
        var existing = jobs.findByExternalKey(p.externalKey());
        if (existing.isPresent()) {
            Job j = existing.get();
            if (j.getBoard() == null && p.board() != null) {
                j.setBoard(p.board());
                jobs.save(j);
            }
            return false;
        }
        String fingerprint = fingerprint(p);
        if (jobs.existsByFingerprint(fingerprint)) {
            return false;
        }
        Job job = new Job();
        job.setExternalKey(p.externalKey());
        job.setFingerprint(fingerprint);
        job.setSource(p.source());
        job.setBoard(p.board());
        job.setCompany(truncate(p.company(), 255));
        job.setTitle(truncate(p.title(), 255));
        job.setLocation(truncate(p.location(), 255));
        job.setUrl(truncate(p.url(), 1000));
        job.setDescription(p.description());
        job.setPostedAt(p.postedAt());
        job.setFoundAt(Instant.now());
        job.setStatusChangedAt(Instant.now());
        job.setScore(match.score());
        job.setMatchedSkills(truncate(String.join(", ", match.matchedSkills()), 1000));
        job.setStatus(JobStatus.FOUND);
        // goes straight to Shortlisted when it fits, instead of waiting for the whole search to end
        if (profile.isAutoShortlist() && com.jobpilot.autopilot.AutopilotService.fits(job, profile)) {
            job.setStatus(JobStatus.SHORTLISTED);
        }
        jobs.save(job);
        return true;
    }

    private static String fingerprint(JobPosting p) {
        return truncate((norm(p.company()) + "|" + norm(p.title()) + "|" + norm(p.location())), 600);
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
