package com.jobpilot.web;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.outreach.ContactRepository;
import com.jobpilot.outreach.Domains;
import com.jobpilot.outreach.EmailFinderService;
import com.jobpilot.outreach.MailService;
import com.jobpilot.outreach.OutreachEmail;
import com.jobpilot.outreach.OutreachEmailRepository;
import com.jobpilot.outreach.OutreachService;
import com.jobpilot.outreach.OutreachStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;

@Controller
public class OutreachController {

    private final JobRepository jobs;
    private final ContactRepository contacts;
    private final OutreachEmailRepository emails;
    private final EmailFinderService finder;
    private final OutreachService outreach;
    private final ProfileService profiles;
    private final MailService mail;

    public OutreachController(JobRepository jobs, ContactRepository contacts, OutreachEmailRepository emails,
            EmailFinderService finder, OutreachService outreach, ProfileService profiles, MailService mail) {
        this.jobs = jobs;
        this.contacts = contacts;
        this.emails = emails;
        this.finder = finder;
        this.outreach = outreach;
        this.profiles = profiles;
        this.mail = mail;
    }

    /** The Outreach tab: every draft and sent email, with follow-ups that are due. */
    @org.springframework.beans.factory.annotation.Autowired
    private com.jobpilot.outreach.EmailSweep sweep;

    @GetMapping("/outreach")
    public String list(Model model) {
        Profile p = profiles.get();
        List<OutreachEmail> all = emails.findAllByOrderByIdDesc();
        Map<Long, Job> jobsById = jobs.findAllById(all.stream().map(OutreachEmail::getJobId).distinct().toList())
                .stream().collect(Collectors.toMap(Job::getId, Function.identity()));
        model.addAttribute("tab", "outreach");
        model.addAttribute("jobsById", jobsById);
        // bounced addresses are discarded (kept only so they're never used again); other failures can be sent again
        java.util.function.Predicate<OutreachEmail> bounced = e -> e.getStatus() == OutreachStatus.FAILED
                && e.getError() != null && e.getError().startsWith("Bounced");
        model.addAttribute("drafts", all.stream().filter(e -> (e.getStatus() == OutreachStatus.DRAFT
                || e.getStatus() == OutreachStatus.DRAFTING || e.getStatus() == OutreachStatus.FAILED) && !bounced.test(e)).toList());
        model.addAttribute("sendAllNote", outreach.sendAllNote());
        model.addAttribute("bouncedCount", all.stream().filter(bounced).count());
        model.addAttribute("followUps", all.stream().filter(outreach::followUpDue).toList());
        model.addAttribute("followUpDrafts", outreach.followUpDrafts());
        model.addAttribute("sent", all.stream().filter(e -> e.getStatus() == OutreachStatus.SENT
                || e.getStatus() == OutreachStatus.REPLIED).toList());
        model.addAttribute("followedUp", all.stream().filter(e -> e.getFollowUpOfId() != null)
                .map(OutreachEmail::getFollowUpOfId).collect(Collectors.toSet()));
        var fmt = java.time.format.DateTimeFormatter.ofPattern("dd MMM HH:mm");
        model.addAttribute("sentAt", all.stream().filter(e -> e.getSentAt() != null).collect(Collectors.toMap(OutreachEmail::getId,
                e -> fmt.format(e.getSentAt().atZone(java.time.ZoneId.systemDefault())))));
        model.addAttribute("sentToday", outreach.sentToday());
        model.addAttribute("limit", p.getDailySendLimitOrDefault());
        model.addAttribute("sendBatch", outreach.nextSendAllSize());
        model.addAttribute("canSend", p.canSendEmail());
        model.addAttribute("busy", all.stream().anyMatch(e -> e.getStatus() == OutreachStatus.DRAFTING));
        model.addAttribute("emailsLeft", sweep.left());
        // exactly the jobs "Draft emails for all of these" writes to (same rule), so the count never promises more
        model.addAttribute("readyToEmail", new java.util.ArrayList<>(outreach.readyToDraft(Integer.MAX_VALUE).keySet()));
        return "outreach";
    }

    @PostMapping("/jobs/{id}/domain")
    public String setDomain(@PathVariable Long id, @RequestParam String domain, RedirectAttributes flash) {
        Job job = findJob(id);
        String d = Domains.normalize(domain);
        if (d == null) {
            flash.addFlashAttribute("error", "That doesn't look like a website. Try something like stripe.com.");
        } else {
            job.setCompanyDomain(d);
            jobs.save(job);
            if (!Domains.hasMx(d)) {
                flash.addFlashAttribute("error", d + " can't receive email (no mail server found). Check the spelling.");
            }
        }
        return "redirect:/jobs/" + id + "#outreach";
    }

