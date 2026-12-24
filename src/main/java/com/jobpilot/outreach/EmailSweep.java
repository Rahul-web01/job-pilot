package com.jobpilot.outreach;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;

/**
 * Finds hiring emails for every job you applied to, a few at a time in the background, so the Outreach tab fills up
 * without pressing "Find contacts" on each job. It only finds addresses: every email is still a draft you approve.
 */
@Service
public class EmailSweep {

    private static final Logger log = LoggerFactory.getLogger(EmailSweep.class);
    static final int PER_ROUND = 30;
    /** Companies scraped at the same time (each reads its pages in parallel too). */
    static final int AT_ONCE = 24;

    private final JobRepository jobs;
    private final EmailFinderService finder;
    private final AtomicBoolean busy = new AtomicBoolean();

    public EmailSweep(JobRepository jobs, EmailFinderService finder) {
        this.jobs = jobs;
        this.finder = finder;
    }

    /** Jobs not looked at yet: applied first, then emailed/interview ones. */
    List<Job> waiting(int max) {
        return jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.APPLIED, JobStatus.INTERVIEW, JobStatus.EMAILED, JobStatus.TAILORED, JobStatus.SHORTLISTED, JobStatus.NEEDS_YOU, JobStatus.FOUND)).stream()
                .filter(j -> j.getContactsCheckedAt() == null)
                .limit(max)
                .toList();
    }

    @Scheduled(initialDelay = 90_000, fixedDelay = 60_000)
    public void round() {
        run(Math.max(PER_ROUND, wanted)); // a "Scrape Email" press that came while a round was busy is done here
    }

    /** How many companies a "Scrape Email" press asked for (0 when none is waiting). */
    private volatile int wanted;

    /** "Find emails for all applied jobs": up to {@code max} now, in the background. Returns how many will be looked at. */
    public int startNow(int max) {
        int n = waiting(max).size();
        if (n > 0) {
            wanted = max;
            Thread.ofVirtual().name("email-sweep").start(() -> run(max));
        }
        return n;
    }

    private void run(int max) {
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        try {
            // 4 companies at a time: each one reads a few public pages
            java.util.concurrent.Semaphore gate = new java.util.concurrent.Semaphore(AT_ONCE);
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                for (Job j : waiting(max)) {
                    pool.submit(() -> {
                        gate.acquireUninterruptibly();
                        try {
                            log.info("Emails for {}: {}", j.getCompany(), finder.find(j.getId()));
                        } catch (Exception e) {
                            log.warn("Email finder failed for {}: {}", j.getCompany(), e.getMessage());
                        } finally {
                            gate.release();
                        }
                        jobs.findById(j.getId()).ifPresent(fresh -> {
                            fresh.setContactsCheckedAt(Instant.now());
                            jobs.save(fresh);
                        });
                    });
                }
            }
            if (max >= wanted) {
                wanted = 0;
            }
        } finally {
            busy.set(false);
        }
    }

    public long left() {
        return waiting(10_000).size();
    }
}
