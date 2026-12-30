package com.jobpilot.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.jobpilot.apply.ApplyService;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.job.TaskState;
import com.jobpilot.outreach.ContactRepository;
import com.jobpilot.outreach.OutreachService;
import com.jobpilot.outreach.OutreachStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.tailor.PdfService;
import com.jobpilot.tailor.TailorService;

@Controller
public class ApplyController {

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final TailorService tailor;
    private final ApplyService apply;
    private final PdfService pdfs;
    private final ContactRepository contacts;
    private final OutreachService outreach;
    private final com.jobpilot.apply.LinkApplyService links;

    public ApplyController(JobRepository jobs, ProfileService profiles, TailorService tailor, ApplyService apply,
            PdfService pdfs, ContactRepository contacts, OutreachService outreach, com.jobpilot.apply.LinkApplyService links) {
        this.links = links;
        this.jobs = jobs;
        this.profiles = profiles;
        this.tailor = tailor;
        this.apply = apply;
        this.pdfs = pdfs;
        this.contacts = contacts;
        this.outreach = outreach;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.jobpilot.tailor.InterviewPrepService interviews;
    @org.springframework.beans.factory.annotation.Autowired
    private AutoSender sender;
    @org.springframework.beans.factory.annotation.Autowired
    private ExtensionController extension;

    @org.springframework.web.bind.annotation.PostMapping("/jobs/{id}/apply-now")
    public String applyNow(@org.springframework.web.bind.annotation.PathVariable Long id,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "/apply") String back,
            org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        sender.applyOne(id);
        flash.addFlashAttribute("message", "Applying now: the extension opens it in Chrome within a few seconds, fills it with your "
                + "tailored resume and cover letter, and submits it. Keep Chrome open.");
        return "redirect:" + (back.startsWith("/") ? back : "/apply");
    }

    /** "Apply all": every found / shortlisted / tailored job that fits, tailored and sent to the extension. */
    @org.springframework.web.bind.annotation.PostMapping("/shortlist/all")
    public String shortlistAll(org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        int n = sender.shortlistAll();
        flash.addFlashAttribute("message", n > 0 ? "Shortlisted " + n + " found jobs."
                : "Nothing to shortlist: the jobs left in Found are older than your age limit or only in places you skip.");
        return "redirect:/";
    }

    @org.springframework.web.bind.annotation.PostMapping("/stop/all")
    public String stopAll(org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        extension.stopAll();
        flash.addFlashAttribute("message", "Stopped. Chrome closes JobPilot's tabs within a few seconds and opens no new ones "
                + "until you press Resume (or Apply all).");
        return "redirect:/";
    }

    @org.springframework.web.bind.annotation.PostMapping("/resume")
    public String resume(org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        extension.resume();
        flash.addFlashAttribute("message", "Resumed: unfinished jobs are back in the queue and searching carries on.");
        return "redirect:/";
    }

