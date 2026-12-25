package com.jobpilot.web.ext;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.ProfileService;

/** What the extension reports back about a job: applied, skipped, gave up, needs you, has questions. */
@Service
public class ExtensionStatusService {

    /** What the site showed after Submit, kept as proof that the application went through. */
    public record Confirmation(String evidence, String url) {
    }

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final ExtensionJobService jobService;

    public ExtensionStatusService(JobRepository jobs, ProfileService profiles, ExtensionJobService jobService) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.jobService = jobService;
    }

    /** Chrome couldn't finish a form without you (robot check, sign-in, no form): noted, so it isn't queued again and again. */
    public Map<String, String> gaveUp(Long id) {
        Job job = jobService.find(id);
        if (job.getApplyMessage() == null || job.getApplyMessage().isBlank()) {
            job.setApplyMessage("Chrome couldn't finish this form without you (robot check, sign-in or no form). Open it to apply yourself.");
            parkForYou(job);
            jobs.save(job);
        }
        return Map.of("status", job.getStatus().name());
    }

    /** The job's own page shows it's somewhere you skip: marks it Skipped so it doesn't come back. */
    public Map<String, String> skip(Long id, String reason) {
        Job job = jobService.find(id);
        if (job.getStatus() != JobStatus.APPLIED) {
            String why = reason == null ? "" : reason;
            // only a closed job is Skipped; one in a place you skip is simply not a fit
            job.setStatus(why.toLowerCase(Locale.ROOT).contains("closed") ? JobStatus.SKIPPED : JobStatus.NOT_FIT);
            job.setStatusChangedAt(Instant.now());
            job.setApplyMessage("Skipped by the extension: " + why);
            jobs.save(job);
        }
        return Map.of("status", job.getStatus().name());
    }

    /** A form stopped at questions only you can answer: list them on the Profile page, retry the job once answered. */
    public Map<String, String> questions(Long id, List<String> questions) {
        Job job = jobService.find(id);
        if (questions != null && !questions.isEmpty()) {
            profiles.addOpenQuestions(questions);
            job.setWaitingAnswers(true);
            jobs.save(job);
        }
        return Map.of("ok", "true");
    }

    /** The extension reached a sign-in / sign-up page for this job: noted on the job so you know where to sign in. */
    public Map<String, String> needsLogin(Long id, String url) {
        Job job = jobService.find(id);
        String host = "";
        try {
            host = URI.create(url == null ? "" : url).getHost();
        } catch (Exception e) {
            // keep it blank
        }
        job.setApplyMessage("Needs your account" + (host == null || host.isBlank() ? "" : " on " + host)
                + ": sign in (or sign up) there, then press Do this tab. The tab was left open.");
        parkForYou(job);
        jobs.save(job);
        return Map.of("ok", "yes");
    }

    /** You submitted the form: marks the job Applied. */
    public Map<String, String> applied(Long id, Confirmation confirmation) {
        Job job = jobService.find(id);
        job.setStatus(JobStatus.APPLIED);
        job.setStatusChangedAt(Instant.now());
        job.setApplyMessage(confirmation == null || confirmation.evidence() == null
                ? "Marked as applied on " + LocalDate.now() + " (from the extension)."
                : appliedMessage(LocalDateTime.now(), confirmation));
        jobs.save(job);
        return Map.of("status", "APPLIED");
    }

    /** A form only you can finish moves to Needs you, with the reason kept: open it and apply yourself. */
    private static void parkForYou(Job job) {
        if (job.getStatus() == JobStatus.TAILORED || job.getStatus() == JobStatus.SHORTLISTED || job.getStatus() == JobStatus.FOUND) {
            job.setStatus(JobStatus.NEEDS_YOU);
            job.setStatusChangedAt(Instant.now());
        }
    }

    static String appliedMessage(LocalDateTime at, Confirmation c) {
        String said = c.evidence().replaceAll("\\s+", " ").strip();
        if (said.length() > 300) {
            said = said.substring(0, 300) + "…";
        }
        return "Submitted by the extension on " + at.toLocalDate() + " at " + at.toLocalTime().withSecond(0).withNano(0)
                + ". The site said: \"" + said + "\"" + (c.url() == null || c.url().isBlank() ? "" : " (" + c.url() + ")")
                + ". A screenshot is in data/ext-shots.";
    }
}
