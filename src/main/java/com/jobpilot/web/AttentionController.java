package com.jobpilot.web;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.outreach.OutreachEmailRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * What only you can do right now, for the extension to show as desktop notifications: sites that signed you out
 * (with how many jobs wait there) and email drafts waiting for your Send. Everything else JobPilot does by itself.
 */
@RestController
public class AttentionController {

    private final JobRepository jobs;
    private final OutreachEmailRepository emails;

    public AttentionController(JobRepository jobs, OutreachEmailRepository emails) {
        this.jobs = jobs;
        this.emails = emails;
    }

    public record Item(String key, String title, String message, String open) {
    }

    @GetMapping("/api/ext/attention")
    public List<Item> attention(@RequestHeader(value = ExtensionAuth.HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        List<Item> out = new ArrayList<>();
        List<String> sites = SignInNotice.sites();
        if (!sites.isEmpty()) {
            Map<String, Integer> waiting = new HashMap<>();
            for (Job j : jobs.findAll()) {
                if (j.getFormAppliedAt() == null && (j.getStatus() == JobStatus.TAILORED || j.getStatus() == JobStatus.SHORTLISTED)) {
                    String h = AutoSender.host(j.getUrl());
                    if (h != null && sites.contains(h)) {
                        waiting.merge(h, 1, Integer::sum);
                    }
                }
            }
            for (String s : sites) {
                int n = waiting.getOrDefault(s, 0);
                if (n > 0) {
                    out.add(new Item("signin:" + s, "Sign in to " + s,
                            n + " job" + (n == 1 ? "" : "s") + " there wait for you to sign in (in your own Chrome window). JobPilot applies to them right after.",
                            "https://" + s + "/"));
                }
            }
        }
        long drafts = emails.findByStatusOrderByCreatedAtDesc(com.jobpilot.outreach.OutreachStatus.DRAFT).size();
        if (drafts > 0) {
            out.add(new Item("drafts", drafts + " email drafts are ready",
                    "Open Outreach, press Read all, then Send all.", "http://localhost:8080/outreach"));
        }
        return out;
    }
}