    @org.springframework.web.bind.annotation.PostMapping("/apply/all")
    public String applyAll(org.springframework.web.servlet.mvc.support.RedirectAttributes flash) {
        int n = sender.applyAll();
        flash.addFlashAttribute(n > 0 || n < 0 ? "message" : "error", n > 0
                ? "Applying to " + n + " jobs: each gets a tailored resume and cover letter, and the extension submits them in "
                        + "Chrome, 6 at a time. Keep Chrome open. Forms that need you are skipped; their questions go to the Profile page."
                : n < 0 ? "Apply all is already running." : "No jobs left to apply to: every fitting job was tried already.");
        if (sender.lastTidied() > 0) {
            flash.getFlashAttributes().remove("error");
            flash.addFlashAttribute("message", (n > 0 ? "Applying to " + n + " fitting jobs (6 Chrome tabs at a time). " : "Every fitting job was tried already. ")
                    + sender.lastTidied() + " jobs left the list: ones that don't fit you (Not a fit), postings you already applied to on another site"
                    + " (Skipped), and jobs on sites Chrome can't apply on (Needs you).");
        }
        // say which listed jobs didn't go and why, so a press never looks like it did nothing
        var left = sender.lastLeftOut();
        if (!left.isEmpty()) {
            String key = flash.getFlashAttributes().containsKey("message") ? "message" : "error";
            String why = left.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).collect(java.util.stream.Collectors.joining(", "));
            flash.addFlashAttribute(key, flash.getFlashAttributes().get(key) + " Not sent: " + why + ".");
        }
        return "redirect:/apply";
    }

    /** "Apply to these links": paste application links; each is read, tailored and sent to the Autofill extension. */
    @org.springframework.web.bind.annotation.PostMapping("/apply/links")
    public String applyToLinks(@org.springframework.web.bind.annotation.RequestParam(defaultValue = "") String links,
            @org.springframework.web.bind.annotation.RequestParam(value = "file", required = false) org.springframework.web.multipart.MultipartFile file,
            org.springframework.web.servlet.mvc.support.RedirectAttributes flash) throws java.io.IOException {
        // a .txt / .csv / exported sheet of links works too: every http(s) link in it is used
        if (file != null && !file.isEmpty()) {
            links = links + "\n" + new String(file.getBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        var added = this.links.add(links);
        if (added.jobs().isEmpty() && added.problems().isEmpty()) {
            flash.addFlashAttribute("error", "Paste at least one link that starts with http:// or https://.");
        } else {
            if (!added.jobs().isEmpty()) {
                flash.addFlashAttribute("message", "Added " + added.jobs().size() + (added.jobs().size() == 1 ? " job" : " jobs")
                        + ". JobPilot reads them 8 at a time and the extension fills and submits them in Chrome, 6 tabs at once "
                        + "(keep Chrome open). Forms that need you (a CAPTCHA, a login, a code) are skipped; questions only "
                        + "you can answer appear on the Profile page.");
            }
            if (!added.problems().isEmpty()) {
                flash.addFlashAttribute("error", String.join(" ", added.problems()));
            }
        }
        return "redirect:/apply";
    }

    /** The Apply tab: jobs you shortlisted, ready to tailor and apply to. */
    @GetMapping("/apply")
    public String queue(Model model) {
        Profile p = profiles.get();
        List<Job> queue = jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.SHORTLISTED, JobStatus.TAILORED))
                .stream().filter(j -> !AutoSender.neverApply(j)).toList(); // Shine and Apna jobs are never applied to
        List<Job> done = jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.APPLIED, JobStatus.EMAILED,
                JobStatus.INTERVIEW, JobStatus.OFFER, JobStatus.REJECTED));
        model.addAttribute("tab", "apply");
        model.addAttribute("queue", queue);
        model.addAttribute("done", done.size() > 30 ? done.subList(0, 30) : done);
        model.addAttribute("problem", tailor.problem(p));
        model.addAttribute("chrome", ApplyService.chromeInstalled());
        model.addAttribute("autoFillSources", ApplyService.AUTO_FILL_SOURCES);
        model.addAttribute("busy", queue.stream().anyMatch(j -> j.getTailorState() == TaskState.RUNNING
                || j.getApplyState() == TaskState.RUNNING || j.getAnswersState() == TaskState.RUNNING));
        return "apply";
    }

    @GetMapping("/jobs/{id}")
    public String job(@PathVariable Long id, Model model) {
        Job job = find(id);
        Profile p = profiles.get();
        model.addAttribute("tab", "board");
        model.addAttribute("job", job);
        model.addAttribute("statuses", JobStatus.values());
        model.addAttribute("problem", tailor.problem(p));
        model.addAttribute("hasResumePdf", pdfs.file(job, PdfService.RESUME) != null);
        Path resumePdf = pdfs.file(job, PdfService.RESUME) != null ? pdfs.file(job, PdfService.RESUME) : profiles.originalResumePdf();
        if (resumePdf != null) {
            try {
                model.addAttribute("ats", com.jobpilot.tailor.AtsCheck.check(resumePdf, p, job.getDescription()));
                model.addAttribute("atsOfTailored", pdfs.file(job, PdfService.RESUME) != null);
            } catch (IOException | RuntimeException e) {
                model.addAttribute("atsError", "Couldn't read the resume PDF: " + e.getMessage());
            }
        }
        model.addAttribute("prep", interviews.prep(job));
        model.addAttribute("hasCoverPdf", pdfs.file(job, PdfService.COVER_LETTER) != null);
        model.addAttribute("applyUrl", ApplyService.applyUrl(job));
        model.addAttribute("autoFillSupported", ApplyService.canAutoFill(job));
        model.addAttribute("sheet", apply.sheet(job));
        var mails = outreach.forJob(id);
        model.addAttribute("contacts", contacts.findByJobIdOrderByConfidenceDescIdAsc(id));
        model.addAttribute("mails", mails);
        model.addAttribute("emailedContactIds", mails.stream().filter(m -> !m.isFollowUp()).map(m -> m.getContactId()).toList());
        model.addAttribute("canSend", p.canSendEmail());
        model.addAttribute("sentToday", outreach.sentToday());
        model.addAttribute("limit", p.getDailySendLimitOrDefault());
        model.addAttribute("hasAnyResume", pdfs.file(job, PdfService.RESUME) != null || profiles.originalResumePdf() != null);
        model.addAttribute("busy", job.getTailorState() == TaskState.RUNNING || job.getApplyState() == TaskState.RUNNING
                || job.getAnswersState() == TaskState.RUNNING || interviews.running(job.getId())
                || mails.stream().anyMatch(m -> m.getStatus() == OutreachStatus.DRAFTING));
        return "job";
    }

    @PostMapping("/jobs/{id}/interview-prep")
    public String interviewPrep(@PathVariable Long id) {
        find(id);
        interviews.startInBackground(id);
        return "redirect:/jobs/" + id + "#interview";
    }

    @PostMapping("/jobs/{id}/tailor")
    public String startTailor(@PathVariable Long id, @RequestParam(defaultValue = "") String back,
            RedirectAttributes flash) {
        find(id);
        String problem = tailor.problem(profiles.get());
        if (problem != null) {
            flash.addFlashAttribute("error", problem);
        } else {
            tailor.startInBackground(id);
        }
        return "redirect:" + (back.isEmpty() ? "/jobs/" + id : Web.safeBack(back));
    }

    @PostMapping("/jobs/{id}/documents")
    public String saveDocuments(@PathVariable Long id, @RequestParam(defaultValue = "") String summary,
            @RequestParam(defaultValue = "") String coverLetter, RedirectAttributes flash) {
        find(id);
        try {
            tailor.saveEdits(id, summary, coverLetter);
        } catch (IOException e) {
            flash.addFlashAttribute("error", "Could not build the PDFs: " + e.getMessage());
        }
        return "redirect:/jobs/" + id + "#documents";
    }

    /** Reads the job's form in a hidden browser and prepares every answer to copy. */
    @PostMapping("/jobs/{id}/answers")
    public String prepareAnswers(@PathVariable Long id, @RequestParam(defaultValue = "") String back) {
        find(id);
        apply.prepareInBackground(id);
        return "redirect:" + (back.isEmpty() ? "/jobs/" + id + "#answers" : Web.safeBack(back));
    }

    @PostMapping("/jobs/{id}/autofill")
    public String autofill(@PathVariable Long id, @RequestParam(defaultValue = "") String back,
            RedirectAttributes flash) {
        find(id);
        Profile p = profiles.get();
        if (!p.hasContactDetails()) {
            flash.addFlashAttribute("error", "Fill in at least your first name and email on the Profile tab first.");
        } else {
            apply.startInBackground(id);
        }
        return "redirect:" + (back.isEmpty() ? "/jobs/" + id : Web.safeBack(back));
    }

    @PostMapping("/jobs/{id}/submitted")
    public String submitted(@PathVariable Long id, @RequestParam(defaultValue = "") String back) {
        Job job = find(id);
        job.setStatus(JobStatus.APPLIED);
        job.setStatusChangedAt(Instant.now());
        job.setApplyMessage("Marked as applied on " + java.time.LocalDate.now() + ".");
        jobs.save(job);
        return "redirect:" + (back.isEmpty() ? "/jobs/" + id : Web.safeBack(back));
    }

    /** Shows a generated PDF in the browser. */
    @GetMapping("/jobs/{id}/files/{kind}")
    public ResponseEntity<byte[]> file(@PathVariable Long id, @PathVariable String kind,
            @RequestParam(defaultValue = "false") boolean download) throws IOException {
        Job job = find(id);
        String name = switch (kind) {
            case "resume" -> PdfService.RESUME;
            case "cover-letter" -> PdfService.COVER_LETTER;
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        };
        Path path = pdfs.file(job, name);
        if (path == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String nice = PdfService.niceName(profiles.get(), job, kind.equals("resume") ? "Resume" : "Cover Letter");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                        .filename(nice).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Files.readAllBytes(path));
    }

    private Job find(Long id) {
        return jobs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
