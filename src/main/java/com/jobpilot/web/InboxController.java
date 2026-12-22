package com.jobpilot.web;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.jobpilot.inbox.InboxReply;
import com.jobpilot.inbox.InboxReplyRepository;
import com.jobpilot.inbox.InboxService;
import com.jobpilot.inbox.ReplyKind;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;

/** The Inbox tab: company replies to your applications and emails, sorted, with a drafted reply to check and send. */
@Controller
public class InboxController {

    private final InboxService inbox;
    private final InboxReplyRepository replies;
    private final JobRepository jobs;

    public InboxController(InboxService inbox, InboxReplyRepository replies, JobRepository jobs) {
        this.inbox = inbox;
        this.replies = replies;
        this.jobs = jobs;
    }

    @GetMapping("/inbox")
    public String list(Model model) {
        List<InboxReply> all = replies.findAllByOrderByReceivedAtDesc();
        Map<Long, Job> jobsById = jobs.findAllById(all.stream().map(InboxReply::getJobId).filter(java.util.Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Job::getId, Function.identity()));
        model.addAttribute("tab", "inbox");
        model.addAttribute("jobsById", jobsById);
        model.addAttribute("toAnswer", all.stream().filter(r -> r.getState() == InboxReply.State.NEW).toList());
        model.addAttribute("history", all.stream().filter(r -> r.getState() != InboxReply.State.NEW).toList());
        Map<ReplyKind, Long> counts = all.stream().collect(Collectors.groupingBy(InboxReply::getKind, () -> new java.util.EnumMap<>(ReplyKind.class), Collectors.counting()));
        model.addAttribute("counts", counts);
        model.addAttribute("kinds", Arrays.asList(ReplyKind.values()));
        model.addAttribute("lastResult", inbox.lastResult());
        return "inbox";
    }

    @PostMapping("/inbox/check")
    public String check(RedirectAttributes flash) {
        flash.addFlashAttribute("message", inbox.check());
        return "redirect:/inbox";
    }

    @PostMapping("/inbox/redraft")
    public String redraft(RedirectAttributes flash) {
        flash.addFlashAttribute("message", "Read " + inbox.redraftOpen() + " unanswered emails again and rewrote their replies. "
                + "Emails that need no answer (bounces, ratings, confirmations) were moved out.");
        return "redirect:/inbox";
    }

    @PostMapping("/inbox/send-all")
    public String sendAll(RedirectAttributes flash) {
        int[] r = inbox.sendAllDrafts();
        flash.addFlashAttribute(r[2] > 0 ? "error" : "message", "Sent " + r[0] + " replies."
                + (r[1] > 0 ? " " + r[1] + " still have a [Please answer: …] line: fill it in and send those yourself." : "")
                + (r[2] > 0 ? " " + r[2] + " failed: see the message on each." : ""));
        return "redirect:/inbox";
    }

    @PostMapping("/inbox/{id}/send")
    public String send(@PathVariable Long id, @RequestParam(defaultValue = "") String draft, RedirectAttributes flash) {
        try {
            inbox.send(id, draft);
            flash.addFlashAttribute("message", "Reply sent.");
        } catch (Exception e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/inbox";
    }

    @PostMapping("/inbox/{id}/save")
    public String save(@PathVariable Long id, @RequestParam(defaultValue = "") String draft, RedirectAttributes flash) {
        inbox.saveDraft(id, draft);
        flash.addFlashAttribute("message", "Draft saved.");
        return "redirect:/inbox";
    }

    @PostMapping("/inbox/{id}/done")
    public String done(@PathVariable Long id) {
        inbox.done(id);
        return "redirect:/inbox";
    }

    @PostMapping("/inbox/{id}/kind")
    public String kind(@PathVariable Long id, @RequestParam ReplyKind kind, RedirectAttributes flash) {
        inbox.setKind(id, kind);
        flash.addFlashAttribute("message", "Marked as " + kind.getLabel() + "; the job's status follows.");
        return "redirect:/inbox";
    }
}
