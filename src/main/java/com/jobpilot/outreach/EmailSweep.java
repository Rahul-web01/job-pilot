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
    static final int PER_ROUND = 60;
    /** Companies scraped at the same time (each reads its pages in parallel too). */
    public static final int AT_ONCE = 250;
    static final int PER_COMPANY_SECONDS = 60;
    private static final java.util.concurrent.ExecutorService LOOKUPS = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();

    private final JobRepository jobs;
    private final EmailFinderService finder;
    private final AtomicBoolean busy = new AtomicBoolean();

    /** Companies one "Scrape Email" press covers. */
    public static final int BIG_RUN = 250;
    private CompanyDirectory directory;

    public EmailSweep(JobRepository jobs, EmailFinderService finder) {
        this.jobs = jobs;
        this.finder = finder;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDirectory(CompanyDirectory directory) {
        this.directory = directory;
    }

    /**
     * "Scrape Email": up to {@code max} companies in the background. When fewer than that are waiting, more tech
     * companies are added from the public startup directory first, so a press always has plenty to scrape.
     */
    public int startBig(int max) {
        int ready = waiting(max).size();
        Thread.ofVirtual().name("email-sweep-big").start(() -> {
            if (waiting(max).size() < max && directory != null) {
                directory.importCompanies();
            }
            wanted = max;
            run(max);
        });
        return ready;
    }

    /** Once a day, top up the companies to scrape from the directory (new startups get added there all the time). */
    @Scheduled(cron = "0 15 6 * * *")
    public void dailyDirectory() {
        if (directory != null && waiting(BIG_RUN).size() < BIG_RUN) {
            directory.importCompanies();
        }
    }

    /** Once after each start, a few minutes in: company lists added in a new version are read at once, not days later. */
    @Scheduled(initialDelay = 4 * 60_000, fixedDelay = Long.MAX_VALUE)
    public void directoryAfterStart() {
        if (directory != null) {
            directory.importCompanies();
        }
    }

    /** Jobs not looked at yet: applied first, then emailed/interview ones. */
    static final List<JobStatus> SCANNED = List.of(JobStatus.APPLIED, JobStatus.INTERVIEW, JobStatus.EMAILED, JobStatus.TAILORED,
            JobStatus.SHORTLISTED, JobStatus.NEEDS_YOU, JobStatus.FOUND, JobStatus.PROSPECT);

    List<Job> waiting(int max) {
        // ids from the database, then only those rows: loading every job (thousands of directory companies) took minutes
        List<Long> ids = jobs.idsNeedingContacts(SCANNED, Instant.now().minus(java.time.Duration.ofDays(3)),
                org.springframework.data.domain.PageRequest.of(0, Math.max(1, max)));
        java.util.Map<Long, Job> byId = new java.util.HashMap<>();
        jobs.findAllById(ids).forEach(j -> byId.put(j.getId(), j));
        return ids.stream().map(byId::get).filter(java.util.Objects::nonNull).toList();
    }

    @Scheduled(initialDelay = 90_000, fixedDelay = 60_000)
    public void round() {
        // in its own thread: a run now keeps going until no company is left, which mustn't hold a scheduler thread
        if (!busy.get()) {
            Thread.ofVirtual().name("email-sweep-round").start(() -> run(Math.max(PER_ROUND, wanted)));
        }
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
        if (OutreachService.paused()) {
            return;
        }
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        try {
            // batch after batch with no pause between them, until every company has been looked at (or you pause)
            // each batch is at most AT_ONCE companies, all looked at together
            for (List<Job> batch = waiting(AT_ONCE); !batch.isEmpty() && !OutreachService.paused(); batch = waiting(AT_ONCE))
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                for (Job j : batch) {
                    pool.submit(() -> {
                        // at most a minute per company: a site or mail server that hangs would hold up the whole round
                        // on its own long-lived executor: this batch's pool is already shutting down (a submit there is
                        // refused and the company silently dropped), and a lookup stuck past its minute mustn't hold the batch
                        java.util.concurrent.Future<String> f = LOOKUPS.submit(() -> finder.find(j.getId()));
                        try {
                            log.info("Emails for {}: {}", j.getCompany(), f.get(PER_COMPANY_SECONDS, java.util.concurrent.TimeUnit.SECONDS));
                        } catch (java.util.concurrent.TimeoutException e) {
                            f.cancel(true);
                            log.info("Emails for {}: its website took over {} s, skipped for now", j.getCompany(), PER_COMPANY_SECONDS);
                        } catch (Exception e) {
                            log.warn("Email finder failed for {}: {}", j.getCompany(), e.getMessage());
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

    public boolean isBusy() {
        return busy.get();
    }

    public long left() {
        // a count, not the rows: the status page asks this every few seconds
        return jobs.countNeedingContacts(SCANNED, Instant.now().minus(java.time.Duration.ofDays(3)));
    }
}
