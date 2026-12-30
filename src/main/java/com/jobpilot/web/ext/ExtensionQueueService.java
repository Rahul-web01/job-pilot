package com.jobpilot.web.ext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.jobpilot.apply.LinkApplyService;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;

/** The in-memory run queue the extension collects from, plus the "Stop all" switch that is remembered in a file. */
@Service
public class ExtensionQueueService {

    /** "Stop all" is remembered in this file, so a restart doesn't start applying again. */
    private static final Path STOP_FILE_NAME = Path.of("stopped");

    private static Path stopFile() {
        return com.jobpilot.DataDir.get().resolve(STOP_FILE_NAME);
    }

    /** {@code count} best jobs, or exactly the jobs in {@code ids} when given. */
    public record RunRequest(int count, List<Long> ids) {
    }

    private final JobRepository jobs;

    /** A run you asked for (from here or the command line) that the extension hasn't picked up yet. */
    private final AtomicReference<RunRequest> pendingRun = new AtomicReference<>(new RunRequest(0, List.of()));

    private final LinkApplyService links;

    public ExtensionQueueService(JobRepository jobs, LinkApplyService links) {
        this.jobs = jobs;
        this.links = links;
    }

    /** Jobs found on job sites come here once they're tailored (registered after construction, not from it). */
    @jakarta.annotation.PostConstruct
    void listenForBoardJobs() {
        links.onReady(this::queue);
    }

    /**
     * The queue lives in memory: after a restart, jobs queued in the last 30 days that never got a result (applied,
     * skipped, needs login, questions) are put back, instead of staying "tried" without ever being opened.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void restoreQueue() {
        if (isStopped()) {
            return;
        }
        Instant since = Instant.now().minus(Duration.ofDays(30));
        List<Long> lost = Stream.of(JobStatus.TAILORED, JobStatus.SHORTLISTED)
                .flatMap(st -> jobs.findByStatusOrderByScoreDescFoundAtDesc(st).stream())
                .filter(j -> j.getExtensionTriedAt() != null && j.getExtensionTriedAt().isAfter(since))
                .filter(j -> j.getApplyMessage() == null || j.getApplyMessage().isBlank())
                .map(Job::getId).toList();
        if (!lost.isEmpty()) {
            pendingRun.set(new RunRequest(0, lost));
            LoggerFactory.getLogger(ExtensionQueueService.class).info("Put {} unfinished jobs back in the apply queue", lost.size());
        }
    }

    public boolean isStopped() {
        return Files.exists(stopFile());
    }

    /** Stops everything: the waiting queue is emptied and the extension closes its tabs, until you resume. */
    public void stopAll() {
        try {
            Files.createDirectories(stopFile().getParent());
            Files.writeString(stopFile(), Instant.now().toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        untry(pendingRun.getAndSet(new RunRequest(0, List.of())).ids());
    }

    /** Jobs taken out of the queue without being opened: the auto-sender may pick them again. */
    private void untry(List<Long> ids) {
        for (Long id : ids) {
            jobs.findById(id).ifPresent(j -> {
                j.setExtensionTriedAt(null);
                jobs.save(j);
            });
        }
    }

    /** Carries on: the jobs that were queued but never finished go back in the queue. */
    public void resume() {
        try {
            Files.deleteIfExists(stopFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        restoreQueue();
    }

    /** One job you chose: goes to the front of the queue, so the extension opens it next. */
    public void queueFirst(Long id) {
        try {
            Files.deleteIfExists(stopFile()); // you asked for this job: that ends a stop
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        jobs.findById(id).ifPresent(j -> {
            j.setExtensionTriedAt(Instant.now());
            jobs.save(j);
        });
        pendingRun.updateAndGet(r -> {
            List<Long> all = new ArrayList<>();
            all.add(id);
            r.ids().stream().filter(x -> !x.equals(id)).forEach(all::add);
            return new RunRequest(r.count(), all);
        });
    }

    /** Adds jobs to the run the extension picks up next (keeping any already waiting). */
    public void queue(List<Long> ids) {
        for (Long id : ids) { // remembered, so the auto-sender doesn't send it again
            jobs.findById(id).ifPresent(j -> {
                j.setExtensionTriedAt(Instant.now());
                jobs.save(j);
            });
        }
        pendingRun.updateAndGet(r -> {
            List<Long> all = new ArrayList<>(r.ids());
            ids.stream().filter(id -> !all.contains(id)).forEach(all::add);
            return new RunRequest(r.count(), all); // no cap here: the extension collects 60 at a time
        });
    }

    /** Asks the extension to apply to {@code count} jobs; it checks every half minute. */
    public RunRequest requestRun(RunRequest request) {
        List<Long> ids = request.ids() == null ? List.of() : request.ids().stream().limit(60).toList();
        RunRequest old = pendingRun.getAndSet(new RunRequest(Math.max(0, Math.min(60, request.count())), ids));
        untry(old.ids().stream().filter(id -> !ids.contains(id)).toList());
        return pendingRun.get();
    }

    /** True when no jobs are waiting for the extension to collect. */
    public boolean nothingWaiting() {
        RunRequest r = pendingRun.get();
        return r.count() == 0 && r.ids().isEmpty();
    }

    /** Jobs waiting for the extension to collect. */
    public int waiting() {
        return pendingRun.get().ids().size();
    }

    /** The extension collects the waiting run (once). */
    public RunRequest takeRun() {
        if (isStopped()) {
            return new RunRequest(0, List.of());
        }
        // at most 60 per run: the rest stay waiting for the next collection instead of being dropped
        RunRequest[] taken = new RunRequest[1];
        pendingRun.updateAndGet(r -> {
            taken[0] = new RunRequest(r.count(), r.ids().stream().limit(60).toList());
            return new RunRequest(0, r.ids().stream().skip(60).toList());
        });
        return new RunRequest(taken[0].count(), withinOneClickCap(taken[0].ids()));
    }

    /** Shine/Apna jobs handed to the extension today, so jobs found on those sites can't pass the daily cap. */
    private java.time.LocalDate handedDay = java.time.LocalDate.now();
    private int handedToday;

    /**
     * Every way a job reaches the extension ends here, so the one-click cap (data/one-click-per-day.txt, 15) holds
     * for all of them: jobs found on Shine pages, restored after a restart, or queued by the auto-sender.
     */
    synchronized List<Long> withinOneClickCap(List<Long> ids) {
        java.time.LocalDate today = java.time.LocalDate.now();
        if (!today.equals(handedDay)) {
            handedDay = today;
            handedToday = 0;
        }
        Instant midnight = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();
        long room = Math.max(0, com.jobpilot.web.AutoSender.oneClickPerDayLimit()
                - Math.max(handedToday, jobs.countBySourceInAndFormAppliedAtAfter(com.jobpilot.web.AutoSender.ONE_CLICK, midnight)));
        List<Long> out = new ArrayList<>();
        for (Long id : ids) {
            Job j = jobs.findById(id).orElse(null);
            boolean oneClick = j != null && j.getSource() != null && com.jobpilot.web.AutoSender.ONE_CLICK.contains(j.getSource());
            if (com.jobpilot.web.AutoSender.neverApply(j)) { // Shine: never applied to
                continue;
            }
            if (!oneClick) {
                out.add(id);
            } else if (room > 0) {
                room--;
                handedToday++;
                out.add(id);
            } else { // over today's cap: left untried, so it can go tomorrow
                j.setExtensionTriedAt(null);
                jobs.save(j);
            }
        }
        return out;
    }
}
