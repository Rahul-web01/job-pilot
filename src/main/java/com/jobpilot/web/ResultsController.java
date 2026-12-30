package com.jobpilot.web;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.jobpilot.inbox.InboxReply;
import com.jobpilot.inbox.InboxReplyRepository;
import com.jobpilot.inbox.ReplyKind;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.outreach.OutreachEmail;
import com.jobpilot.outreach.OutreachEmailRepository;
import com.jobpilot.outreach.OutreachStatus;

/**
 * The Results tab: for each place jobs come from (LinkedIn, Naukri, Greenhouse...) and each way of applying (the
 * company's form, an email to HR), how many applications got a real reply, an interview or a rejection. Shows where
 * effort pays off, so searching and applying can lean that way.
 */
@Controller
public class ResultsController {

    /** A person answered: not an auto-reply, a bounce or an "application received". */
    static final Set<ReplyKind> HUMAN = EnumSet.of(ReplyKind.INTERVIEW, ReplyKind.ASSESSMENT, ReplyKind.OFFER, ReplyKind.NEEDS_INFO,
            ReplyKind.REJECTED, ReplyKind.APPLY_ON_SITE, ReplyKind.WRONG_CONTACT);
    static final Set<ReplyKind> MOVING = EnumSet.of(ReplyKind.INTERVIEW, ReplyKind.ASSESSMENT, ReplyKind.OFFER);

    public static final class Row {
        public final String name;
        public int found, applied, emailed, replied, interviews, rejected;

        Row(String name) {
            this.name = name;
        }

        public int reached() { return applied + emailed; }
        public int replyRate() { return reached() == 0 ? 0 : Math.round(100f * replied / reached()); }
        public int interviewRate() { return reached() == 0 ? 0 : Math.round(100f * interviews / reached()); }
    }

    public record Report(List<Row> bySource, List<Row> byChannel, Row total, int days) {
    }

    private final JobRepository jobs;
    private final OutreachEmailRepository emails;
    private final InboxReplyRepository replies;
    private final com.jobpilot.source.CompanyRegistryImport registry;

    public ResultsController(JobRepository jobs, OutreachEmailRepository emails, InboxReplyRepository replies,
            com.jobpilot.source.CompanyRegistryImport registry) {
        this.jobs = jobs;
        this.emails = emails;
        this.replies = replies;
        this.registry = registry;
    }

    @org.springframework.web.bind.annotation.PostMapping("/results/registry")
    public String checkRegistry(org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        if (registry.running()) {
            flash.addFlashAttribute("error", "The career-ops company list is already being checked: " + registry.note());
        } else {
            Thread.ofVirtual().name("registry-import").start(registry::importAll);
            flash.addFlashAttribute("message", "Checking the career-ops company list now. It reads each company's public job list once"
                    + " (tens of thousands, about an hour); companies hiring in India are added to your searches.");
        }
        return "redirect:/results#companies";
    }

    @GetMapping("/results")
    public String results(@RequestParam(defaultValue = "90") int days, Model model) {
        int d = Math.max(7, Math.min(days, 3650));
        model.addAttribute("tab", "results");
        model.addAttribute("report", report(jobs.findAll(), emails.findAll(), replies.findAll(), d));
        model.addAttribute("registryNote", registry.note());
        model.addAttribute("registryRunning", registry.running());
        return "results";
    }

    static String sourceName(String source) {
        if (source == null || source.isBlank()) return "Other";
        String s = source.toLowerCase(Locale.ROOT);
        String first = s.split("[^a-z0-9]+")[0];
        return first.isEmpty() ? "Other" : Character.toUpperCase(first.charAt(0)) + first.substring(1);
    }

    static Report report(List<Job> all, List<OutreachEmail> mails, List<InboxReply> inbox, int days) {
        Instant since = Instant.now().minus(Duration.ofDays(days));
        Set<Long> emailed = new HashSet<>();
        for (OutreachEmail m : mails) {
            if (m.getJobId() != null && (m.getStatus() == OutreachStatus.SENT || m.getStatus() == OutreachStatus.REPLIED)) emailed.add(m.getJobId());
        }
        Map<Long, Boolean> replied = new LinkedHashMap<>(), moving = new LinkedHashMap<>(), rejected = new LinkedHashMap<>();
        for (InboxReply r : inbox) {
            if (r.getJobId() == null || r.getKind() == null || !HUMAN.contains(r.getKind())) continue;
            replied.put(r.getJobId(), true);
            if (MOVING.contains(r.getKind())) moving.put(r.getJobId(), true);
            if (r.getKind() == ReplyKind.REJECTED) rejected.put(r.getJobId(), true);
        }
        Map<String, Row> bySource = new LinkedHashMap<>();
        Row form = new Row("Applied on the company's site"), mail = new Row("Emailed HR"), total = new Row("All");
        for (Job j : all) {
            if (j.getFoundAt() == null || j.getFoundAt().isBefore(since) || j.getStatus() == JobStatus.NOT_FIT) continue;
            Row row = bySource.computeIfAbsent(sourceName(j.getSource()), Row::new);
            boolean didApply = j.getFormAppliedAt() != null || j.getStatus() == JobStatus.APPLIED;
            boolean didEmail = emailed.contains(j.getId());
            boolean got = replied.containsKey(j.getId()) || j.getStatus() == JobStatus.INTERVIEW || j.getStatus() == JobStatus.OFFER;
            boolean interview = moving.containsKey(j.getId()) || j.getStatus() == JobStatus.INTERVIEW || j.getStatus() == JobStatus.OFFER;
            boolean no = rejected.containsKey(j.getId()) || j.getStatus() == JobStatus.REJECTED;
            for (Row r : List.of(row, total)) {
                r.found++;
                if (didApply) r.applied++;
                if (didEmail) r.emailed++;
                if (didApply || didEmail) {
                    if (got) r.replied++;
                    if (interview) r.interviews++;
                    if (no) r.rejected++;
                }
            }
            for (Row r : List.of(form, mail)) {
                boolean mine = r == form ? didApply : didEmail;
                if (!mine) continue;
                r.found++;
                if (r == form) r.applied++; else r.emailed++;
                if (got) r.replied++;
                if (interview) r.interviews++;
                if (no) r.rejected++;
            }
        }
        List<Row> sources = new ArrayList<>(bySource.values());
        sources.removeIf(r -> r.reached() == 0 && r.found < 5);
        sources.sort(Comparator.comparingInt((Row r) -> r.interviews).thenComparingInt(Row::reached).reversed()
                .thenComparing(r -> r.name));
        return new Report(sources, List.of(form, mail), total, days);
    }
}
