package com.jobpilot.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.jobpilot.apply.ApplyService;
import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.search.JobSearchService;
import com.jobpilot.tailor.OllamaClient;

@Controller
public class ProfileController {

    private final ProfileService profiles;
    private final JobSearchService search;
    private final OllamaClient ollama;

    private final com.jobpilot.job.JobRepository jobs;

    public ProfileController(ProfileService profiles, JobSearchService search, OllamaClient ollama, com.jobpilot.job.JobRepository jobs) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.search = search;
        this.ollama = ollama;
    }

    @GetMapping("/profile")
    public String profile(Model model) {
        Profile p = profiles.get();
        model.addAttribute("tab", "profile");
        model.addAttribute("p", p);
        model.addAttribute("openQuestions", Profile.lines(p.getOpenQuestions()));
        model.addAttribute("hasOriginalPdf", profiles.originalResumePdf() != null);
        model.addAttribute("hasPhoto", profiles.photo() != null);
        model.addAttribute("chrome", ApplyService.chromeInstalled());
        try {
            var models = ollama.models(p);
            model.addAttribute("ollamaOk", true);
            model.addAttribute("ollamaModels", models);
            model.addAttribute("modelInstalled", models.stream().anyMatch(m -> m.equals(p.getOllamaModel())
                    || m.equals(p.getOllamaModel() + ":latest")));
        } catch (Exception e) {
            model.addAttribute("ollamaOk", false);
        }
        return "profile";
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.jobpilot.tailor.PdfService pdfs;

    /** "Download my resume": your general resume in the standard one-page layout. */
    @GetMapping("/profile/resume.pdf")
    public org.springframework.http.ResponseEntity<byte[]> resumePdf() throws java.io.IOException {
        Profile p = profiles.get();
        String name = (p.getFullName().isBlank() ? "Resume" : p.getFullName().replaceAll("[^A-Za-z0-9]+", "-") + "-Resume") + ".pdf";
        return org.springframework.http.ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + name + "\"")
                .body(pdfs.generalResume(p));
    }

    @PostMapping("/profile")
    public String save(@ModelAttribute Profile form, @RequestParam(defaultValue = "false") boolean rescore,
            RedirectAttributes flash) {
        profiles.save(form);
        String msg = "Profile saved.";
        int retry = 0;
        {
            // jobs that stopped at a question go back to the extension: answered ones now fill, the rest stop again
            for (Job j : jobs.findAll()) {
                if (j.isWaitingAnswers()) {
                    j.setWaitingAnswers(false);
                    j.setExtensionTriedAt(null);
                    jobs.save(j);
                    retry++;
                }
            }
        }
        if (retry > 0) msg += " " + retry + " job" + (retry == 1 ? "" : "s") + " that stopped at a question will be tried again.";
        if (rescore) {
            int[] r = search.rescoreAll();
            msg += " Re-scored " + r[0] + " jobs with your new niche" + (r[1] > 0 ? " and moved " + r[1] + " that no longer match to Skipped." : ".");
        }
        flash.addFlashAttribute("message", msg);
        return "redirect:/profile";
    }

    @PostMapping("/profile/resume")
    public String upload(@RequestParam("file") MultipartFile file, RedirectAttributes flash) {
        try {
            if (file.isEmpty()) {
                throw new IllegalArgumentException("Choose a file first.");
            }
            Profile p = profiles.uploadResume(file);
            flash.addFlashAttribute("message", "Resume uploaded: read " + p.getResumeText().length()
                    + " characters. Check the text below and fix anything that came out wrong.");
        } catch (Exception e) {
            flash.addFlashAttribute("error", "Could not read that resume: " + e.getMessage());
        }
        return "redirect:/profile#resume";
    }

    @PostMapping("/profile/photo")
    public String photo(@RequestParam("file") MultipartFile file, RedirectAttributes flash) {
        try {
            if (file.isEmpty()) {
                throw new IllegalArgumentException("Choose a photo first.");
            }
            profiles.savePhoto(file);
            flash.addFlashAttribute("message", "Photo saved. The JobPilot extension attaches it when a form asks for a photo.");
        } catch (Exception e) {
            flash.addFlashAttribute("error", "Could not save that photo: " + e.getMessage());
        }
        return "redirect:/profile#photo";
    }

    @org.springframework.web.bind.annotation.GetMapping("/profile/photo")
    public org.springframework.http.ResponseEntity<byte[]> showPhoto() throws java.io.IOException {
        var f = profiles.photo();
        if (f == null) {
            return org.springframework.http.ResponseEntity.notFound().build();
        }
        return org.springframework.http.ResponseEntity.ok()
                .contentType(f.toString().endsWith(".png") ? org.springframework.http.MediaType.IMAGE_PNG
                        : org.springframework.http.MediaType.IMAGE_JPEG)
                .header("Cache-Control", "no-store")
                .body(java.nio.file.Files.readAllBytes(f));
    }
}