    @PostMapping("/outreach/draft-all")
    public String draftAll(RedirectAttributes flash) {
        int n = outreach.draftAll();
        flash.addFlashAttribute(n == 0 ? "error" : "message", n == 0
                ? "Nothing to draft: no job has a company hiring inbox (hr@, careers@, jobs@…) that hasn't been written to. Press Scrape Email to find more."
                : "Drafting " + n + " emails now (a few seconds). Read them below, then press Send all.");
        return "redirect:/outreach";
    }

    /** Deletes drafts to addresses whose mail server says they don't exist (nothing is sent), in the background. */
    @PostMapping("/outreach/redraft")
    public String redraft(RedirectAttributes flash) {
        Thread.ofVirtual().name("redraft").start(outreach::redraftAll);
        flash.addFlashAttribute("message", "Rewriting every unsent draft for its own company and role. Refresh in a minute.");
        return "redirect:/outreach";
    }

    @PostMapping("/outreach/clean")
    public String clean(RedirectAttributes flash) {
        Thread.ofVirtual().name("clean-drafts").start(() -> {
            int n = outreach.cleanDrafts();
            org.slf4j.LoggerFactory.getLogger(OutreachController.class).info("Removed {} drafts to addresses that don't exist", n);
        });
        flash.addFlashAttribute("message", "Checking every draft's address with its mail server. Drafts to addresses that don't exist are deleted. Refresh in a minute.");
        return "redirect:/outreach";
    }

    @PostMapping("/outreach/send-all")
    public String sendAll(RedirectAttributes flash) {
        int batch = outreach.nextSendAllSize();
        int n = outreach.sendAll();
        Profile p = profiles.get();
        String why = n > 0 ? "Checking the drafts with their mail servers (wrong addresses are deleted), then sending up to " + batch
                + " good ones 20-40 seconds apart. Refresh to watch."
                : n < 0 ? "Emails are already being sent. Refresh in a minute to see them move to Sent."
                : !p.canSendEmail() ? "Add your Gmail address and App Password on the Profile tab first."
                : outreach.sentToday() >= p.getDailySendLimitOrDefault() ? "Today's limit of " + p.getDailySendLimitOrDefault()
                        + " is reached. Raise it on the Profile tab or send the rest tomorrow."
                : "No drafts to send.";
        flash.addFlashAttribute(n > 0 || n < 0 ? "message" : "error", why);
        return "redirect:/outreach";
    }

    @PostMapping("/outreach/find-all")
    public String findAll(RedirectAttributes flash) {
        int n = sweep.startBig(com.jobpilot.outreach.EmailSweep.BIG_RUN);
        flash.addFlashAttribute("message", "Scraping HR emails at up to " + com.jobpilot.outreach.EmailSweep.BIG_RUN + " companies (your jobs, plus tech "
                + "companies from the public startup directory when fewer are waiting; " + n + " ready right now), "
                + com.jobpilot.outreach.EmailSweep.AT_ONCE + " at a time. Refresh to watch \"Emails found\" grow, then press \"Draft emails for all found\".");
        return "redirect:/outreach";
    }

    @PostMapping("/jobs/{id}/find-contacts")
    public String findContacts(@PathVariable Long id, RedirectAttributes flash) {
        findJob(id);
        flash.addFlashAttribute("message", finder.find(id));
        return "redirect:/jobs/" + id + "#outreach";
    }

