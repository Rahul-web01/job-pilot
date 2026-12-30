package com.jobpilot.web;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.jobpilot.job.JobRepository;
import com.jobpilot.outreach.ContactRepository;
import com.jobpilot.outreach.EmailSweep;
import com.jobpilot.outreach.OutreachEmailRepository;
import com.jobpilot.outreach.OutreachStatus;
import com.jobpilot.search.JobSearchService;
import com.jobpilot.web.ext.ExtensionLogService;
import com.jobpilot.web.ext.ExtensionQueueService;

/**
 * What's happening right now, for the live lines under the buttons (Apply all, Scrape Email, Draft all), so a press
 * visibly starts something. Read by JobPilot's own pages every few seconds.
 */
@RestController
public class StatusController {

    private final JobRepository jobs;
    private final ContactRepository contacts;
    private final OutreachEmailRepository emails;
    private final EmailSweep sweep;
    private final JobSearchService search;
    private final ExtensionQueueService queue;
    private final ExtensionLogService extLog;

    public StatusController(JobRepository jobs, ContactRepository contacts, OutreachEmailRepository emails, EmailSweep sweep,
            JobSearchService search, ExtensionQueueService queue, ExtensionLogService extLog) {
        this.jobs = jobs;
        this.contacts = contacts;
        this.emails = emails;
        this.sweep = sweep;
        this.search = search;
        this.queue = queue;
        this.extLog = extLog;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private AutoSender sender;

    @GetMapping("/api/status")
    public Map<String, Object> status() {
        Instant midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant();
        Instant asked = LocalOnlyFilter.lastExtensionCall();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appliedToday", jobs.countByFormAppliedAtAfter(midnight));
        out.put("applyQueued", queue.waiting());
        out.put("closedSkippedToday", sender.closedToday());
        out.put("stopped", queue.isStopped());
        // the extension asks for work every few seconds while Chrome is open: silence means Chrome is closed
        out.put("extensionSeenSecondsAgo", asked == null ? -1 : Duration.between(asked, Instant.now()).toSeconds());
        out.put("extensionLast", extLog.last());
        out.put("searching", search.isRunning());
        out.put("scraping", sweep.isBusy());
        out.put("companiesLeft", sweep.left());
        out.put("emailsFoundToday", contacts.countByCreatedAtAfter(midnight));
        out.put("drafting", emails.countByStatus(OutreachStatus.DRAFTING));
        out.put("draftsReady", emails.countByStatus(OutreachStatus.DRAFT));
        return out;
    }
}
