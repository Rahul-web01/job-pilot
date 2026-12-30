package com.jobpilot.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.job.TaskState;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;

/**
 * Keeps the Chrome extension applying, with nobody at the keyboard: every few minutes, when the extension has
 * nothing waiting, it gets the next jobs it hasn't tried yet (tailored ones first; the rest go with your original resume) (best first, your focus places first).
 * Each job is handed over once; jobs it couldn't finish keep their reason on the job.
 */
@Service
public class AutoSender {

    private static final Logger log = LoggerFactory.getLogger(AutoSender.class);
    static final int BATCH = 18;
    /** Kinds of work you don't do (the same list the old apply script used). */
    private static final Pattern NOT_YOURS = Pattern.compile(
            "\\.net|dotnet|c#|php|laravel|magento|wordpress|abap|\\bsap\\b|salesforce|golang|senior|lead|architect|manager",
            Pattern.CASE_INSENSITIVE);

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final ExtensionController extension;

    public AutoSender(JobRepository jobs, ProfileService profiles, ExtensionController extension) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.extension = extension;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 45_000)
    public void sendMore() {
        try {
            if (extension.isStopped() || !extension.nothingWaiting()) {
                return;
            }
            List<Long> next = nextJobs(profiles.get());
            if (!next.isEmpty()) {
                log.info("Auto-sender: handing {} jobs to the extension: {}", next.size(), next);
                extension.queue(next);
            }
        } catch (Exception e) {
            log.warn("Auto-sender failed: {}", e.getMessage());
        }
    }

    List<Long> nextJobs(Profile p) {
        return candidates(p, List.of(JobStatus.TAILORED, JobStatus.SHORTLISTED), BATCH);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.jobpilot.tailor.TailorService tailor;
    /** How many jobs the last Apply all moved to Skipped because they don't fit. */
    private volatile int lastTidied;

    public int lastTidied() {
        return lastTidied;
    }

    private final java.util.concurrent.atomic.AtomicBoolean applyingAll = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * "Apply all": every found, shortlisted and tailored job that still fits you (fresher level, places, age) and
     * wasn't tried yet. Each is tailored (instant) and handed to the extension in batches, so applying starts at once.
     * Returns how many jobs, or -1 when an Apply all is already running.
     */
    private final java.util.concurrent.atomic.AtomicInteger closedToday = new java.util.concurrent.atomic.AtomicInteger();
    private volatile java.time.LocalDate closedDay = java.time.LocalDate.now();

    /** Postings Apply all found closed today (skipped, never opened in Chrome). */
    public int closedToday() {
        if (!closedDay.equals(java.time.LocalDate.now())) return 0;
        return closedToday.get();
    }

    /** Checks the posting is still open; a closed one is marked Skipped with a note and not sent to Chrome. */
    boolean closed(Long id) {
        Job j = jobs.findById(id).orElse(null);
        if (j == null) return true;
        String url = com.jobpilot.apply.ApplyService.applyUrl(j);
        if (com.jobpilot.apply.LiveCheck.check(url) != com.jobpilot.apply.LiveCheck.Result.CLOSED) return false;
        j.setStatus(JobStatus.SKIPPED);
        j.setStatusChangedAt(Instant.now());
        j.setNotes(((j.getNotes() == null || j.getNotes().isBlank()) ? "" : j.getNotes().strip() + "\n")
                + "Posting closed (checked " + java.time.LocalDate.now() + " before applying).");
        jobs.save(j);
        if (!closedDay.equals(java.time.LocalDate.now())) {
            closedDay = java.time.LocalDate.now();
            closedToday.set(0);
        }
        closedToday.incrementAndGet();
        log.info("Skipped job {} ({} at {}): the posting is closed", id, j.getTitle(), j.getCompany());
        return true;
    }

    public int applyAll() {
        if (extension.isStopped()) {
            extension.resume(); // pressing Apply all ends a stop
        }
        lastTidied = tidy();
        Profile p = profiles.get();
        // also the jobs queued earlier that Chrome never got to (no result yet): queued again, tailored ones first
        List<Long> ids = candidates(p, List.of(JobStatus.TAILORED, JobStatus.SHORTLISTED, JobStatus.FOUND), 2000, true);
        if (!applyingAll.compareAndSet(false, true)) {
            return -1;
        }
        if (ids.isEmpty()) {
            applyingAll.set(false);
            return 0;
        }
        Thread.ofVirtual().name("apply-all").start(() -> {
            try {
                boolean canTailor = !p.isAiWriting() && tailor.problem(p) == null;
                for (int from = 0; from < ids.size() && !extension.isStopped(); from += BATCH) {
                    List<Long> batch = ids.subList(from, Math.min(ids.size(), from + BATCH));
                    // a batch is tailored 6 at a time, then handed over at once: the first tabs open within seconds
                    // each job goes to Chrome the moment it's ready, so the first tabs open within seconds
                    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(6, Thread.ofVirtual().factory())) {
                        for (Long id : batch) {
                            pool.submit(() -> {
                                // a closed posting would only waste a Chrome tab (and an AI-written resume)
                                if (closed(id)) return;
                                try {
                                    prepare(id, canTailor);
                                } finally {
                                    if (!extension.isStopped()) {
                                        extension.queue(List.of(id));
                                    }
                                }
                            });
                        }
                    }
                }
            } finally {
                applyingAll.set(false);
            }
        });
        return ids.size();
    }

    /*
     * "Shortlist all": every found job that is still within your age limit and not only in a place you skip, whatever
     * its score. Returns how many moved.
     */
    /** Why a job doesn't fit you (so it goes to Skipped), or null when it fits. The same checks Apply all makes. */
    static String notFit(Job j, Profile p, List<String> skip, Instant oldest) {
        if (j.getStatus() == JobStatus.FOUND && j.getScore() <= 0) return "doesn't match your target roles";
        if (!skip.isEmpty() && j.getLocation() != null && com.jobpilot.search.JobMatcher.locationMatches(j.getLocation(), skip)) {
            return "in a place you skip (" + j.getLocation() + ")";
        }
        if (j.getPostedAt() != null && !j.getPostedAt().isAfter(oldest)) return "older than your " + p.getMaxJobAgeDaysOrDefault() + "-day limit";
        if (j.getTitle() == null || NOT_YOURS.matcher(j.getTitle()).find()) return "not your kind of role";
        if (!"link".equals(j.getSource()) && com.jobpilot.search.JobMatcher.experienceFit(j.getTitle(), j.getDescription(), p) == null) {
            return "asks for more experience than a fresher";
        }
        return null;
    }

    /**
     * Keeps the board clean: every found, shortlisted or tailored job that doesn't fit you (role, place, age, experience)
     * goes to Skipped with the reason. Runs before every Apply all and every hour. Returns how many were moved.
     */
    public synchronized int tidy() {
        Profile p = profiles.get();
        List<String> skip = Profile.lines(p.getSkipLocations());
        Instant oldest = Instant.now().minus(Duration.ofDays(p.getMaxJobAgeDaysOrDefault()));
        int moved = 0;
        // a posting you already applied to on another site (same company and title): it leaves the list, so the
        // list only shows jobs Apply all will really send
        java.util.Set<String> hopeless = hopelessHosts();
        java.util.Map<String, Job> applied = new java.util.HashMap<>();
        for (Job a : jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.APPLIED))) {
            applied.putIfAbsent(com.jobpilot.web.ext.ExtensionJobService.sameJobKey(a), a);
        }
        for (JobStatus st : List.of(JobStatus.FOUND, JobStatus.SHORTLISTED, JobStatus.TAILORED, JobStatus.NEEDS_YOU)) {
            for (Job j : jobs.findByStatusOrderByScoreDescFoundAtDesc(st)) {
                if (j.getTailorState() == TaskState.RUNNING || "link".equals(j.getSource())) continue; // links you pasted stay
                Job twin = applied.get(com.jobpilot.web.ext.ExtensionJobService.sameJobKey(j));
                if (twin != null && !twin.getId().equals(j.getId())) {
                    j.setStatus(JobStatus.SKIPPED);
                    j.setStatusChangedAt(Instant.now());
                    j.setNotes(((j.getNotes() == null || j.getNotes().isBlank()) ? "" : j.getNotes().strip() + "\n")
                            + "Already applied to this posting via " + twin.getSource() + " (job " + twin.getId() + ").");
                    jobs.save(j);
                    moved++;
                    continue;
                }
                // a site where Chrome has never got an application through: it goes to Needs you (apply there
                // yourself) instead of sitting in To apply where Apply all would never send it
                if ((st == JobStatus.SHORTLISTED || st == JobStatus.TAILORED) && hopeless.contains(String.valueOf(host(j.getUrl())))) {
                    j.setStatus(JobStatus.NEEDS_YOU);
                    j.setStatusChangedAt(Instant.now());
                    j.setApplyMessage("Chrome has never got an application through on " + host(j.getUrl())
                            + ": open the job and apply there yourself.");
                    jobs.save(j);
                    moved++;
                    continue;
                }
                String why = notFit(j, p, skip, oldest);
                if (why == null) continue;
                j.setStatus(JobStatus.NOT_FIT);
                j.setStatusChangedAt(Instant.now());
                j.setApplyMessage("Not a fit: " + why + ".");
                jobs.save(j);
                moved++;
            }
        }
        if (moved > 0) log.info("Tidy: moved {} jobs that don't fit you to Skipped", moved);
        return moved;
    }

    /** Every hour: jobs that don't fit go to Skipped, and every fitting one not yet applied to is sent to Chrome. */
    @Scheduled(cron = "0 30 * * * *")
    public void tidyAndApply() {
        try {
            if (extension.isStopped()) return;
            int n = applyAll();
            if (n > 0) log.info("Hourly apply: {} fitting jobs sent to Chrome", n);
        } catch (Exception e) {
            log.warn("Hourly tidy and apply failed: {}", e.getMessage());
        }
    }

    public int shortlistAll() {
        Profile p = profiles.get();
        List<String> skip = Profile.lines(p.getSkipLocations());
        List<String> places = Profile.lines(p.getLocations());
        int moved = 0;
        for (Job j : jobs.findByStatusOrderByScoreDescFoundAtDesc(JobStatus.FOUND)) {
            if (p.tooOld(j.getPostedAt()) || j.getScore() <= 0
                    || (!skip.isEmpty() && com.jobpilot.search.JobMatcher.onlyInSkippedPlaces(j.getLocation(), skip, places))) {
                continue;
            }
            j.setStatus(JobStatus.SHORTLISTED);
            j.setStatusChangedAt(Instant.now());
            jobs.save(j);
            moved++;
        }
        return moved;
    }

    /** A found job becomes shortlisted, and gets its tailored resume and cover letter (instant mode). */
    void prepare(Long id, boolean canTailor) {
        jobs.findById(id).ifPresent(j -> {
            if (j.getStatus() == JobStatus.FOUND) {
                j.setStatus(JobStatus.SHORTLISTED);
                j.setStatusChangedAt(Instant.now());
                jobs.save(j);
            }
        });
        try {
            if (canTailor && jobs.findById(id).map(j -> j.getTailorState() != TaskState.DONE).orElse(false)) {
                tailor.tailorNow(id);
            }
        } catch (Exception e) {
            log.warn("Tailoring {} failed: {}", id, e.getMessage());
        }
    }

    /** "Apply now" on one job: prepared and put first in line for the extension. */
    public void applyOne(Long id) {
        Profile p = profiles.get();
        prepare(id, !p.isAiWriting() && tailor.problem(p) == null);
        jobs.findById(id).ifPresent(j -> {
            j.setApplyMessage(null);
            jobs.save(j);
        });
        extension.queueFirst(id);
    }

    /** Job sites where "Apply" is one click: they get few replies, so they're capped and come after company sites. */
    public static final java.util.Set<String> ONE_CLICK = java.util.Set.of("shine", "apna");

    /**
     * Job sites never applied to, whatever the daily setting: Shine (238 applications brought 1 reply) and Apna
     * (one-click; you chose to keep it off). Their jobs
     * are still found, and their companies can still be emailed.
     */
    public static final java.util.Set<String> NEVER_APPLY = java.util.Set.of("shine", "apna");

    public static boolean neverApply(Job j) {
        return j != null && (NEVER_APPLY.contains(String.valueOf(j.getSource()))
                || String.valueOf(j.getUrl()).toLowerCase(java.util.Locale.ROOT).matches("https?://([a-z0-9-]+\\.)*(shine\\.com|apna\\.co)/.*"));
    }
    static final int ONE_CLICK_PER_DAY = 15;

    /** One-click applications still allowed today (15 a day). */
    int oneClickRoomToday() {
        Instant midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();
        return (int) Math.max(0, oneClickPerDay() - jobs.countBySourceInAndFormAppliedAtAfter(ONE_CLICK, midnight));
    }

    /** 15, unless data/one-click-per-day.txt holds another number (0 = no Shine/Apna at all). */
    int oneClickPerDay() {
        return oneClickPerDayLimit();
    }

    public static int oneClickPerDayLimit() {
        try {
            java.nio.file.Path f = com.jobpilot.DataDir.get().resolve("one-click-per-day.txt");
            return java.nio.file.Files.exists(f) ? Integer.parseInt(java.nio.file.Files.readString(f).strip()) : ONE_CLICK_PER_DAY;
        } catch (java.io.IOException | NumberFormatException e) {
            return ONE_CLICK_PER_DAY;
        }
    }

    static boolean oneClick(Job j) {
        return j.getSource() != null && ONE_CLICK.contains(j.getSource());
    }

    List<Long> candidates(Profile p, List<JobStatus> statuses, int limit) {
        return candidates(p, statuses, limit, false);
    }

    /**
     * Sites that have never let an application through: 3+ jobs there ended in "needs you" and none was ever applied.
     * Their jobs aren't queued (they'd fail again and take the place of jobs that can be applied to).
     */
    java.util.Set<String> hopelessHosts() {
        java.util.Map<String, int[]> tally = new java.util.HashMap<>(); // host -> {applied, stuck}
        for (Job j : jobs.findAll()) {
            String h = host(j.getUrl());
            if (h == null) {
                continue;
            }
            if (j.getFormAppliedAt() != null) {
                tally.computeIfAbsent(h, k -> new int[2])[0]++;
            } else if (j.getStatus() == JobStatus.NEEDS_YOU) {
                tally.computeIfAbsent(h, k -> new int[2])[1]++;
            }
        }
        java.util.Set<String> out = new java.util.HashSet<>();
        // company application systems stay: their failures are form problems worth fixing, not the site itself
        tally.forEach((h, c) -> { if (c[0] == 0 && c[1] >= 3 && !h.matches(".*(greenhouse|lever|ashbyhq|smartrecruiters|rippling|workable|recruitee|breezy|pinpointhq|keka|careers-page|myworkdayjobs)\\..*")) out.add(h); });
        return out;
    }

    public static String host(String url) {
        try {
            String h = url == null ? null : java.net.URI.create(url.strip()).getHost();
            return h == null ? null : h.toLowerCase(java.util.Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Why listed jobs were left out of the last Apply all ("already tried in Chrome: 3, ..."), for the message. */
    private volatile java.util.Map<String, Integer> lastLeftOut = java.util.Map.of();

    public java.util.Map<String, Integer> lastLeftOut() {
        return lastLeftOut;
    }

    List<Long> candidates(Profile p, List<JobStatus> statuses, int limit, boolean unfinishedToo) {
        java.util.Set<String> hopeless = hopelessHosts();
        java.util.Set<String> appliedKeys = jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.APPLIED)).stream()
                .map(com.jobpilot.web.ext.ExtensionJobService::sameJobKey).collect(java.util.stream.Collectors.toSet());
        // sites that signed you out: their jobs wait until you sign in again, instead of filling the run and ending it at once;
        // one job from each still goes as a test, so once you've signed in the rest follow without waiting hours
        java.util.Set<String> signedOut = new java.util.HashSet<>(SignInNotice.sites());
        java.util.Set<String> probed = new java.util.HashSet<>();
        List<String> focus = Profile.lines(p.getFocusPlaces());
        List<String> skip = Profile.lines(p.getSkipLocations());
        Instant oldest = Instant.now().minus(Duration.ofDays(p.getMaxJobAgeDaysOrDefault()));
        java.util.Map<String, Integer> leftOut = new java.util.LinkedHashMap<>();
        java.util.function.Function<Job, String> why = j -> {
            if (j.getStatus() == JobStatus.FOUND && j.getScore() <= 0) return "didn't match your niche";
            if (!skip.isEmpty() && j.getLocation() != null && com.jobpilot.search.JobMatcher.locationMatches(j.getLocation(), skip)) return "in a place you skip";
            if (j.getTailorState() == TaskState.RUNNING) return "resume being written right now";
            if (j.getExtensionTriedAt() != null && !(unfinishedToo && j.getStatus() != JobStatus.FOUND)) return "already tried in Chrome";
            if (j.getApplyMessage() != null && !j.getApplyMessage().isBlank()) return "waiting on a problem shown on the job";
            if (neverApply(j)) return "a job site JobPilot doesn't apply on (Shine, Apna)";
            if (hopeless.contains(String.valueOf(host(j.getUrl())))) return "a site that has never let an application through";
            String h = String.valueOf(host(j.getUrl()));
            if (signedOut.contains(h) && !probed.add(h)) return "a site that needs you signed in";
            if (j.getPostedAt() != null && !j.getPostedAt().isAfter(oldest)) return "older than " + p.getMaxJobAgeDaysOrDefault() + " days";
            if (j.getTitle() == null || NOT_YOURS.matcher(j.getTitle()).find()) return "not a role for you";
            if (appliedKeys.contains(com.jobpilot.web.ext.ExtensionJobService.sameJobKey(j))) return "you already applied to this posting on another site";
            // the same check the extension's job list makes: a job it can't see would be marked tried for nothing
            if (!"link".equals(j.getSource()) && com.jobpilot.search.JobMatcher.experienceFit(j.getTitle(), j.getDescription(), p) == null)
                return "asks for more experience than you have";
            return null;
        };
        List<Long> out = statuses.stream().flatMap(s -> jobs.findByStatusOrderByScoreDescFoundAtDesc(s).stream())
                .filter(j -> {
                    String reason = why.apply(j);
                    if (reason != null && j.getStatus() != JobStatus.FOUND) leftOut.merge(reason, 1, Integer::sum);
                    return reason == null;
                })
                // tailored jobs go first; the rest use your original resume rather than waiting hours for the local AI
                // company sites first (their forms get read and confirmed); one-click sites last, within the daily cap
                .sorted(java.util.Comparator.comparing(AutoSender::oneClick)
                        .thenComparing((Job j) -> j.getTailorState() != TaskState.DONE)
                        .thenComparing(j -> !inFocus(j, focus)).thenComparing(j -> -j.getScore()))
                .filter(new java.util.function.Predicate<Job>() {
                    private int room = oneClickRoomToday();

                    @Override
                    public boolean test(Job j) {
                        boolean ok = !oneClick(j) || room-- > 0;
                        if (!ok) leftOut.merge("one-click site over today's limit", 1, Integer::sum);
                        return ok;
                    }
                })
                .limit(limit)
                .map(Job::getId)
                .toList();
        lastLeftOut = leftOut;
        return out;
    }

    private static boolean inFocus(Job j, List<String> focus) {
        return !focus.isEmpty() && j.getLocation() != null && com.jobpilot.search.JobMatcher.locationMatches(j.getLocation(), focus);
    }
}