    /** Add a known email, or a person's name to generate likely addresses. */
    @PostMapping("/jobs/{id}/contacts")
    public String addContact(@PathVariable Long id, @RequestParam(defaultValue = "") String email,
            @RequestParam(defaultValue = "") String name, @RequestParam(defaultValue = "") String role,
            RedirectAttributes flash) {
        Job job = findJob(id);
        try {
            if (!email.isBlank()) {
                finder.addManual(id, email, name, role);
                flash.addFlashAttribute("message", "Added " + email.strip() + ".");
            } else if (!name.isBlank()) {
                if (job.getCompanyDomain() == null) {
                    throw new IllegalArgumentException("Set the company website first, so I know the email domain.");
                }
                int n = finder.addPersonGuesses(id, name, role);
                flash.addFlashAttribute("message", "Added " + n + " likely addresses for " + name.strip()
                        + ". They're guesses: the first one (first.last@) is the most common pattern.");
            } else {
                throw new IllegalArgumentException("Type an email address, or a person's name.");
            }
        } catch (IllegalArgumentException e) {
            flash.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/jobs/" + id + "#outreach";
    }

    @PostMapping("/contacts/{id}/delete")
    public String deleteContact(@PathVariable Long id) {
        var c = contacts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        contacts.delete(c);
        return "redirect:/jobs/" + c.getJobId() + "#outreach";
    }

    @PostMapping("/contacts/{id}/draft")
    public String draft(@PathVariable Long id, RedirectAttributes flash) {
        var c = contacts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (emails.existsByJobIdAndContactIdAndFollowUpOfIdIsNull(c.getJobId(), c.getId())) {
            flash.addFlashAttribute("error", "There's already an email to " + c.getEmail() + " for this job.");
        } else {
            outreach.startDraft(id);
        }
        return "redirect:/jobs/" + c.getJobId() + "#outreach";
    }

    @PostMapping("/outreach/{id}/save")
    public String save(@PathVariable Long id, @RequestParam String subject, @RequestParam String body,
            @RequestParam(defaultValue = "false") boolean attachResume, @RequestParam(defaultValue = "") String back,
            RedirectAttributes flash) {
        OutreachEmail e = findEmail(id);
        outreach.saveDraft(id, subject, body, attachResume);
        flash.addFlashAttribute("message", "Draft saved.");
        return "redirect:" + back(back, e);
    }

    /** Saves your edits, then sends. */
    @PostMapping("/outreach/{id}/send")
    public String send(@PathVariable Long id, @RequestParam String subject, @RequestParam String body,
            @RequestParam(defaultValue = "false") boolean attachResume, @RequestParam(defaultValue = "") String back,
            RedirectAttributes flash) {
        OutreachEmail e = findEmail(id);
        outreach.saveDraft(id, subject, body, attachResume);
        try {
            outreach.send(id);
            flash.addFlashAttribute("message", "Sent to " + e.getToEmail() + ".");
        } catch (IllegalStateException ex) {
            flash.addFlashAttribute("error", ex.getMessage());
        }
        return "redirect:" + back(back, e);
    }

    @PostMapping("/outreach/{id}/replied")
    public String replied(@PathVariable Long id, @RequestParam(defaultValue = "") String back) {
        OutreachEmail e = findEmail(id);
        outreach.markReplied(id);
        return "redirect:" + back(back, e);
    }

    @PostMapping("/outreach/followups/draft-all")
    public String draftAllFollowUps(RedirectAttributes flash) {
        int n = outreach.draftAllFollowUps();
        flash.addFlashAttribute(n > 0 ? "message" : "error", n > 0
                ? "Wrote " + n + " follow-ups. They're in Drafts: read them, then press Send all follow-ups."
                : "No follow-ups due: every email sent 6 to 30 days ago already has one, got a reply, or went to a job site.");
        return "redirect:/outreach";
    }

    @PostMapping("/outreach/followups/send-all")
    public String sendAllFollowUps(RedirectAttributes flash) {
        int n = outreach.sendAllFollowUps();
        Profile p = profiles.get();
        String why = n > 0 ? "Sending " + n + " follow-ups, 4 seconds apart (checked with their mail servers first). Refresh to watch."
                : n < 0 ? "Emails are already being sent. Try again in a minute."
                : !p.canSendEmail() ? "Add your Gmail address and App Password on the Profile tab first."
                : outreach.sentToday() >= p.getDailySendLimitOrDefault() ? "Today's limit of " + p.getDailySendLimitOrDefault() + " is reached."
                : "No follow-up drafts to send. Press Write follow-ups for all first.";
        flash.addFlashAttribute(n != 0 ? "message" : "error", why);
        return "redirect:/outreach";
    }

    @PostMapping("/outreach/{id}/followup")
    public String followUp(@PathVariable Long id, @RequestParam(defaultValue = "") String back,
            RedirectAttributes flash) {
        OutreachEmail e = findEmail(id);
        if (outreach.hasFollowUp(id)) {
            flash.addFlashAttribute("message", "This email already has a follow-up: it's in Drafts (or was sent).");
            return "redirect:" + back(back, e);
        }
        outreach.draftFollowUp(id);
        flash.addFlashAttribute("message", "Follow-up drafted: it's at the top of Drafts. Check it and press Send.");
        return "redirect:" + back(back, e);
    }

    @PostMapping("/outreach/{id}/delete")
    public String delete(@PathVariable Long id, @RequestParam(defaultValue = "") String back) {
        OutreachEmail e = findEmail(id);
        outreach.delete(id);
        return "redirect:" + back(back, e);
    }

    /** Logs in to Gmail without sending anything. */
    @PostMapping("/profile/email-test")
    public String testEmail(RedirectAttributes flash) {
        try {
            mail.testLogin(profiles.get());
            flash.addFlashAttribute("message", "Gmail login works. You can send outreach emails.");
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            flash.addFlashAttribute("error", m.contains("535") || m.toLowerCase().contains("authentication")
                    ? "Gmail rejected the login. Make sure you use an App Password, not your normal password."
                    : "Couldn't log in to Gmail: " + m);
        }
        return "redirect:/profile#email";
    }

    @PostMapping("/profile/email-forget")
    public String forget(RedirectAttributes flash) {
        profiles.forgetEmailPassword();
        flash.addFlashAttribute("message", "App Password removed from this computer.");
        return "redirect:/profile#email";
    }

    private Job findJob(Long id) {
        return jobs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private OutreachEmail findEmail(Long id) {
        return emails.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String back(String back, OutreachEmail e) {
        return back.isEmpty() ? "/jobs/" + e.getJobId() + "#outreach" : Web.safeBack(back);
    }
}
